package org.talkingeye.nvda.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import org.talkingeye.nvda.DiagnosticLog
import org.talkingeye.nvda.R

/**
 * NVDA's Privacy and Security panel: lets the user raise diagnostic logging detail when
 * troubleshooting issues (such as app compatibility or gestures), while strictly keeping
 * keystrokes and passwords excluded at every level.
 */
object PrivacyPanel {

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

        add(
            SettingsControls.paragraph(
                context,
                context.getString(R.string.nvda_privacy_description),
            ),
        )

        val currentLevel = draft.getString(
            "diagnosticLogLevel",
            DiagnosticLog.getLevelKey(context),
        )
        add(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_privacy_logging_level),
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

        add(
            SettingsControls.actionButton(
                context,
                context.getString(R.string.nvda_privacy_save_report),
            ) {
                val appContext = context.applicationContext
                Thread {
                    val savedPath = DiagnosticLog.saveReportToDownloads(appContext)
                    column.post {
                        Toast.makeText(
                            context,
                            context.getString(R.string.nvda_privacy_report_saved, savedPath),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }.start()
            },
        )

        add(
            SettingsControls.actionButton(
                context,
                context.getString(R.string.nvda_privacy_clear_log),
            ) {
                DiagnosticLog.clearAll(context.applicationContext)
                Toast.makeText(
                    context,
                    R.string.nvda_privacy_log_cleared,
                    Toast.LENGTH_SHORT,
                ).show()
            },
        )

        return column
    }
}
