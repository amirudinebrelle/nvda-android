package org.talkingeye.nvda

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import org.json.JSONArray
import org.json.JSONObject

/**
 * The two list screens NVDA keeps behind buttons: the speech dictionaries and symbol pronunciation.
 *
 * Both are plain dialogs over NVDA's own data. Python owns the entries and the saving; this file
 * only shows them, so there is one copy of every dictionary and symbol on the device.
 */
internal object SpeechLists {

    private fun module(name: String = "reader"): PyObject = Python.getInstance().getModule(name)

    private fun call(name: String, vararg args: Any?): String =
        try {
            module().callAttr(name, *args).toString()
        } catch (problem: Throwable) {
            "ERROR: " + problem
        }

    private fun toast(activity: Activity, text: String) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }

    /** One dictionary: its entries, with Add and, per entry, edit and remove. */
    fun showDictionary(activity: Activity, kind: String) {
        val data = try {
            JSONObject(call("get_dictionary", kind))
        } catch (problem: Throwable) {
            toast(activity, "ERROR: " + problem)
            return
        }
        val entries = data.optJSONArray("entries") ?: JSONArray()
        val rows = ArrayList<String>()
        for (index in 0 until entries.length()) {
            val entry = entries.getJSONObject(index)
            val pattern = entry.optString("pattern")
            val replacement = entry.optString("replacement")
            val note = entry.optString("comment")
            rows.add(
                if (note.isNotEmpty()) "$pattern ← $replacement ($note)" else "$pattern ← $replacement",
            )
        }
        if (rows.isEmpty()) {
            rows.add(activity.getString(R.string.settings_empty_dictionary))
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle(data.optString("name", kind))
            .setItems(rows.toTypedArray()) { _, which ->
                if (entries.length() == 0) return@setItems
                editEntry(activity, kind, entries.getJSONObject(which))
            }
            .setPositiveButton(R.string.settings_add) { _, _ ->
                editEntry(activity, kind, null)
            }
            .setNegativeButton(R.string.settings_close, null)
        if (data.optBoolean("enabled", true).not()) {
            builder.setNeutralButton(R.string.settings_enabled) { _, _ ->
                call("set_dictionary_enabled", kind, true)
                showDictionary(activity, kind)
            }
        }
        builder.show()
    }

    /** Add a new entry, or edit an existing one. */
    private fun editEntry(activity: Activity, kind: String, entry: JSONObject?) {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
        }
        val patternField = EditText(activity).apply {
            hint = activity.getString(R.string.settings_pattern)
            setText(entry?.optString("pattern") ?: "")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val replacementField = EditText(activity).apply {
            hint = activity.getString(R.string.settings_replacement)
            setText(entry?.optString("replacement") ?: "")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val commentField = EditText(activity).apply {
            hint = activity.getString(R.string.settings_comment)
            setText(entry?.optString("comment") ?: "")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val caseSwitch = Switch(activity).apply {
            text = activity.getString(R.string.settings_case_sensitive)
            isChecked = entry?.optBoolean("caseSensitive", true) ?: true
        }
        var type = entry?.optInt("type", 0) ?: 0
        val typeButton = Button(activity)
        val typeLabels = ArrayList<String>()
        val typeValues = ArrayList<Int>()
        try {
            val types = JSONArray(call("get_dictionary_types"))
            for (index in 0 until types.length()) {
                val pair = types.getJSONArray(index)
                typeValues.add(pair.optInt(0))
                typeLabels.add(pair.optString(1).replace("&", ""))
            }
        } catch (problem: Throwable) {
            toast(activity, "ERROR: " + problem)
        }
        fun showType() {
            val position = typeValues.indexOf(type)
            typeButton.text = activity.getString(R.string.settings_type) + ": " +
                (if (position >= 0) typeLabels[position] else "")
        }
        showType()
        typeButton.setOnClickListener {
            AlertDialog.Builder(activity)
                .setTitle(R.string.settings_type)
                .setSingleChoiceItems(typeLabels.toTypedArray(), typeValues.indexOf(type)) { dialog, which ->
                    type = typeValues[which]
                    showType()
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.settings_cancel, null)
                .show()
        }
        column.addView(patternField)
        column.addView(replacementField)
        column.addView(commentField)
        column.addView(typeButton)
        column.addView(caseSwitch)

        val builder = AlertDialog.Builder(activity)
            .setTitle(if (entry == null) activity.getString(R.string.settings_add) else entry.optString("pattern"))
            .setView(ScrollView(activity).apply { addView(column) })
            .setPositiveButton(R.string.settings_ok) { _, _ ->
                val payload = JSONObject()
                payload.put("pattern", patternField.text.toString())
                payload.put("replacement", replacementField.text.toString())
                payload.put("comment", commentField.text.toString())
                payload.put("type", type)
                payload.put("caseSensitive", caseSwitch.isChecked)
                val index = entry?.optInt("index", -1) ?: -1
                val result = call("save_dictionary_entry", kind, index, payload.toString())
                if (result != "ok") toast(activity, result)
                showDictionary(activity, kind)
            }
            .setNegativeButton(R.string.settings_cancel, null)
        if (entry != null) {
            builder.setNeutralButton(R.string.settings_remove) { _, _ ->
                val result = call("delete_dictionary_entry", kind, entry.optInt("index", -1))
                if (result != "ok") toast(activity, result)
                showDictionary(activity, kind)
            }
        }
        builder.show()
    }

    /** Symbol pronunciation: find a symbol, then change what is spoken and at which level. */
    fun showSymbols(activity: Activity) {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
        }
        val filter = EditText(activity).apply {
            hint = activity.getString(R.string.settings_filter)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.settings_symbol_pronunciation)
            .setView(ScrollView(activity).apply {
                addView(column)
            })
            .setNegativeButton(R.string.settings_close, null)
            .create()
        column.addView(filter)
        column.addView(results)

        fun refresh() {
            results.removeAllViews()
            val data = try {
                JSONObject(call("search_symbols", filter.text.toString()))
            } catch (problem: Throwable) {
                toast(activity, "ERROR: " + problem)
                return
            }
            val symbols = data.optJSONArray("symbols") ?: JSONArray()
            if (symbols.length() == 0) {
                results.addView(TextView(activity).apply { text = activity.getString(R.string.settings_no_results) })
                return
            }
            for (index in 0 until symbols.length()) {
                val symbol = symbols.getJSONObject(index)
                val identifier = symbol.optString("identifier")
                val replacement = symbol.optString("replacement")
                val level = symbol.optInt("level", 0)
                results.addView(
                    Button(activity).apply {
                        text = "$identifier: $replacement ($level)"
                        contentDescription = text
                        setOnClickListener {
                            editSymbol(activity, identifier, replacement, level) { refresh() }
                        }
                    },
                )
            }
        }
        filter.setOnEditorActionListener { _, _, _ ->
            refresh()
            true
        }
        dialog.setOnShowListener { refresh() }
        dialog.show()
    }

    private fun editSymbol(
        activity: Activity,
        identifier: String,
        replacement: String,
        level: Int,
        onDone: () -> Unit,
    ) {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
        }
        val symbolLabel = TextView(activity).apply {
            text = activity.getString(R.string.settings_symbol) + ": " + identifier
            textSize = 18f
        }
        val replacementField = EditText(activity).apply {
            hint = activity.getString(R.string.settings_replacement)
            setText(replacement)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val levelLabels = ArrayList<String>()
        val levelValues = ArrayList<Int>()
        try {
            val levels = JSONObject(call("get_symbol_levels")).optJSONArray("levels") ?: JSONArray()
            for (index in 0 until levels.length()) {
                val pair = levels.getJSONArray(index)
                levelValues.add(pair.optInt(0))
                levelLabels.add(pair.optString(1))
            }
        } catch (problem: Throwable) {
            toast(activity, "ERROR: " + problem)
        }
        var chosenLevel = level
        val levelButton = Button(activity)
        fun showLevel() {
            val position = levelValues.indexOf(chosenLevel)
            levelButton.text = activity.getString(R.string.settings_level) + ": " +
                (if (position >= 0) levelLabels[position] else chosenLevel.toString())
        }
        showLevel()
        levelButton.setOnClickListener {
            AlertDialog.Builder(activity)
                .setTitle(R.string.settings_level)
                .setSingleChoiceItems(
                    levelLabels.toTypedArray(),
                    levelValues.indexOf(chosenLevel),
                ) { dialog, which ->
                    chosenLevel = levelValues[which]
                    showLevel()
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.settings_cancel, null)
                .show()
        }
        column.addView(symbolLabel)
        column.addView(replacementField)
        column.addView(levelButton)
        AlertDialog.Builder(activity)
            .setTitle(R.string.settings_symbol_pronunciation)
            .setView(ScrollView(activity).apply { addView(column) })
            .setPositiveButton(R.string.settings_ok) { _, _ ->
                val result = call("save_symbol", identifier, replacementField.text.toString(), chosenLevel)
                if (result != "ok") toast(activity, result)
                onDone()
            }
            .setNeutralButton(R.string.settings_remove) { _, _ ->
                val result = call("delete_symbol", identifier)
                if (result != "ok") toast(activity, result)
                onDone()
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }
}
