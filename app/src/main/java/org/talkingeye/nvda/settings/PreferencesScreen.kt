package org.talkingeye.nvda.settings

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import org.talkingeye.nvda.R
import org.talkingeye.nvda.SettingsActivity
import org.talkingeye.nvda.SpeechLists

/**
 * NVDA's Preferences menu as one screen.
 *
 * Five entries in NVDA's order: the screen title, then Settings, Speech dictionaries,
 * Punctuation/symbol pronunciation and Input gestures. Settings opens the NVDA settings
 * window; the two speech lists and the input gestures screen already exist, so this screen
 * only routes to them and holds no settings of its own.
 *
 * The dictionary item opens the three dictionaries NVDA offers — default, voice and
 * temporary — and each one is the existing dictionary screen for that kind.
 */
class PreferencesScreen : AppCompatActivity() {

    private var rootScroll: ScrollView? = null
    private var lastClickedButton: Button? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.nvda_preferences_title)

        val pad = SettingsControls.dp(this, 16)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        column.addView(
            action(getString(R.string.nvda_preferences_settings)) { btn ->
                lastClickedButton = btn
                startActivity(Intent(this@PreferencesScreen, NvdaSettingsActivity::class.java))
            },
        )
        column.addView(
            action(getString(R.string.nvda_category_privacy_security)) { btn ->
                lastClickedButton = btn
                startActivity(
                    Intent(this@PreferencesScreen, NvdaSettingsActivity::class.java)
                        .putExtra(NvdaSettingsActivity.EXTRA_CATEGORY, "privacy_security"),
                )
            },
        )
        column.addView(
            action(getString(R.string.settings_dictionaries)) { btn ->
                lastClickedButton = btn
                chooseDictionary()
            },
        )
        column.addView(
            action(getString(R.string.settings_symbol_pronunciation)) { btn ->
                lastClickedButton = btn
                SpeechLists.showSymbols(this@PreferencesScreen)
            },
        )
        column.addView(
            action(getString(R.string.nvda_preferences_gestures)) { btn ->
                lastClickedButton = btn
                openGestures()
            },
        )

        val scroll = ScrollView(this).apply { addView(column) }
        rootScroll = scroll
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        SettingsControls.restoreAccessibilityFocus(rootScroll, lastClickedButton)
    }

    /**
     * One menu entry. It is a button, so the screen reader announces its role and reads the
     * label from the resource instead of a hand-written description.
     */
    private fun action(label: String, onClick: (Button) -> Unit): Button =
        SettingsControls.actionButton(this, label) {}.also { btn ->
            btn.setOnClickListener { onClick(btn) }
        }

    /**
     * NVDA keeps three speech dictionaries. The choice is the same three NVDA names, in
     * NVDA's order; the screens themselves belong to [SpeechLists].
     */
    private fun chooseDictionary() {
        val kinds = listOf(
            "default" to R.string.settings_dictionary_default,
            "voice" to R.string.settings_dictionary_voice,
            "temp" to R.string.settings_dictionary_temp,
        )
        val labels = kinds.map { getString(it.second) }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_dictionaries)
            .setItems(labels.toTypedArray()) { _, which ->
                SpeechLists.showDictionary(this@PreferencesScreen, kinds[which].first)
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    /** Input gestures is the existing gestures section of the older settings activity. */
    private fun openGestures() {
        val intent = Intent(this, SettingsActivity::class.java)
        intent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_GESTURES)
        startActivity(intent)
    }
}
