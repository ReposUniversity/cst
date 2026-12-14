package io.github.childscreentime.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.childscreentime.core.ScreenTimeApplication

/** Restores screen-time monitoring after the device boots or the app is updated. */
class StartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Log.i(TAG, "Restoring monitoring after ${intent.action}")
                (context.applicationContext as? ScreenTimeApplication)?.startBackgroundMonitoring()
            }
        }
    }

    private companion object {
        const val TAG = "StartupReceiver"
    }
}
