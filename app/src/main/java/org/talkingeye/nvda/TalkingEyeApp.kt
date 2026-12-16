package org.talkingeye.nvda

import android.app.Application

/**
 * Direct-Boot safe Application entry point.
 *
 * Chaquopy's default PyApplication immediately accesses credential-encrypted filesDir inside
 * Application.onCreate(), which fails before the first unlock (BFU). This class starts Python
 * when user storage is unlocked and defers it cleanly until ACTION_USER_UNLOCKED during Direct Boot.
 */
class TalkingEyeApp : Application() {

    override fun onCreate() {
        super.onCreate()
        DeviceStorage.ensurePythonStarted(this)
    }
}
