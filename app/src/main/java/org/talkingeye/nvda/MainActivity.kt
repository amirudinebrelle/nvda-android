package org.talkingeye.nvda

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.talkingeye.nvda.settings.NvdaSettingsActivity
import org.talkingeye.nvda.settings.PreferencesScreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app screen does one job: tell the user whether the reader is running, and give them the two
 * things they need from here. Nothing on this screen is decoration, and nothing speaks by itself.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var state: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LocaleHelper.ensureInitialLocale(this)
        GesturePrefs.attach(this)

        state = TextView(this).apply {
            textSize = 20f
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val accessibilityButton = Button(this).apply {
            text = getString(R.string.ui_open_accessibility)
        }
        accessibilityButton.setOnClickListener { openAccessibilitySettings() }

        val speechButton = Button(this).apply {
            text = getString(R.string.ui_open_speech_settings)
        }
        speechButton.setOnClickListener {
            openNvdaSettings("speech")
        }

        val keyboardButton = Button(this).apply {
            text = getString(R.string.ui_open_keyboard_settings)
        }
        keyboardButton.setOnClickListener {
            openNvdaSettings("keyboard")
        }

        val nvdaSettingsButton = Button(this).apply {
            text = getString(R.string.nvda_settings_title)
        }
        nvdaSettingsButton.setOnClickListener {
            startActivity(Intent(this, NvdaSettingsActivity::class.java))
        }

        val preferencesButton = Button(this).apply {
            text = getString(R.string.nvda_preferences_title)
        }
        preferencesButton.setOnClickListener {
            startActivity(Intent(this, PreferencesScreen::class.java))
        }

        val gesturesButton = Button(this).apply {
            text = getString(R.string.ui_open_gestures)
        }
        gesturesButton.setOnClickListener {
            openSettings(SettingsActivity.SECTION_GESTURES)
        }

        val menuButton = Button(this).apply {
            text = getString(R.string.ui_open_menu)
        }
        menuButton.setOnClickListener {
            openSettings(SettingsActivity.SECTION_MENU)
        }

        val saveButton = Button(this).apply {
            text = getString(R.string.ui_save_report)
        }
        saveButton.setOnClickListener { requestSaveReport() }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 64, 32, 32)
            addView(state)
            addView(accessibilityButton)
            addView(speechButton)
            addView(keyboardButton)
            addView(gesturesButton)
            addView(menuButton)
            addView(nvdaSettingsButton)
            addView(preferencesButton)
            addView(saveButton)
        }

        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** One short sentence about the only thing that matters: is the reader on? */
    private fun refresh() {
        state.text = if (isServiceEnabled()) {
            getString(R.string.ui_service_on)
        } else {
            getString(R.string.ui_service_off)
        }

        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(this))
            }
        } catch (t: Throwable) {
            state.text = getString(R.string.ui_service_off)
        }
    }

    private fun isServiceEnabled(): Boolean {
        val expected = ComponentName(this, ReaderService::class.java)
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    private fun openSettings(section: String) {
        val intent = Intent(this, SettingsActivity::class.java)
        intent.putExtra(SettingsActivity.EXTRA_SECTION, section)
        startActivity(intent)
    }

    /** The NVDA settings window, optionally opened on one category. */
    private fun openNvdaSettings(category: String) {
        val intent = Intent(this, NvdaSettingsActivity::class.java)
        intent.putExtra(NvdaSettingsActivity.EXTRA_CATEGORY, category)
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (missing: ActivityNotFoundException) {
            Toast.makeText(this, R.string.ui_accessibility_missing, Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestSaveReport() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = REPORT_MIME_TYPE
            putExtra(Intent.EXTRA_TITLE, "$REPORT_FILE_PREFIX-$stamp.txt")
        }

        try {
            startActivityForResult(intent, REQUEST_SAVE_REPORT)
        } catch (unsupported: ActivityNotFoundException) {
            Toast.makeText(this, R.string.report_save_unsupported, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode != REQUEST_SAVE_REPORT || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        writeReport(uri)
    }

    private fun writeReport(uri: Uri) {
        val appContext = applicationContext

        Thread {
            val saved = try {
                val report = DiagnosticLog.buildReport(appContext)
                contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                    stream.write(report.toByteArray(Charsets.UTF_8))
                } != null
            } catch (problem: Throwable) {
                false
            }

            runOnUiThread {
                val message = if (saved) R.string.report_saved else R.string.report_save_failed
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private companion object {
        const val REQUEST_SAVE_REPORT = 1001
        const val REPORT_MIME_TYPE = "text/plain"
        const val REPORT_FILE_PREFIX = "talking-eye-nvda-report"
    }
}
