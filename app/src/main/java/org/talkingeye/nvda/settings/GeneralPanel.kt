package org.talkingeye.nvda.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.talkingeye.nvda.DiagnosticLog
import org.talkingeye.nvda.LocaleHelper
import org.talkingeye.nvda.R

/**
 * NVDA's General category: language selector (including all bundled NVDA locales),
 * save configuration on exit, start/exit sounds, and diagnostic log level.
 */
object GeneralPanel {

    fun createView(context: Context, draft: SettingsDraft): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun add(view: View) {
            column.addView(
                view,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        val options = buildLanguageOptions(context, draft)
        val currentLanguage = draft.getString("language", LocaleHelper.savedLanguage(context))
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_general_language),
                options,
                currentLanguage,
            ) { chosen ->
                draft.set("language", chosen)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_general_save_on_exit),
                draft.getBoolean("saveConfigurationOnExit", true),
            ) { checked ->
                draft.set("saveConfigurationOnExit", checked)
            },
        )

        add(
            SettingsControls.switchRow(
                context,
                context.getString(R.string.nvda_general_start_exit_sounds),
                draft.getBoolean("playStartAndExitSounds", true),
            ) { checked ->
                draft.set("playStartAndExitSounds", checked)
            },
        )

        val currentLevel = draft.getString(
            "diagnosticLogLevel",
            DiagnosticLog.getLevelKey(context),
        )
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_general_logging_level),
                listOf(
                    "minimal" to context.getString(R.string.nvda_privacy_level_minimal),
                    "info" to context.getString(R.string.nvda_privacy_level_info),
                    "detailed" to context.getString(R.string.nvda_privacy_level_detailed),
                ),
                currentLevel,
            ) { chosen ->
                draft.set("diagnosticLogLevel", chosen)
            },
        )

        return column
    }

    private fun buildLanguageOptions(context: Context, draft: SettingsDraft): List<Pair<String, String>> {
        val raw = draft.get("availableLanguages") as? JSONArray
        val options = ArrayList<Pair<String, String>>()
        if (raw != null && raw.length() > 0) {
            for (index in 0 until raw.length()) {
                val entry = raw.optJSONArray(index) ?: continue
                val code = entry.optString(0).trim()
                if (code.isEmpty()) continue
                val label = if (code == "Windows") {
                    context.getString(R.string.nvda_general_language_system)
                } else {
                    entry.optString(1).ifBlank { code }
                }
                options.add(code to label)
            }
        }
        if (options.isEmpty()) {
            options.add("Windows" to context.getString(R.string.nvda_general_language_system))
            options.add("en" to context.getString(R.string.nvda_general_language_en))
            options.add("ar" to context.getString(R.string.nvda_general_language_ar))
        }
        return options
    }
}
