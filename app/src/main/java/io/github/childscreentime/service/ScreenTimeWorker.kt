package io.github.childscreentime.service

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager

/** Periodically checks screen time and refreshes the blocking state. */
class ScreenTimeWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        executionCount++
        Log.d(TAG, "=== ScreenTimeWorker executing (count: $executionCount) ===")
        return try {
            val context = applicationContext
            val app = ScreenTimeApplication.getFromContext(context)
            val wasBlocked = app.isBlocked()
            Log.d(TAG, "Before updateBlockedState - wasBlocked: $wasBlocked")
            TimeManager.updateBlockedState(context)
            val isNowBlocked = app.isBlocked()
            Log.d(TAG, "After updateBlockedState - isNowBlocked: $isNowBlocked")

            if (!isNowBlocked) {
                val credit = app.getTodayCredit()
                if (credit != null) {
                    val remainingMinutes = credit.minutes - app.getDuration()
                    if (remainingMinutes <= 15) {
                        Log.d(TAG, "Approaching limit ($remainingMinutes min remaining) - triggering foreground service active monitoring")
                        ScreenLockService.updateOverlayState(context)
                    }
                }
            }

            if (wasBlocked != isNowBlocked) {
                Log.d(TAG, "Blocking state changed: $wasBlocked -> $isNowBlocked - updating overlay")
                ScreenLockService.updateOverlayState(context)
            } else {
                Log.d(TAG, "Blocking state unchanged: $isNowBlocked - no overlay update needed")
            }
            checkAndRestartParentDiscoveryService(context)
            Log.d(TAG, "=== ScreenTimeWorker completed successfully ===")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error in ScreenTimeWorker", e)
            Result.retry()
        }
    }

    private fun checkAndRestartParentDiscoveryService(context: Context) {
        try {
            if (!ParentDiscoveryService.isDiscoveryEnabled(context)) {
                Log.v(TAG, "Parent discovery disabled - no action needed")
                return
            }
            if (!ParentDiscoveryService.isServiceActuallyRunning()) {
                Log.w(TAG, "ParentDiscoveryService should be running but isn't - restarting from ScreenTimeWorker")
                ParentDiscoveryService.setDiscoveryEnabled(context, true)
                Log.i(TAG, "Restarted ParentDiscoveryService from ScreenTimeWorker")
            } else {
                Log.v(TAG, "ParentDiscoveryService running correctly")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking/restarting ParentDiscoveryService from ScreenTimeWorker", e)
        }
    }

    companion object {
        private const val TAG = "ScreenTimeWorker"
        private var executionCount = 0
    }
}
