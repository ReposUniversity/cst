package io.github.childscreentime.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.childscreentime.model.Credit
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

        val shouldBlock = durationMinutes >= credit.minutes
        app.setBlocked(shouldBlock)
        Log.d(TAG, "Should block: $shouldBlock (was: $wasBlocked)")
        if (wasBlocked != shouldBlock) {
            Log.d(TAG, "Blocking state changed - notifying ScreenLockService")
            notifyScreenLockService(context)
        } else {
            Log.d(TAG, "Blocking state unchanged - no notification needed")
        }

        if (!shouldBlock && credit.expiresSoon(durationMinutes)) {
            val remainingMinutes = credit.minutes - durationMinutes
            Log.d(TAG, "Time expiring soon - $remainingMinutes minutes remaining")
            NotificationHelper.showExpirationWarning(context, credit, durationMinutes)
            if (remainingMinutes <= 1) startFrequentChecks(context)
        }

        syncIfNeeded(context, app, wasBlocked != shouldBlock)
        return wasBlocked != app.isBlocked()
    }

    fun directTimeExtension(context: Context, extendMinutes: Int) {
        Log.d(TAG, "=== DIRECT TIME EXTENSION START ===")
        Log.d(TAG, "Direct time extension requested: $extendMinutes minutes")
        if (extensionInProgress) {
            Log.w(TAG, "Extension already in progress, skipping request")
            return
        }
        extensionInProgress = true

        try {
            val app = ScreenTimeApplication.getFromContext(context)
            val credit = app.getTodayCredit()
            if (credit == null) {
                Log.e(TAG, "Cannot extend - credit is null")
                return
            }
            Log.d(TAG, "Before extension - Credit: ${credit.minutes} minutes, Blocked: ${app.isBlocked()}")
            val durationMinutes = Utils.millisToMinutes(updateInteractiveEventTracker(context))
            app.setDuration(durationMinutes)
            Log.d(TAG, "Current usage: $durationMinutes minutes")

            val newCreditMinutes = durationMinutes + extendMinutes
            credit.minutes = newCreditMinutes
            app.getTodayCreditPreferences().save(credit)
            Log.d(TAG, "Direct extension applied. Credit: $newCreditMinutes minutes (usage $durationMinutes + extension $extendMinutes)")
            app.setBlocked(false)
            NotificationHelper.resetWarningTracking()
            notifyScreenLockService(context)
            MainActivity.finishBlockingInstance()

            Handler(Looper.getMainLooper()).postDelayed({
                Log.d(TAG, "Post-extension delayed state check starting")
                updateBlockedState(context)
                notifyScreenLockService(context)
                Log.d(TAG, "Post-extension state check completed")
                extensionInProgress = false
            }, 500)
            Log.d(TAG, "After extension - Blocked: ${app.isBlocked()}, Duration: ${app.getDuration()}, Credit: ${credit.minutes}")
            Log.d(TAG, "=== DIRECT TIME EXTENSION END ===")
        } catch (e: Exception) {
            Log.e(TAG, "Error during direct time extension", e)
            extensionInProgress = false
        }
    }

    fun extendTimeWithCredits(context: Context, requestedMinutes: Int): Boolean {
        if (extensionInProgress) {
            Log.w(TAG, "Extension already in progress, skipping credit request")
            return false
        }
        extensionInProgress = true

        try {
            val app = ScreenTimeApplication.getFromContext(context)
            val credit = app.getTodayCredit()
            if (credit == null) {
                Log.e(TAG, "Cannot extend - credit is null")
                return false
            }

            val grantedMinutes = when {
                requestedMinutes <= 5 && credit.fiveExtends > 0 -> {
                    credit.fiveExtends--
                    Log.d(TAG, "Granted 5-minute extension. Remaining: ${credit.fiveExtends}")
                    5
                }
                credit.tenExtends > 0 -> {
                    credit.tenExtends--
                    Log.d(TAG, "Granted 10-minute extension. Remaining: ${credit.fiveExtends}")
                    10
                }
                else -> {
                    Log.d(TAG, "No extensions available")
                    return false
                }
            }

            val durationMinutes = Utils.millisToMinutes(updateInteractiveEventTracker(context))
            val newCreditMinutes = durationMinutes + grantedMinutes
            credit.minutes = newCreditMinutes
            app.getTodayCreditPreferences().save(credit)
            app.setBlocked(false)
            notifyScreenLockService(context)
            NotificationHelper.resetWarningTracking()

            Handler(Looper.getMainLooper()).postDelayed({
                Log.d(TAG, "Post-credit-extension delayed state check starting")
                updateBlockedState(context)
                Log.d(TAG, "Post-credit-extension state check completed")
                extensionInProgress = false
            }, 500)
            Log.d(TAG, "Extension applied. New credit: $newCreditMinutes minutes")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Error during credit extension", e)
            extensionInProgress = false
            return false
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
