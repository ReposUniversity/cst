package io.github.childscreentime.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.childscreentime.model.Credit
import io.github.childscreentime.model.FamilyTaskStore
import io.github.childscreentime.service.ParentDiscoveryService
import io.github.childscreentime.service.ScreenLockService
import io.github.childscreentime.ui.activities.MainActivity
import io.github.childscreentime.utils.Utils
import java.util.Calendar

/** Manages time tracking, blocking logic, and extensions. */
object TimeManager {
    private const val TAG = "TimeManager"
    private const val SYNC_INTERVAL_MINUTES = 5L
    @Volatile private var extensionInProgress = false

    fun forceStateCheck(context: Context) {
        Log.d(TAG, "=== FORCED STATE CHECK ===")
        updateBlockedState(context)
    }

    fun updateBlockedState(context: Context): Boolean {
        Log.d(TAG, "=== updateBlockedState called ===")
        val app = ScreenTimeApplication.getFromContext(context)
        val wasBlocked = app.isBlocked()
        val credit = app.getTodayCredit()
        if (credit == null) {
            Log.e(TAG, "Cannot update blocked state - credit is null")
            return false
        }

        val durationMinutes = Utils.millisToMinutes(updateInteractiveEventTracker(context))
        app.setDuration(durationMinutes)
        Log.d(TAG, "=== BLOCKING STATE CHECK === Usage: $durationMinutes minutes, Credit: ${credit.minutes} minutes")

        val unlockedForToday = FamilyTaskStore(context).isTodayUnlocked
        val shouldBlock = !unlockedForToday && durationMinutes >= credit.minutes
        app.setBlocked(shouldBlock)
        Log.d(TAG, "Should block: $shouldBlock (was: $wasBlocked)")
        if (wasBlocked != shouldBlock) {
            Log.d(TAG, "Blocking state changed - notifying ScreenLockService")
            notifyScreenLockService(context)
        } else {
            Log.d(TAG, "Blocking state unchanged - no notification needed")
        }

        if (!shouldBlock && !unlockedForToday && credit.expiresSoon(durationMinutes)) {
            val remainingMinutes = credit.minutes - durationMinutes
            Log.d(TAG, "Time expiring soon - $remainingMinutes minutes remaining")
            NotificationHelper.showExpirationWarning(context, credit, durationMinutes)
            if (remainingMinutes <= 1) startFrequentChecks(context)
        }

        syncIfNeeded(context, app, wasBlocked != shouldBlock)
        return wasBlocked != app.isBlocked()
    }

    /** Adds a reviewed task reward once, preserving the rest of the child's daily allowance. */
    fun grantApprovedMinutes(context: Context, extendMinutes: Int, submissionId: String): Boolean {
        if (extendMinutes <= 0 || submissionId.isBlank()) return false
        return grantApprovedMinutes(context, mapOf(submissionId to extendMinutes))
    }

    /** Adds a set of approved rewards in one update, while tracking every submission idempotently. */
    fun grantApprovedMinutes(context: Context, rewards: Map<String, Int>): Boolean {
        if (rewards.isEmpty() || rewards.any { (id, minutes) -> id.isBlank() || minutes <= 0 }) return false
        val app = ScreenTimeApplication.getFromContext(context)
        val creditPreferences = app.getTodayCreditPreferences()

        return try {
            val credit = app.getTodayCredit() ?: return false
            val durationMinutes = Utils.millisToMinutes(updateInteractiveEventTracker(context))
            app.setDuration(durationMinutes)
            if (!creditPreferences.saveTaskGrantsOnce(credit, rewards)) return false

            NotificationHelper.resetWarningTracking()
            updateBlockedState(context)
            notifyScreenLockService(context)
            MainActivity.finishBlockingInstance()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not apply approved task reward", e)
            false
        }
    }

    private fun updateInteractiveEventTracker(context: Context): Long {
        val app = ScreenTimeApplication.getFromContext(context)
        val beginTime = Utils.getTodayAsMillis()
        val currentMillis = Calendar.getInstance().timeInMillis
        var tracker = app.getInteractiveEventTracker()
        if (tracker == null || beginTime > tracker.endStepTimeStamp) {
            tracker = Utils.EventTracker().also {
                it.endStepTimeStamp = beginTime
                app.setInteractiveEventTracker(it)
            }
            Log.d(TAG, "Initialized new EventTracker for today")
        }

        try {
            Utils.updateInteractiveEventTracker(tracker, context, tracker.endStepTimeStamp, currentMillis)
            Utils.ensureCurrentScreenStateTracked(tracker, context, currentMillis)
        } catch (e: Exception) {
            Log.e(TAG, "Error updating interactive event tracker", e)
            return 0
        }

        val totalDuration = if (tracker.curStartTime != 0L) {
            tracker.duration + currentMillis - tracker.curStartTime
        } else {
            tracker.duration
        }
        tracker.endStepTimeStamp = currentMillis
        val durationMinutes = Utils.millisToMinutes(totalDuration)
        Log.d(TAG, "Usage tracking update: duration=${durationMinutes}min (${totalDuration}ms), curStartTime=${tracker.curStartTime}, storedDuration=${tracker.duration}ms")
        return totalDuration
    }

    private fun notifyScreenLockService(context: Context) {
        try {
            ScreenLockService.updateOverlayState(context)
            Log.d(TAG, "Notified ScreenLockService of blocking state change")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to notify ScreenLockService", e)
        }
    }

    private fun startFrequentChecks(context: Context) {
        Log.d(TAG, "Starting frequent checks - close to time limit")
    }

    private fun syncIfNeeded(context: Context, app: ScreenTimeApplication, stateChanged: Boolean) {
        val currentTime = Calendar.getInstance().timeInMillis
        val lastSync = app.getLastSync()
        val shouldSync = lastSync == 0L ||
            Utils.millisToMinutes(currentTime - lastSync) >= SYNC_INTERVAL_MINUTES || stateChanged
        if (shouldSync) {
            app.setLastSync(currentTime)
            checkAndRestartParentDiscoveryService(context)
            Log.d(TAG, "Should sync to server")
        }
    }

    private fun checkAndRestartParentDiscoveryService(context: Context) {
        try {
            if (ParentDiscoveryService.isDiscoveryEnabled(context)) {
                val isRunning = ParentDiscoveryService.isServiceActuallyRunning()
                Log.d(TAG, "ParentDiscoveryService status check - enabled: true, running: $isRunning")
                if (!isRunning) {
                    Log.w(TAG, "ParentDiscoveryService should be running but isn't - forcing restart")
                    ParentDiscoveryService.ensureServiceRunning(context)
                    try {
                        Thread.sleep(1000)
                        val restarted = ParentDiscoveryService.isServiceActuallyRunning()
                        Log.i(TAG, "Service restart attempt - now running: $restarted")
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                } else {
                    Log.d(TAG, "ParentDiscoveryService running correctly")
                }
            } else {
                Log.d(TAG, "ParentDiscoveryService disabled - no action needed")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in enhanced ParentDiscoveryService check/restart", e)
        }
    }
}
