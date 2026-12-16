package org.talkingeye.nvda.settings

import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.talkingeye.nvda.LocaleHelper
import org.talkingeye.nvda.R
import org.talkingeye.nvda.SpeechBridge

/**
 * NVDA's settings window as one Android activity.
 *
 * On a phone there is one screen at a time: the category list, then the chosen category's
 * panel, and Back goes to the list without touching the draft. From 600dp wide the list
 * and the panel stand side by side. The bottom bar with OK, Cancel and Apply is always
 * visible, so the three answers NVDA offers are always one gesture away.
 *
 * Values live in [SettingsDraft]. Apply writes them and stays, OK writes them and closes,
 * Cancel writes the values from the moment the window opened back and closes, which also
 * undoes an earlier Apply.
 */
class NvdaSettingsActivity : AppCompatActivity() {

    private lateinit var draft: SettingsDraft

    private lateinit var warning: TextView
    private lateinit var contentHost: LinearLayout
    private lateinit var categoryScroll: ScrollView
    private lateinit var panelScroll: ScrollView
    private lateinit var categoryColumn: LinearLayout
    private lateinit var panelColumn: LinearLayout
    private lateinit var applyButton: Button

    private val rows = LinkedHashMap<String, Button>()
    private var selected: SettingsCategory? = null
    private var wide = false
    private var showingPanel = false

    /**
     * After a failed restore the user can press Cancel or Back again to leave anyway. The
     * values the reader refused to change are theirs to see, not to be trapped by.
     */
    private var restoreFailed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.nvda_settings_title)
        draft = SettingsDraft.load(this)
        selected = intent.getStringExtra(EXTRA_CATEGORY)?.let { SettingsCatalog.byId(it) }
        showingPanel = selected != null
        buildUi()
        loadState()
        restoreUiState()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        buildUi()
        loadState()
        restoreUiState()
    }

    /** Draw the shell for the current width. The draft is untouched. */
    private fun buildUi() {
        wide = resources.configuration.screenWidthDp >= TABLET_MIN_WIDTH_DP

        val pad = SettingsControls.dp(this, 16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        warning = TextView(this).apply {
            textSize = 18f
            isFocusable = true
        }
        root.addView(warning, wrap())

        contentHost = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        root.addView(contentHost, LinearLayout.LayoutParams(MATCH, 0, 1f))

        categoryColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panelColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        categoryScroll = ScrollView(this).apply { addView(categoryColumn) }
        panelScroll = ScrollView(this).apply { addView(panelColumn) }

        if (wide) {
            contentHost.addView(categoryScroll, LinearLayout.LayoutParams(0, MATCH, LIST_WEIGHT))
            contentHost.addView(panelScroll, LinearLayout.LayoutParams(0, MATCH, PANEL_WEIGHT))
        } else {
            contentHost.addView(categoryScroll, fill())
            contentHost.addView(panelScroll, fill())
        }

        val okButton = Button(this).apply { text = getString(R.string.settings_ok) }
        okButton.setOnClickListener { commitAndClose() }
        val cancelButton = Button(this).apply { text = getString(R.string.settings_cancel) }
        cancelButton.setOnClickListener { cancelAndClose() }
        applyButton = Button(this).apply { text = getString(R.string.nvda_settings_apply) }
        applyButton.setOnClickListener { applyChanges() }

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(okButton, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(cancelButton, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(applyButton, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(bar, wrap())

        setContentView(root)
    }

    /** Fill the shell from the draft that was read once. */
    private fun loadState() {
        if (!draft.isAvailable) {
            Toast.makeText(this, R.string.settings_needs_reader, Toast.LENGTH_LONG).show()
        }
        warning.text = getString(R.string.settings_reader_off_warning)
        warning.visibility = if (draft.isBooted) View.GONE else View.VISIBLE
        applyButton.isEnabled = draft.isAvailable
        buildCategoryRows()
    }

    /** Show the list, the previous panel, or the first category, depending on the width. */
    private fun restoreUiState() {
        val keep = selected
        when {
            wide && keep != null -> showCategory(keep)
            wide -> showCategory(SettingsCatalog.categories.first())
            showingPanel && keep != null -> showCategory(keep)
            else -> showList()
        }
    }

    private fun buildCategoryRows() {
        categoryColumn.removeAllViews()
        rows.clear()
        for (category in SettingsCatalog.categories) {
            val label = getString(category.titleRes)
            val summary = summary(category)
            val row = Button(this).apply {
                text = label
                textSize = 18f
                isFocusable = true
                contentDescription = if (summary == null) {
                    label
                } else {
                    label + getString(R.string.reader_separator) + summary
                }
                setOnClickListener { showCategory(category) }
            }
            rows[category.id] = row
            categoryColumn.addView(row, wrap())
        }
        updateSelection()
    }

    /**
     * What a category says about itself. A ported panel needs no note; every other
     * category says that it is not ported or does not apply, then why, in the spec's own
     * words. A reason that already starts with the state is not repeated.
     */
    private fun summary(category: SettingsCategory): String? {
        if (category.status == CategoryStatus.PORTED) return null
        val statusRes = if (category.status == CategoryStatus.NOT_APPLICABLE) {
            R.string.nvda_status_not_applicable
        } else {
            R.string.nvda_status_not_ported
        }
        val status = getString(statusRes)
        val reason = category.reasonRes?.let { getString(it) }.orEmpty()
        return when {
            reason.isEmpty() -> status
            reason.startsWith(status) -> reason
            else -> status + ": " + reason
        }
    }

    private fun updateSelection() {
        val current = selected?.id
        for ((id, row) in rows) {
            row.isSelected = id == current
        }
    }

    private fun showCategory(category: SettingsCategory) {
        selected = category
        showingPanel = true
        updateSelection()

        panelColumn.removeAllViews()
        val header = SettingsControls.sectionHeader(this, getString(category.titleRes))
        panelColumn.addView(header, wrap())

        if (category.status != CategoryStatus.PORTED) {
            panelColumn.addView(SettingsControls.paragraph(this, summary(category).orEmpty()), wrap())
        } else {
            val panel = when (category.panel) {
                PanelKind.GENERAL -> GeneralPanel.createView(this, draft)
                PanelKind.SPEECH -> SpeechPanel.createView(this, draft)
                PanelKind.PRIVACY -> PrivacyPanel.createView(this, draft)
                PanelKind.VISION -> VisionPanel.createView(this, draft)
                PanelKind.KEYBOARD -> KeyboardPanel.createView(this, draft)
                PanelKind.TOUCH -> TouchPanel.createView(this, draft)
                PanelKind.OCR -> OcrPanel.createView(this, draft)
                PanelKind.ANDROID -> AndroidPanel.createView(this, draft)
                PanelKind.NONE -> null
            }
            if (panel != null) panelColumn.addView(panel, wrap())
        }

        if (!wide) {
            categoryScroll.visibility = View.GONE
            panelScroll.visibility = View.VISIBLE
            SettingsControls.restoreAccessibilityFocus(panelScroll, header)
        }
    }

    private fun showList() {
        showingPanel = false
        if (wide) return
        panelScroll.visibility = View.GONE
        categoryScroll.visibility = View.VISIBLE
        val row = selected?.let { rows[it.id] } ?: rows.values.firstOrNull()
        SettingsControls.restoreAccessibilityFocus(categoryScroll, row)
    }

    override fun onResume() {
        super.onResume()
        if (!wide && !showingPanel) {
            val row = selected?.let { rows[it.id] } ?: return
            SettingsControls.restoreAccessibilityFocus(categoryScroll, row)
        }
    }

    /** Apply writes and stays open, so a second value can be tried with the same window. */
    private fun applyChanges() {
        val result = draft.apply()
        if (!result.ok) {
            report(result)
            return
        }
        syncLanguageFromDraft()
    }

    /** OK writes and closes. It only closes when the values really were written. */
    private fun commitAndClose() {
        if (!draft.isAvailable) {
            // Nothing was read, so there is nothing to write and nothing to lose.
            Toast.makeText(this, R.string.settings_needs_reader, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val result = draft.apply()
        if (result.ok) {
            syncLanguageFromDraft()
            finish()
        } else {
            report(result)
        }
    }

    /** Cancel restores the values from the moment the window opened, then closes. */
    private fun cancelAndClose() {
        if (!draft.isAvailable || !draft.needsRestore() || restoreFailed) {
            finish()
            return
        }
        val result = draft.cancel()
        if (result.ok) {
            syncLanguageFromDraft()
            finish()
            return
        }
        restoreFailed = true
        report(result)
    }

    private fun syncLanguageFromDraft() {
        val lang = draft.getString("language", LocaleHelper.savedLanguage(this))
        SpeechBridge.setLanguage(lang)
        LocaleHelper.applyLanguage(this, lang)
    }

    private fun report(result: SettingsDraft.WriteResult) {
        val text = result.summary()
        val message = if (text.isEmpty()) getString(R.string.settings_needs_reader) else text
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    /** Back goes to the list first, then behaves like Cancel. */
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!wide && showingPanel) {
            showList()
            return
        }
        cancelAndClose()
    }

    private fun wrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(MATCH, WRAP)

    private fun fill(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(MATCH, MATCH)

    companion object {
        /** Optional category id (for example "speech") to open directly. */
        const val EXTRA_CATEGORY = "category"

        private const val TABLET_MIN_WIDTH_DP = 600
        private const val LIST_WEIGHT = 2f
        private const val PANEL_WEIGHT = 3f

        private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    }
}
