package org.talkingeye.nvda

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The network half of the add-on store.
 *
 * Everything that decides anything lives in Python (python/addon_store.py): the catalog URL is
 * NVDA's own, the parsing and the compatibility rule are NVDA's, and a download is installed
 * through the same Python entry point a local file uses, after the checksum the catalog gave us.
 * Kotlin only does the two things Python cannot do here: an HTTPS request through Android's trust
 * store, and writing the bytes to a file. Both run off the UI thread.
 *
 * The compatible catalog of the last successful load is kept so that an install, enable, disable
 * or remove can rebuild the four tabs without downloading the catalog again. A failed load drops
 * it: the tabs then show only what is installed, and the caller reports the failure.
 */
internal object AddonStore {

    private val pool = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "addon-store")
    }

    /** The last compatible catalog, written and read only on the store thread. */
    private var catalog: JSONObject? = null

    /** Why the last catalog load failed, so an action's refresh does not hide it. */
    private var catalogError: String? = null

    private fun module(name: String) = Python.getInstance().getModule(name)

    private fun localizedCtx(): Context? {
        val app = (Python.getPlatform() as? AndroidPlatform)?.application ?: return null
        return LocaleHelper.localizedContext(app)
    }

    /** The catalog URL for this build, built by Python from NVDA's own constants. */
    private fun catalogUrl(channel: String): String = module("addon_store")
        .callAttr("catalog_url", channel, "ar")
        .toString()

    /**
     * Fetch and parse one channel's catalog, blocking. The caller is already on the store thread.
     * Incompatible entries are dropped unless [includeIncompatible] is set: the store installs
     * only what this build can run, and Python keeps one row per add-on, so an incompatible
     * newest version would otherwise hide the newest compatible one.
     */
    private fun catalogRows(
        channel: String,
        includeIncompatible: Boolean,
    ): Pair<JSONObject?, String?> {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(catalogUrl(channel)).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 90000
                requestMethod = "GET"
                // NVDA sends its version so the store can serve the right catalog; the same
                // address already carries the version, and an honest agent string costs nothing.
                setRequestProperty("User-Agent", "NVDA/2026.3.2 (Talking Eye Android port)")
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                null to (localizedCtx()?.getString(R.string.addon_http_error, code)
                    ?: "Server returned status $code")
            } else {
                val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsed = module("addon_store")
                    .callAttr("parse_catalog_json", text, channel, includeIncompatible)
                    .toString()
                JSONObject(parsed) to null
            }
        } catch (problem: Throwable) {
            null to problem.toString()
        } finally {
            try {
                connection?.disconnect()
            } catch (ignored: Throwable) {
                // Nothing useful to do; the error above is the one that matters.
            }
        }
    }

    /**
     * Fetch and parse one channel's catalog. The callback runs on the store thread; the caller
     * hops to the UI thread itself.
     */
    fun fetchCatalog(
        channel: String,
        includeIncompatible: Boolean = false,
        callback: (JSONObject?, String?) -> Unit,
    ) {
        pool.execute {
            val (rows, error) = catalogRows(channel, includeIncompatible)
            callback(rows, error)
        }
    }

    /**
     * The four tabs on opening the screen: the installed list from addon_manager and a fresh
     * catalog, merged by addon_store.store_tabs_json. A catalog that cannot be fetched is
     * returned as an error, and the installed tabs still come back filled; nothing is invented
     * for the other two.
     */
    fun loadTabs(channel: String, callback: (JSONObject?, String?) -> Unit) {
        pool.execute {
            val (rows, error) = catalogRows(channel, false)
            catalog = rows
            catalogError = error
            val (tabs, mergeError) = tabs(error)
            callback(tabs, mergeError)
        }
    }

    /** Rebuild the tabs after an action, with the catalog already in hand; no network. */
    fun refreshTabs(callback: (JSONObject?, String?) -> Unit) {
        pool.execute {
            val (tabs, error) = tabs(catalogError)
            callback(tabs, error)
        }
    }

    /** Merge the installed list and the cached catalog into the four tabs. */
    private fun tabs(networkError: String?): Pair<JSONObject?, String?> {
        var installed = "{\"addons\":[]}"
        var installedError: String? = null
        try {
            val text = module("addon_manager").callAttr("list_addons").toString()
            installed = text
            if (JSONObject(text).has("error")) installedError = "installed add-ons not readable"
        } catch (problem: Throwable) {
            installedError = "installed add-ons not readable: " + problem
        }
        val catalogJson = catalog?.toString() ?: "{\"addons\":[]}"
        val merged = try {
            JSONObject(
                module("addon_store")
                    .callAttr("store_tabs_json", installed, catalogJson)
                    .toString(),
            )
        } catch (problem: Throwable) {
            return null to listOfNotNull(networkError, installedError, problem.toString())
                .joinToString(" ")
        }
        val pythonError = merged.optString("error")
        val errors = listOfNotNull(networkError, installedError, pythonError.ifBlank { null })
        return merged to errors.joinToString(" ").ifBlank { null }
    }

    /**
     * Download one add-on and install it. The checksum check and the install both happen in
     * Python, so a store install and a local file install take exactly the same path.
     */
    fun downloadAndInstall(
        url: String,
        expectedSha256: String,
        destination: File,
        callback: (String?) -> Unit,
    ) {
        pool.execute {
            var error: String? = null
            var connection: HttpURLConnection? = null
            try {
                destination.parentFile?.mkdirs()
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 120000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "NVDA/2026.3.2 (Talking Eye Android port)")
                }
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    error = localizedCtx()?.getString(R.string.addon_download_http_error, code)
                        ?: "Could not download add-on, server returned status $code"
                } else {
                    connection.inputStream.use { input ->
                        destination.outputStream().use { output -> input.copyTo(output, 65536) }
                    }
                    val result = module("addon_store")
                        .callAttr("install_downloaded", destination.absolutePath, expectedSha256)
                        .toString()
                    if (result != "ok") error = result
                }
            } catch (problem: Throwable) {
                error = localizedCtx()?.getString(R.string.addon_download_error, problem.toString())
                    ?: ("Could not download add-on: " + problem)
            } finally {
                destination.delete()
                try {
                    connection?.disconnect()
                } catch (ignored: Throwable) {
                    // See above.
                }
            }
            callback(error)
        }
    }

    /** Enable or disable an installed add-on through addon_manager, off the UI thread. */
    fun setEnabled(name: String, enabled: Boolean, callback: (String) -> Unit) {
        pool.execute {
            val result = try {
                module("addon_manager").callAttr("set_enabled", name, enabled).toString()
            } catch (problem: Throwable) {
                "ERROR: " + problem
            }
            callback(result)
        }
    }

    /** Remove an installed add-on through addon_manager, off the UI thread. */
    fun remove(name: String, callback: (String) -> Unit) {
        pool.execute {
            val result = try {
                module("addon_manager").callAttr("remove", name).toString()
            } catch (problem: Throwable) {
                "ERROR: " + problem
            }
            callback(result)
        }
    }
}
