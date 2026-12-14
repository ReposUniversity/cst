package io.github.childscreentime.utils

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.icu.util.Calendar
import android.os.PowerManager
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Locale

object Utils {
    data class ForegroundUsageEvent(val packageName: String, val timestamp: Long)

    var DAY_IN_MILLIS: Long = 86_400_000
    private val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.ROOT)

    fun processTime(hour: Int, minute: Int, second: Int): Int = hour * 3600 + minute * 60 + second

    fun millisToMinutes(millis: Long): Long = millis / 1000 / 60

    fun reverseProcessTime(time: Int): IntArray {
        val remainder = time % 3600
        return intArrayOf(time / 3600, remainder / 60, remainder % 60)
    }

    fun updateInteractiveEventTracker(
        tracker: EventTracker,
        context: Context,
        beginTime: Long,
        endTime: Long,
    ) {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = manager.queryEvents(beginTime, endTime)
        while (events.hasNextEvent()) {
            val event = UsageEvents.Event()
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> tracker.update(event.timeStamp)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> tracker.commitTime(event.timeStamp)
            }
        }
    }

    fun getForegroundPackage(context: Context, beginTime: Long = getTodayAsMillis()): String? {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = manager.queryEvents(beginTime, System.currentTimeMillis())
        var foregroundPackage: String? = null
        while (events.hasNextEvent()) {
            val event = UsageEvents.Event()
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND || event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                foregroundPackage = event.packageName
            }
        }
        return foregroundPackage
    }

    fun getForegroundEvents(context: Context, beginTime: Long = getTodayAsMillis()): List<ForegroundUsageEvent> {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = manager.queryEvents(beginTime, System.currentTimeMillis())
        val foregroundEvents = mutableListOf<ForegroundUsageEvent>()
        while (events.hasNextEvent()) {
            val event = UsageEvents.Event()
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND || event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                foregroundEvents += ForegroundUsageEvent(event.packageName, event.timeStamp)
            }
        }
        return foregroundEvents
    }

    fun getAppUsageMinutesToday(context: Context, packageName: String): Long {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val usage = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, getTodayAsMillis(), System.currentTimeMillis())
            .filter { it.packageName == packageName }
            .maxOfOrNull { it.totalTimeInForeground }
            ?: return 0L
        return millisToMinutes(usage)
    }

    fun ensureCurrentScreenStateTracked(tracker: EventTracker, context: Context, currentTime: Long) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val isScreenOn = powerManager.isInteractive

        if (isScreenOn && tracker.curStartTime == 0L) {
            tracker.update(currentTime)
            Log.d("Utils", "Fixed tracking: Screen is on but curStartTime was 0, started tracking from $currentTime")
        } else if (!isScreenOn && tracker.curStartTime != 0L) {
            tracker.commitTime(currentTime)
            Log.d("Utils", "Fixed tracking: Screen is off but was still tracking, committed time at $currentTime")
        }

        Log.d("Utils", "Screen state check: isScreenOn=$isScreenOn, curStartTime=${tracker.curStartTime}, duration=${tracker.duration}")
    }

    fun isUsageAccessAllowed(context: Context): Boolean = try {
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        appOps?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, appInfo.uid, appInfo.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun getTodayAsString(): String = sdf.format(getTodayAsMillis())

    fun getTodayAsMillis(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun getEndOfTodayAsMillis(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 20)
        set(Calendar.MINUTE, 30)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    class EventTracker {
        var count = 0
        var curStartTime = 0L
        var duration = 0L
        var endStepTimeStamp = 0L
        var lastEventTime = 0L

        fun commitTime(timeStamp: Long) {
            if (curStartTime != 0L) {
                duration += timeStamp - curStartTime
                curStartTime = 0
            }
        }

        fun endStep(timeStamp: Long) {
            if (curStartTime != 0L) {
                duration += timeStamp - curStartTime
                curStartTime = timeStamp
            }
            endStepTimeStamp = timeStamp
        }

        fun update(timeStamp: Long) {
            if (curStartTime == 0L) count++
            commitTime(timeStamp)
            curStartTime = timeStamp
            lastEventTime = timeStamp
        }
    }
}
