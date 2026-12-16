package org.talkingeye.nvda.settings

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

/**
 * The settings the NVDA window edits, kept as a draft.
 *
 * Nothing is written while a control changes: the panels only edit this map. Apply and OK
 * write the changed values through the reader's own `set_setting`, and Cancel writes the
 * values that were in place when the window opened back, so Cancel undoes an Apply as
 * well. Reading and writing go through Python; when the reader is not available the draft
 * carries the reason instead of throwing.
 *
 * Write order matters: a new synthesizer resets its voice and variant, so `synth` is
 * written first, then `voice`, then `variant`, and only then everything else.
 */
class SettingsDraft private constructor(
    private val original: LinkedHashMap<String, Any>,
    private var current: LinkedHashMap<String, Any>,
    /** Why the values could not be read, or null when they were read. */
    val loadError: String?,
) {

    /** True when the reader answered and the draft can be written. */
    val isAvailable: Boolean get() = loadError == null

    /** True when the reader reported that it finished booting. */
    val isBooted: Boolean get() = original["booted"] as? Boolean ?: false

    private val appliedKeys = LinkedHashSet<String>()

    fun get(key: String): Any? = current[key]

    fun getBoolean(key: String, fallback: Boolean): Boolean = current[key] as? Boolean ?: fallback

    fun getInt(key: String, fallback: Int): Int = (current[key] as? Number)?.toInt() ?: fallback

    fun getString(key: String, fallback: String): String = current[key]?.toString() ?: fallback

    /** Change the draft only. The reader is not touched until Apply or OK. */
    fun set(key: String, value: Any) {
        current[key] = value
    }

    /** The keys the user has changed since the window opened, in a stable order. */
    fun changedKeys(): List<String> {
        val keys = ArrayList<String>()
        for ((key, value) in current) {
            if (key in DERIVED_KEYS) continue
            if (!sameValue(value, original[key])) keys.add(key)
        }
        return inWriteOrder(keys)
    }

    fun isDirty(): Boolean = changedKeys().isNotEmpty()

    /** True when leaving must write something back: a value an earlier Apply wrote. */
    fun needsRestore(): Boolean = appliedKeys.isNotEmpty()

    /**
     * Write every changed value to NVDA. Values that did not take are returned, so the
     * screen can say what failed instead of looking as if everything was saved.
     */
    fun apply(): WriteResult {
        val problem = loadError
        if (problem != null) return WriteResult(listOf(problem))

        val keys = changedKeys()
        if (keys.isEmpty()) return WriteResult(emptyList())

        val failures = ArrayList<String>()
        for (key in keys) {
            val result = write(key, current[key])
            if (result != "ok") failures.add(key + ": " + result) else appliedKeys.add(key)
        }
        return WriteResult(failures)
    }

    /**
     * Put every value back the way it was when the window opened, including values an
     * earlier Apply already wrote. The draft follows on success, so a second Cancel has
     * nothing left to do.
     */
    fun cancel(): WriteResult {
        // Nothing was read, so nothing can have been written either.
        if (loadError != null) return WriteResult(emptyList())

        if (appliedKeys.isEmpty()) return WriteResult(emptyList())

        val keys = appliedKeys.toMutableList()
        if ("synth" in appliedKeys) {
            if ("voice" !in appliedKeys && "voice" in original) keys.add("voice")
            if ("variant" !in appliedKeys && "variant" in original) keys.add("variant")
        }
        val failures = ArrayList<String>()
        for (key in inWriteOrder(keys)) {
            val result = write(key, original[key])
            if (result != "ok") failures.add(key + ": " + result)
        }
        if (failures.isEmpty()) {
            current = LinkedHashMap(original)
            appliedKeys.clear()
        }
        return WriteResult(failures)
    }

    private fun write(key: String, value: Any?): String = try {
        module().callAttr("set_setting", key, value).toString()
    } catch (problem: Throwable) {
        problem.message ?: problem.toString()
    }

    private fun inWriteOrder(keys: List<String>): List<String> {
        val ordered = ArrayList<String>(keys.size)
        for (key in WRITE_FIRST) {
            if (key in keys) ordered.add(key)
        }
        for (key in keys) {
            if (key !in WRITE_FIRST) ordered.add(key)
        }
        return ordered
    }

    private fun sameValue(first: Any?, second: Any?): Boolean {
        if (first == null || second == null) return first == second
        if (first is Number && second is Number) {
            return first.toDouble() == second.toDouble()
        }
        return first == second
    }

    /** What happened on a write: the failures, one readable line each. */
    class WriteResult(val failures: List<String>) {
        val ok: Boolean get() = failures.isEmpty()

        fun summary(): String = failures.joinToString("\n")
    }

    companion object {
        /**
         * These keys describe the reader rather than set it: the boot flag and the lists
         * the panels offer. They are never written and never make the draft dirty.
         */
        private val DERIVED_KEYS = setOf(
            "booted",
            "synthName",
            "synths",
            "voices",
            "variants",
            "speechModes",
            "dictionaries",
            "availableLanguages",
            "effectiveLanguage",
        )

        private val WRITE_FIRST = listOf("synth", "voice", "variant")

        /**
         * Read the settings once. Python is started here when the service has not started
         * it yet; a failure is reported as [loadError] and never crashes the screen.
         */
        fun load(context: Context): SettingsDraft {
            val values = LinkedHashMap<String, Any>()
            var error: String? = null
            try {
                if (!org.talkingeye.nvda.DeviceStorage.ensurePythonStarted(context)) {
                    throw IllegalStateException("Storage is still locked before first unlock")
                }
                val json = module().callAttr("get_settings").toString()
                val data = JSONObject(json)
                for (key in data.keys()) {
                    values[key] = data.get(key)
                }
            } catch (problem: Throwable) {
                error = problem.message ?: problem.toString()
            }
            return SettingsDraft(LinkedHashMap(values), LinkedHashMap(values), error)
        }

        private fun module() = Python.getInstance().getModule("reader")
    }
}
