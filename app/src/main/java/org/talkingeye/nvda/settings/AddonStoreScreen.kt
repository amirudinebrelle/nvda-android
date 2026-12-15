package org.talkingeye.nvda.settings

import android.app.AlertDialog
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import org.talkingeye.nvda.AddonStore
import org.talkingeye.nvda.R
import java.io.File

/** One add-on as one of the four tabs shows it. Data comes from addon_manager and addon_store. */
private data class StoreAddon(
    val id: String,
    val displayName: String,
    val summary: String,
    val version: String,
    val publisher: String,
    val enabled: Boolean,
    val compatible: Boolean,
    val reason: String,
    val channel: String,
    val homepage: String,
    val url: String,
    val sha256: String,
    val installed: Boolean,
    val update: Boolean,
    val catalogVersion: String,
)

/**
 * NVDA's add-on store: four tabs in NVDA's order, the list of the chosen tab, and the selected
 * add-on's details with the actions that really exist for it.
 *
 * On a phone there is one screen at a time: the list, then the details, and Back returns to the
 * list. From 600dp wide the list and the details stand side by side. The four tabs are buttons
 * rather than a tab widget so the system screen reader announces a real, selected control and no
 * third-party library is needed.
 *
 * Nothing here decides compatibility or parses the catalog: Python does both with NVDA's own
 * rules, and this screen only draws the answer. A failed catalog is shown as a failure and the
 * installed tabs still fill; no add-on is invented and no action is offered that would not work.
 */
class AddonStoreScreen(private val activity: AppCompatActivity) {

    private var data: JSONObject? = null
    private var loadError: String? = null
    private var loading = false
    private var tabIndex = TAB_INSTALLED
    private var selectedId = ""
    private var showingDetails = false
    private var query = ""
    private var wide = false

    private lateinit var tabButtons: List<Button>
    private lateinit var statusView: TextView
    private lateinit var listColumn: LinearLayout
    private lateinit var detailsColumn: LinearLayout
    private lateinit var listScroll: ScrollView
    private lateinit var detailsScroll: ScrollView

    /** The whole screen. Called once on open and again after a configuration change. */
    fun createView(): View {
        wide = activity.resources.configuration.screenWidthDp >= TABLET_MIN_WIDTH_DP
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        root.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.nvda_store_title)
                textSize = 22f
                isFocusable = true
            },
            wrap(),
        )

        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        tabButtons = TAB_TITLES.mapIndexed { index, titleRes ->
            Button(activity).apply {
                text = activity.getString(titleRes)
                contentDescription = text
                isFocusable = true
                setOnClickListener { selectTab(index) }
            }.also { tabRow.addView(it) }
        }
        root.addView(
            HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(tabRow)
            },
            wrap(),
        )

        val search = EditText(activity).apply {
            hint = activity.getString(R.string.nvda_store_search)
            contentDescription = activity.getString(R.string.nvda_store_search)
            textSize = 18f
            isFocusable = true
            isFocusableInTouchMode = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setSingleLine(true)
            setText(query)
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                query = text?.toString().orEmpty()
                renderList()
                renderStatus()
            }
        })
        root.addView(search, wrap())

        statusView = TextView(activity).apply {
            textSize = 18f
            isFocusable = true
        }
        root.addView(statusView, wrap())
        root.addView(
            Button(activity).apply {
                text = activity.getString(R.string.settings_store_reload)
                contentDescription = text
                setOnClickListener { if (!loading) load() }
            },
            wrap(),
        )

        val contentHost = LinearLayout(activity).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        root.addView(contentHost, LinearLayout.LayoutParams(MATCH, 0, 1f))

        listColumn = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        detailsColumn = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        listScroll = ScrollView(activity).apply { addView(listColumn) }
        detailsScroll = ScrollView(activity).apply { addView(detailsColumn) }
        if (wide) {
            contentHost.addView(listScroll, LinearLayout.LayoutParams(0, MATCH, LIST_WEIGHT))
            contentHost.addView(detailsScroll, LinearLayout.LayoutParams(0, MATCH, PANEL_WEIGHT))
        } else {
            contentHost.addView(listScroll, fill())
            contentHost.addView(detailsScroll, fill())
        }

        root.addView(
            Button(activity).apply {
                text = activity.getString(R.string.nvda_store_close)
                contentDescription = text
                setOnClickListener { activity.finish() }
            },
            wrap(),
        )

        renderTabs()
        renderList()
        renderDetails()
        renderStatus()
        if (wide && data != null && selectedId.isBlank()) selectFirst()
        if (wide) {
            listScroll.visibility = View.VISIBLE
            detailsScroll.visibility = View.VISIBLE
        } else if (showingDetails) {
            showDetails()
        } else {
            showList()
        }

        if (data == null && !loading) load()
        return root
    }

    /** Back on a phone returns from the details to the list; the caller closes otherwise. */
    fun handleBack(): Boolean {
        if (wide || !showingDetails) return false
        showingDetails = false
        showList()
        focusFirst()
        return true
    }

    private fun load() {
        loading = true
        renderStatus()
        say(activity.getString(R.string.settings_store_loading))
        AddonStore.loadTabs(CHANNEL) { rows, error ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                loading = false
                data = rows
                loadError = error
                selectedId = ""
                showingDetails = false
                renderTabs()
                renderList()
                renderDetails()
                renderStatus()
                if (wide) selectFirst() else showList()
                val failed = error
                if (failed != null) {
                    say(activity.getString(R.string.settings_store_failed, failed))
                } else {
                    focusFirst()
                }
            }
        }
    }

    private fun refresh() {
        AddonStore.refreshTabs { rows, error ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                data = rows
                loadError = error
                renderTabs()
                renderList()
                renderDetails()
                renderStatus()
                if (wide) {
                    if (!showingDetails) selectFirst()
                } else if (!showingDetails) {
                    showList()
                }
                val failed = error
                if (failed != null) say(activity.getString(R.string.settings_store_failed, failed))
            }
        }
    }

    private fun selectTab(index: Int) {
        tabIndex = index
        selectedId = ""
        showingDetails = false
        renderTabs()
        renderList()
        renderDetails()
        renderStatus()
        if (wide) {
            selectFirst()
        } else {
            showList()
            focusFirst()
        }
    }

    /** A tablet shows the details beside the list, so the first add-on is selected for it. */
    private fun selectFirst() {
        val first = visibleAddons().firstOrNull() ?: return
        selectedId = first.id
        showingDetails = true
        renderList()
        renderDetails()
    }

    private fun renderTabs() {
        tabButtons.forEachIndexed { index, button ->
            val selected = index == tabIndex
            button.isSelected = selected
            button.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun renderList() {
        listColumn.removeAllViews()
        val addons = visibleAddons()
        if (addons.isEmpty()) {
            listColumn.addView(SettingsControls.paragraph(activity, emptyMessage()), wrap())
            return
        }
        for (addon in addons) {
            val sentence = rowText(addon)
            listColumn.addView(
                Button(activity).apply {
                    text = sentence
                    contentDescription = sentence
                    isFocusable = true
                    isSelected = addon.id == selectedId
                    setOnClickListener {
                        selectedId = addon.id
                        showingDetails = true
                        renderList()
                        renderDetails()
                        if (!wide) showDetails()
                        focusFirst()
                    }
                },
                wrap(),
            )
        }
    }

    private fun renderDetails() {
        detailsColumn.removeAllViews()
        val addon = selectedAddon()
        if (addon == null) {
            selectedId = ""
            showingDetails = false
            return
        }
        val name = addon.displayName.ifBlank { addon.id }
        detailsColumn.addView(SettingsControls.sectionHeader(activity, name), wrap())
        val shownVersion = if (
            tabIndex == TAB_UPDATABLE && addon.update && addon.catalogVersion.isNotBlank()
        ) {
            addon.catalogVersion
        } else {
            addon.version
        }
        detailsColumn.addView(
            SettingsControls.paragraph(
                activity,
                activity.getString(
                    R.string.settings_store_row,
                    name,
                    shownVersion.ifBlank { "—" },
                    addon.publisher.ifBlank { "—" },
                    addon.channel.ifBlank { "—" },
                ),
            ),
            wrap(),
        )
        if (addon.summary.isNotBlank()) {
            detailsColumn.addView(SettingsControls.paragraph(activity, addon.summary), wrap())
        }
        val status = statusText(addon)
        if (status.isNotBlank()) {
            detailsColumn.addView(
                SettingsControls.paragraph(
                    activity,
                    activity.getString(R.string.nvda_store_status) + " " + status,
                ),
                wrap(),
            )
        }
        val other = listOf(addon.id, addon.homepage)
            .filter { it.isNotBlank() }
            .joinToString(activity.getString(R.string.reader_separator))
        if (other.isNotBlank()) {
            detailsColumn.addView(
                SettingsControls.paragraph(
                    activity,
                    activity.getString(R.string.nvda_store_details) + " " + other,
                ),
                wrap(),
            )
        }
        detailsColumn.addView(
            SettingsControls.sectionHeader(activity, activity.getString(R.string.nvda_store_actions)),
            wrap(),
        )
        for (view in actionViews(addon)) {
            detailsColumn.addView(view, wrap())
        }
    }

    /** What the details pane offers for this add-on in the tab it was chosen from. */
    private fun actionViews(addon: StoreAddon): List<View> {
        val views = ArrayList<View>()
        when (tabIndex) {
            TAB_AVAILABLE -> {
                if (addon.url.isBlank()) {
                    views.add(
                        SettingsControls.paragraph(
                            activity,
                            activity.getString(R.string.settings_store_no_url),
                        ),
                    )
                } else {
                    views.add(
                        action(R.string.nvda_store_action_install) { confirmInstall(addon) },
                    )
                }
            }

            TAB_UPDATABLE -> {
                if (addon.url.isBlank()) {
                    views.add(
                        SettingsControls.paragraph(
                            activity,
                            activity.getString(R.string.settings_store_no_url),
                        ),
                    )
                } else {
                    views.add(
                        action(R.string.nvda_store_action_update) { confirmInstall(addon) },
                    )
                }
            }

            TAB_INCOMPATIBLE -> views.add(removeAction(addon))

            else -> {
                if (addon.compatible) {
                    val label = if (addon.enabled) {
                        R.string.nvda_store_action_disable
                    } else {
                        R.string.nvda_store_action_enable
                    }
                    views.add(
                        action(label) { changeEnabled(addon, !addon.enabled) },
                    )
                }
                views.add(removeAction(addon))
            }
        }
        return views
    }

    private fun action(labelRes: Int, onClick: () -> Unit): Button =
        SettingsControls.actionButton(activity, activity.getString(labelRes), onClick)

    private fun removeAction(addon: StoreAddon): Button =
        action(R.string.nvda_store_action_remove) { removeAddon(addon) }

    private fun statusText(addon: StoreAddon): String = when {
        !addon.installed -> ""
        !addon.compatible -> addon.reason
        addon.enabled -> activity.getString(R.string.settings_addon_enabled)
        else -> activity.getString(R.string.settings_addon_disabled)
    }

    private fun rowText(addon: StoreAddon): String {
        val name = addon.displayName.ifBlank { addon.id }
        val version = (if (
            tabIndex == TAB_UPDATABLE && addon.update && addon.catalogVersion.isNotBlank()
        ) {
            addon.catalogVersion
        } else {
            addon.version
        }).ifBlank { "—" }
        if (!addon.installed) {
            return activity.getString(
                R.string.settings_store_row,
                name,
                version,
                addon.publisher.ifBlank { "—" },
                addon.channel.ifBlank { "—" },
            )
        }
        val state = statusText(addon)
        val suffix = if (state.isBlank()) "" else ": " + state
        return name + " " + version + suffix
    }

    private fun emptyMessage(): String = when {
        query.isNotBlank() -> activity.getString(R.string.settings_no_results)
        tabIndex == TAB_INSTALLED -> activity.getString(R.string.settings_no_addons)
        tabIndex == TAB_AVAILABLE -> activity.getString(R.string.settings_store_empty)
        else -> activity.getString(R.string.settings_no_results)
    }

    private fun renderStatus() {
        val failed = loadError
        val text = when {
            loading -> activity.getString(R.string.settings_store_loading)
            failed != null -> activity.getString(R.string.settings_store_failed, failed)
            data == null -> ""
            else -> {
                val shown = visibleAddons()
                when {
                    shown.isEmpty() -> emptyMessage()
                    tabIndex == TAB_AVAILABLE -> activity.getString(
                        R.string.settings_store_summary,
                        shown.size,
                        currentVersion(),
                    )

                    else -> ""
                }
            }
        }
        statusView.text = text
        statusView.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun currentVersion(): String =
        data?.optJSONObject("versions")?.optString("current").orEmpty().ifBlank { "—" }

    private fun tabAddons(): List<StoreAddon> {
        val rows = data?.optJSONObject("tabs")?.optJSONArray(TAB_KEYS[tabIndex]) ?: return emptyList()
        val addons = ArrayList<StoreAddon>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            addons.add(parseAddon(row))
        }
        return addons
    }

    private fun visibleAddons(): List<StoreAddon> {
        val all = tabAddons()
        val needle = query.trim()
        if (needle.isEmpty()) return all
        return all.filter { addon ->
            addon.displayName.contains(needle, ignoreCase = true) ||
                addon.summary.contains(needle, ignoreCase = true) ||
                addon.id.contains(needle, ignoreCase = true)
        }
    }

    private fun selectedAddon(): StoreAddon? {
        if (selectedId.isBlank()) return null
        return tabAddons().firstOrNull { it.id == selectedId }
    }

    private fun parseAddon(row: JSONObject): StoreAddon = StoreAddon(
        id = row.optString("id"),
        displayName = row.optString("displayName").ifBlank { row.optString("id") },
        summary = row.optString("summary"),
        version = row.optString("version"),
        publisher = row.optString("publisher"),
        enabled = row.optBoolean("enabled", false),
        compatible = row.optBoolean("compatible", false),
        reason = row.optString("reason"),
        channel = row.optString("channel"),
        homepage = row.optString("homepage"),
        url = row.optString("url"),
        sha256 = row.optString("sha256"),
        installed = row.optBoolean("installed", false),
        update = row.optBoolean("update", false),
        catalogVersion = row.optString("catalogVersion"),
    )

    /** The dialog NVDA shows before an install, shared by Install and Update. */
    private fun confirmInstall(addon: StoreAddon) {
        val name = addon.displayName.ifBlank { addon.id }
        val version = if (addon.installed) {
            addon.catalogVersion.ifBlank { addon.version }
        } else {
            addon.version
        }
        val details = activity.getString(
            R.string.settings_install_details,
            name,
            addon.id,
            version.ifBlank { "?" },
            addon.summary.ifBlank { "—" },
            addon.publisher.ifBlank { "—" },
        )
        val message = activity.getString(R.string.settings_install_confirm_ask) + "\n\n" + details
        say(activity.getString(R.string.settings_install_confirm_title) + "\n" + message)
        AlertDialog.Builder(activity)
            .setTitle(R.string.settings_install_confirm_title)
            .setMessage(message)
            .setPositiveButton(R.string.settings_install_yes) { _, _ -> downloadAndInstall(addon) }
            .setNegativeButton(R.string.settings_install_no, null)
            .show()
    }

    private fun downloadAndInstall(addon: StoreAddon) {
        if (addon.url.isBlank()) {
            showError(activity.getString(R.string.settings_store_no_url))
            return
        }
        val name = addon.displayName.ifBlank { addon.id }
        statusView.text = activity.getString(R.string.settings_store_downloading, name)
        statusView.visibility = View.VISIBLE
        say(statusView.text.toString())
        val safe = addon.id.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "addon" }
        val destination = File(activity.cacheDir, safe + ".nvda-addon")
        AddonStore.downloadAndInstall(addon.url, addon.sha256, destination) { error ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (error == null) {
                    val done = activity.getString(R.string.settings_store_installed, name)
                    statusView.text = done
                    statusView.visibility = View.VISIBLE
                    say(done + " " + runModule("get_addon_restart_note"))
                    refresh()
                } else {
                    showError(error)
                }
            }
        }
    }

    private fun changeEnabled(addon: StoreAddon, enabled: Boolean) {
        AddonStore.setEnabled(addon.id, enabled) { result ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == "ok") {
                    say(runModule("get_addon_restart_note"))
                    refresh()
                } else {
                    showError(result)
                }
            }
        }
    }

    private fun removeAddon(addon: StoreAddon) {
        AddonStore.remove(addon.id) { result ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == "ok") {
                    say(runModule("get_addon_restart_note"))
                    refresh()
                } else {
                    showError(result)
                }
            }
        }
    }

    private fun showError(text: String) {
        statusView.text = text
        statusView.visibility = View.VISIBLE
        say(text)
    }

    private fun showDetails() {
        if (wide) return
        listScroll.visibility = View.GONE
        detailsScroll.visibility = View.VISIBLE
    }

    private fun showList() {
        if (wide) return
        detailsScroll.visibility = View.GONE
        listScroll.visibility = View.VISIBLE
    }

    private fun focusFirst() {
        val column = if (!wide && showingDetails) detailsColumn else listColumn
        val target = column.getChildAt(0) ?: return
        if (!target.isFocusable) return
        target.requestFocus()
        target.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    /** Speak through NVDA, so a reason is heard and not just shown. */
    private fun say(text: String) {
        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(activity.applicationContext))
            }
            Python.getInstance().getModule("reader").callAttr("on_focus", text)
        } catch (problem: Throwable) {
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
        }
    }

    private fun runModule(name: String): String = try {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(activity.applicationContext))
        }
        Python.getInstance().getModule("reader").callAttr(name).toString()
    } catch (problem: Throwable) {
        "ERROR: " + problem
    }

    private fun dp(value: Int): Int = SettingsControls.dp(activity, value)

    private fun wrap(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(MATCH, WRAP)

    private fun fill(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(MATCH, MATCH)

    private companion object {
        const val TABLET_MIN_WIDTH_DP = 600
        const val CHANNEL = "stable"
        const val TAB_INSTALLED = 0
        const val TAB_UPDATABLE = 1
        const val TAB_AVAILABLE = 2
        const val TAB_INCOMPATIBLE = 3
        const val LIST_WEIGHT = 2f
        const val PANEL_WEIGHT = 3f
        val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

        /** The four tabs, in docs/SPEC-UI-AR.txt's order. */
        val TAB_TITLES = intArrayOf(
            R.string.nvda_store_tab_installed,
            R.string.nvda_store_tab_updatable,
            R.string.nvda_store_tab_available,
            R.string.nvda_store_tab_incompatible,
        )

        /** The keys of addon_store.store_tabs_json, in the same order. */
        val TAB_KEYS = arrayOf("installed", "updatable", "available", "incompatible")
    }
}
