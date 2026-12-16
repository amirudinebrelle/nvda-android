package org.talkingeye.nvda.settings

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import org.talkingeye.nvda.R
import kotlin.math.roundToInt

/**
 * The small set of rows every NVDA settings panel is made of.
 *
 * Every row is a normal Android widget so the system screen reader announces its role and
 * state by itself: a switch is a switch, a slider is a slider, a choice is a button that
 * opens a single-choice dialog. Rows only report the new value; the panel writes it into
 * the [SettingsDraft]. Nothing here calls the reader.
 */
object SettingsControls {

    /** A heading for a group inside one panel. Focusable so it is read, not skipped. */
    fun sectionHeader(context: Context, title: String): TextView = TextView(context).apply {
        text = title
        textSize = 20f
        isFocusable = true
        setPadding(0, dp(context, 12), 0, dp(context, 4))
    }

    /** A plain paragraph: explanations, warnings and the reason a category is empty. */
    fun paragraph(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 18f
        isFocusable = true
        setPadding(0, dp(context, 4), 0, dp(context, 8))
    }

    /** A labelled on/off row. */
    fun switchRow(
        context: Context,
        label: String,
        checked: Boolean,
        onChanged: (Boolean) -> Unit,
    ): Switch = Switch(context).apply {
        text = label
        isFocusable = true
        isChecked = checked
        setOnCheckedChangeListener { _, value -> onChanged(value) }
    }

    /**
     * A slider with its current value written above it.
     *
     * The bar runs from 0 to max-min and the callback receives the real value, so a range
     * that does not start at zero (capital pitch, for example) stays readable.
     */
    fun sliderRow(
        context: Context,
        label: String,
        value: Int,
        min: Int,
        max: Int,
        onChanged: (Int) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 4), 0, dp(context, 8))
        }
        val caption = TextView(context).apply {
            textSize = 18f
            isFocusable = true
        }
        val bar = SeekBar(context).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = (value - min).coerceIn(0, this.max)
            isFocusable = true
        }

        fun show(position: Int) {
            val real = min + position
            caption.text = label + ": " + real
            bar.contentDescription = label + context.getString(R.string.reader_separator) + real
        }

        show(bar.progress)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                show(progress)
                if (fromUser) onChanged(min + progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        row.addView(caption, matchParent())
        row.addView(bar, matchParent())
        return row
    }

    /**
     * A button that shows the current choice and opens a single-choice dialog.
     *
     * The caller keeps [options] and [selected] in step with its draft and calls
     * [updateChoice] after a choice, so the button always reads as the real value.
     */
    fun choiceRow(
        context: Context,
        label: String,
        selectedText: String,
        options: List<String>,
        selected: Int,
        onChoose: (Int) -> Unit,
    ): Button = Button(context).apply {
        updateChoice(this, label, selectedText)
        setOnClickListener {
            if (options.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(context)
                .setTitle(label)
                .setSingleChoiceItems(options.toTypedArray(), selected) { dialog, which ->
                    onChoose(which)
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.settings_cancel, null)
                .show()
        }
    }

    /** Refresh the text a choice row shows after the draft changed. */
    fun updateChoice(button: Button, label: String, selectedText: String) {
        button.text = label + ": " + selectedText
        button.contentDescription = button.text
    }

    /**
     * A button backed by `(valueKey, displayLabel)` pairs that tracks the current choice inside its
     * click dialog without needing caller-side list translation.
     */
    fun namedChoiceRow(
        context: Context,
        label: String,
        options: List<Pair<String, String>>,
        current: String,
        onChoose: (String) -> Unit,
    ): Button {
        val values = options.map { it.first }
        val names = options.map { it.second }
        var selected = values.indexOf(current)
        val button = actionButton(context, label) {}
        fun show() {
            if (selected in names.indices) {
                val text = if (label.trimEnd().endsWith(":")) {
                    label + " " + names[selected]
                } else {
                    label + ": " + names[selected]
                }
                button.text = text
                button.contentDescription = text
            } else {
                button.text = label
                button.contentDescription = label
            }
            button.isEnabled = names.isNotEmpty()
        }
        show()
        button.setOnClickListener {
            if (names.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(context)
                .setTitle(label)
                .setSingleChoiceItems(names.toTypedArray(), selected) { dialog, which ->
                    selected = which
                    show()
                    onChoose(values[which])
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.settings_cancel, null)
                .show()
        }
        return button
    }

    /**
     * A whole-number row. It opens a dialog with a numeric field and keeps the dialog open
     * when the value is out of range, so a typo cannot quietly become a setting.
     */
    fun numericRow(
        context: Context,
        label: String,
        value: Int,
        min: Int,
        max: Int,
        onChanged: (Int) -> Unit,
    ): Button {
        val button = Button(context).apply {
            text = label + ": " + value
            contentDescription = text
            isFocusable = true
        }
        button.setOnClickListener {
            val field = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                setText(value.toString())
                selectAll()
                isFocusable = true
                contentDescription = label
            }
            val dialog = AlertDialog.Builder(context)
                .setTitle(label)
                .setView(field)
                .setPositiveButton(R.string.settings_ok, null)
                .setNegativeButton(R.string.settings_cancel, null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val parsed = field.text.toString().trim().toIntOrNull()
                    if (parsed == null || parsed < min || parsed > max) {
                        field.error = min.toString() + ".." + max.toString()
                        return@setOnClickListener
                    }
                    onChanged(parsed)
                    button.text = label + ": " + parsed
                    button.contentDescription = button.text
                    dialog.dismiss()
                }
            }
            dialog.show()
            field.requestFocus()
        }
        return button
    }

    /** A plain action, such as Change on the speech panel. */
    fun actionButton(context: Context, label: String, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            contentDescription = label
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** Scroll to [target] (when inside [scrollView]) and move Accessibility Focus back to it cleanly. */
    fun restoreAccessibilityFocus(scrollView: android.widget.ScrollView?, target: android.view.View?) {
        target ?: return
        target.post {
            if (scrollView != null && target.windowToken != null) {
                val rect = android.graphics.Rect()
                target.getDrawingRect(rect)
                try {
                    scrollView.offsetDescendantRectToMyCoords(target, rect)
                    val targetY = (rect.top - scrollView.height / 3).coerceAtLeast(0)
                    scrollView.scrollTo(0, targetY)
                } catch (_: Throwable) {
                }
            }
            target.requestFocus()
            target.performAccessibilityAction(
                android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                null,
            )
            target.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
        }
    }

    /** Mark a desktop NVDA setting that is not implemented on Android yet. */
    fun <T : android.view.View> markNotAvailableYet(context: Context, view: T): T {
        val tag = context.getString(R.string.nvda_setting_not_available_yet)
        val sep = context.getString(R.string.reader_separator)
        when (view) {
            is Button -> {
                val base = view.text?.toString().orEmpty()
                val text = if (base.isEmpty()) tag else "$base ($tag)"
                view.text = text
                view.contentDescription = if (base.isEmpty()) tag else "$base$sep$tag"
                view.isEnabled = false
                view.alpha = 0.65f
            }
            is LinearLayout -> {
                for (i in 0 until view.childCount) {
                    val child = view.getChildAt(i)
                    if (child is TextView && child !is Button) {
                        val base = child.text?.toString().orEmpty()
                        child.text = if (base.isEmpty()) tag else "$base ($tag)"
                    } else if (child is SeekBar) {
                        val baseDesc = child.contentDescription?.toString().orEmpty()
                        child.contentDescription = if (baseDesc.isEmpty()) tag else "$baseDesc$sep$tag"
                        child.isEnabled = false
                    }
                    child.alpha = 0.65f
                }
            }
            else -> {
                val base = view.contentDescription?.toString().orEmpty()
                view.contentDescription = if (base.isEmpty()) tag else "$base$sep$tag"
                view.isEnabled = false
                view.alpha = 0.65f
            }
        }
        view.isFocusable = true
        return view
    }

    /** A little padding for the rows; the layout itself uses wraps and weights only. */
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    private fun matchParent(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
}
