package org.talkingeye.nvda

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Provides Direct Boot (Device-Protected / DE) storage access alongside seamless one-time
 * migration from Credential-Encrypted (CE) storage once the user unlocks the device.
 */
internal object DeviceStorage {

    private const val PREF_MIGRATION = "talkingeye_de_migrated"
    private val migratedPrefs = ConcurrentHashMap.newKeySet<String>()
    private val pythonStartLock = Any()

    @JvmStatic
    fun isUserUnlocked(context: Context): Boolean = try {
        val um = context.getSystemService(UserManager::class.java)
        um?.isUserUnlocked != false
    } catch (_: Throwable) {
        true
    }

    @JvmStatic
    fun deviceContext(context: Context): Context {
        val app = context.applicationContext ?: context
        return if (app.isDeviceProtectedStorage) app else app.createDeviceProtectedStorageContext()
    }

    /**
     * Always read/write critical accessibility & logging prefs in Device-Protected storage so
     * Direct Boot (Before First Unlock) works, migrating legacy CE prefs once after unlock.
     */
    @JvmStatic
    fun prefs(context: Context, name: String): SharedPreferences {
        val deCtx = deviceContext(context)
        if (!migratedPrefs.contains(name) && isUserUnlocked(context)) {
            synchronized(migratedPrefs) {
                if (!migratedPrefs.contains(name) && isUserUnlocked(context)) {
                    try {
                        val marker = deCtx.getSharedPreferences(PREF_MIGRATION, Context.MODE_PRIVATE)
                        if (!marker.getBoolean(name, false)) {
                            deCtx.moveSharedPreferencesFrom(context.applicationContext ?: context, name)
                            marker.edit().putBoolean(name, true).apply()
                        }
                        migratedPrefs.add(name)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        return deCtx.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun deviceFilesDir(context: Context): File = deviceContext(context).filesDir

    /**
     * Start Chaquopy Python only when Credential-Encrypted storage is unlocked; during Direct Boot
     * Android keeps CE filesDir locked so ReaderService runs natively until USER_UNLOCKED arrives.
     */
    @JvmStatic
    fun ensurePythonStarted(context: Context): Boolean {
        if (Python.isStarted()) return true
        if (!isUserUnlocked(context)) return false
        synchronized(pythonStartLock) {
            if (Python.isStarted()) return true
            if (!isUserUnlocked(context)) return false
            val app = context.applicationContext ?: context
            return try {
                Python.start(AndroidPlatform(app))
                true
            } catch (problem: Throwable) {
                DiagnosticLog.add("Python.start deferred/failed: ${problem.javaClass.simpleName}: ${problem.message}")
                false
            }
        }
    }
}
