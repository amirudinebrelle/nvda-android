package org.talkingeye.nvda.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.talkingeye.nvda.GesturePrefs
import org.talkingeye.nvda.R
import org.talkingeye.nvda.ocr.OcrController

/**
 * OCR panel mapped to NVDA's OCR category slot: selects dynamic offline OCR script/language.
 */
object OcrPanel {

    fun createView(context: Context, draft: SettingsDraft): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val currentOcrLang = draft.getString("ocrLanguage", GesturePrefs.ocrLanguage(context))
        val ocrChoices = parseOcrLanguageChoices(context, currentOcrLang)
        column.addView(
            SettingsControls.namedChoiceRow(
                context,
                context.getString(R.string.nvda_touch_ocr_language),
                ocrChoices,
                currentOcrLang,
            ) { chosen ->
                draft.set("ocrLanguage", chosen)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        return column
    }

    private fun parseOcrLanguageChoices(context: Context, current: String): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>()
        try {
            val arr = JSONArray(OcrController.availableLanguagesJson(context))
            for (i in 0 until arr.length()) {
                val item = arr.optJSONArray(i) ?: continue
                val id = item.optString(0)
                val label = item.optString(1)
                if (id.isNotBlank()) list.add(id to (label.ifBlank { id }))
            }
        } catch (_: Throwable) {
        }
        if (list.none { it.first == current }) {
            list.add(current to current)
        }
        return list
    }
}
