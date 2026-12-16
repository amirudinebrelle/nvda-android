package org.talkingeye.nvda

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Tracks locked boot and first-unlock completion so Direct Boot accessibility speech transitions
 * seamlessly into full NVDA + eSpeak operation after the user unlocks.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        DiagnosticLog.attach(context)
        val unlocked = DeviceStorage.isUserUnlocked(context)
        DiagnosticLog.info("bootReceiver action=$action userUnlocked=$unlocked")
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_USER_UNLOCKED) {
            DeviceStorage.ensurePythonStarted(context)
            ReaderService.notifyUserUnlocked()
        }
    }
}
