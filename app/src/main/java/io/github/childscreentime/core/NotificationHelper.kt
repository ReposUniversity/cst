package io.github.childscreentime.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.childscreentime.R
import io.github.childscreentime.model.Credit
import io.github.childscreentime.ui.activities.MainActivity

object NotificationHelper {
    private const val TAG = "NotificationHelper"
    private const val WARNING_CHANNEL_ID = "expiration_warnings"
    private const val WARNING_NOTIFICATION_ID = 1002
    private const val MIN_WARNING_INTERVAL = 60_000L
    private var lastWarningTime = 0L
    private var lastWarningMinutes = -1L

    fun initializeNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                WARNING_CHANNEL_ID,
                "Time Expiration Warnings",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Warnings when screen time is about to expire"
                enableVibration(true)
                enableLights(true)
                setShowBadge(true)
            }
            manager.createNotificationChannel(channel)
            Log.d(TAG, "Notification channels initialized")
        }
    }

    fun showExpirationWarning(context: Context, credit: Credit, durationMinutes: Long) {
        val remainingMinutes = credit.minutes - durationMinutes
        if (remainingMinutes != 1L) return

        val currentTime = System.currentTimeMillis()
        if (lastWarningMinutes == 1L && currentTime - lastWarningTime < MIN_WARNING_INTERVAL) {
            Log.d(TAG, "1-minute warning already shown recently - skipping")
            return
        }
        lastWarningTime = currentTime
        lastWarningMinutes = remainingMinutes

        Log.d(TAG, "Showing 1-minute warning notification")
        initializeNotificationChannels(context)
        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0,
        )
        val notification = NotificationCompat.Builder(context, WARNING_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle("Screen Time Warning")
            .setContentText("1 minute remaining!")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Your screen time will expire in 1 minute. The screen will be blocked when time runs out."))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (manager != null) {
            manager.notify(WARNING_NOTIFICATION_ID, notification)
            Log.d(TAG, "Showed 1-minute warning notification")
        } else {
            Log.e(TAG, "NotificationManager is null - cannot show expiration warning")
        }
    }

    fun resetWarningTracking() {
        lastWarningTime = 0
        lastWarningMinutes = -1
        Log.d(TAG, "Warning tracking reset - notifications can be shown again")
    }
}
