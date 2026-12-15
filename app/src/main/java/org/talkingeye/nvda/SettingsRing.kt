package org.talkingeye.nvda

import android.content.Context
import com.chaquo.python.Python
import org.json.JSONObject

/**
 * The settings ring: change a speech setting with a gesture, without opening the screen.
 *
 * The same idea as TalkBack's and NVDA's ring - one gesture picks the setting, another changes it,
 * and every step is spoken. The values themselves are read from and written to NVDA's config
 * through the same Python entry points the settings screen uses, so the two cannot disagree.
 */
internal class SettingsRing(private val context: Context, private val speak: (String) -> Unit) {

    private var index = -1

    private val settings = listOf(
        "rate",
        "pitch",
        "volume",
        "inflection",
        "variant",
        "symbolLevel",
        "spelling",
        "rateBoost",
        "autoLanguage",
        "autoDialect",
        "speechMode",
    )

    fun next() = move(1)

    fun previous() = move(-1)

    fun change(forward: Boolean) {
        if (index < 0) index = 0
        val name = settings[index]
        val values = read()
        when (name) {
            "rate", "pitch", "volume", "inflection" -> {
                val current = values.optInt(name, 50)
                val next = (current + if (forward) STEP else -STEP).coerceIn(0, 100)
                write(name, next)
                speak(label(name) + ": " + next)
            }
            "variant" -> cycleVariant(values, forward)
            "speechMode" -> {
                // NVDA's own cycle, in Python, so the exclusion list and the mode names are
                // NVDA's and not a second copy kept here.
                val result = try {
                    module().callAttr("cycle_speech_mode", forward).toString()
                } catch (problem: Throwable) {
                    problem.toString()
                }
                speak(label("speechMode") + ": " + speechModeLabel(read(), result))
            }
            "symbolLevel" -> {
                val current = values.optInt("symbolLevel", 0)
                val next = (current + if (forward) 1 else -1).coerceIn(0, 3)
                write(name, next)
                speak(label(name) + ": " + symbolLevelLabel(next))
            }
            else -> {
                val current = values.optBoolean(name, false)
                write(name, !current)
                speak(label(name) + ": " + if (!current) ON else OFF)
            }
        }
    }

    private fun move(direction: Int) {
        if (settings.isEmpty()) return
        index = if (index < 0) {
            if (direction > 0) 0 else settings.lastIndex
        } else {
            (index + direction + settings.size) % settings.size
        }
        val name = settings[index]
        val values = read()
        val shown = when (name) {
            "variant" -> variantName(values, values.optString("variant", ""))
            "speechMode" -> speechModeLabel(values, values.optString("speechMode", ""))
            "symbolLevel" -> symbolLevelLabel(values.optInt("symbolLevel", 0))
            "spelling", "rateBoost", "autoLanguage", "autoDialect" ->
                if (values.optBoolean(name, false)) ON else OFF
            else -> values.optInt(name, 50).toString()
        }
        speak(label(name) + ": " + shown)
    }

    private fun cycleVariant(values: JSONObject, forward: Boolean) {
        val variants = values.optJSONArray("variants") ?: return
        if (variants.length() == 0) return
        val ids = ArrayList<String>()
        for (i in 0 until variants.length()) ids.add(variants.getJSONArray(i).optString(0))
        val current = ids.indexOf(values.optString("variant", ""))
        val next = if (current < 0) 0 else (current + (if (forward) 1 else -1) + ids.size) % ids.size
        write("variant", ids[next])
        speak(label("variant") + ": " + variantName(values, ids[next]))
    }

    /** The spoken name of a speech mode, in NVDA's own Arabic wording where it has one. */
    private fun speechModeLabel(values: JSONObject, name: String): String {
        val modes = values.optJSONArray("speechModes") ?: return name
        for (i in 0 until modes.length()) {
            val entry = modes.getJSONArray(i)
            if (entry.optString(0) == name) return entry.optString(1)
        }
        return name
    }

    private fun variantName(values: JSONObject, id: String): String {
        val variants = values.optJSONArray("variants") ?: return id
        for (i in 0 until variants.length()) {
            val entry = variants.getJSONArray(i)
            if (entry.optString(0) == id) return entry.optString(1)
        }
        return id
    }

    private fun read(): JSONObject = try {
        JSONObject(module().callAttr("get_settings").toString())
    } catch (problem: Throwable) {
        JSONObject()
    }

    private fun write(name: String, value: Any) {
        try {
            val result = module().callAttr("set_setting", name, value).toString()
            if (result != "ok") speak(result)
        } catch (problem: Throwable) {
            speak(problem.toString())
        }
    }

    private fun module() = Python.getInstance().getModule("reader")

    private fun label(name: String): String = context.getString(
        when (name) {
            "rate" -> R.string.settings_rate
            "pitch" -> R.string.settings_pitch
            "volume" -> R.string.settings_volume
            "inflection" -> R.string.settings_inflection
            "variant" -> R.string.settings_variant
            "symbolLevel" -> R.string.settings_symbol_level
            "spelling" -> R.string.settings_spelling
            "rateBoost" -> R.string.settings_rate_boost
            "autoLanguage" -> R.string.settings_auto_language
            "speechMode" -> R.string.settings_speech_mode
            else -> R.string.settings_auto_dialect
        },
    )

    private fun symbolLevelLabel(position: Int): String = context.getString(
        when (position.coerceIn(0, 3)) {
            0 -> R.string.settings_symbol_none
            1 -> R.string.settings_symbol_some
            2 -> R.string.settings_symbol_most
            else -> R.string.settings_symbol_all
        },
    )

    companion object {
        private const val STEP = 5
        private const val ON = "مُفعَّلة"
        private const val OFF = "متوقفة"
    }
}
