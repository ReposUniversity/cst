package io.github.childscreentime.core

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import io.github.childscreentime.R
import io.github.childscreentime.model.Credit
import io.github.childscreentime.model.CreditPreferences
import io.github.childscreentime.model.FamilyTaskStore
import io.github.childscreentime.service.ScreenLockService
import io.github.childscreentime.service.ScreenTimeWorker
import io.github.childscreentime.utils.Utils
import java.util.concurrent.TimeUnit

/** Application state and initialization for the screen-time app. */
class ScreenTimeApplication : Application(), SharedPreferences.OnSharedPreferenceChangeListener {
    private var blocked = false
    private var running = false
    private var duration = 0L
    private lateinit var sharedPreferences: SharedPreferences
    private var workManager: WorkManager? = null
    private var credit: Credit? = null
    private var lastCreditSync = 0L
    private var proofCameraPackages: Set<String> = emptySet()
    private var proofCameraAccessExpiresAt = 0L
    private var adminAuthorizedAppPackage: String? = null
    private var adminAppReturnDeadline = 0L
    private var adminAppGrantStartedAt = 0L
    private var adminAuthorizedAppEntered = false
    private var adminAuthorizedAppLeftBeforeEntry = false
    var creditCallback: ((Credit) -> Unit)? = null
    var msg: String? = null
    var msgMillis = 0L
    private var interactiveEventTracker: Utils.EventTracker? = null
    private var lastSync = 0L

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Application starting")
        initializeServices()
        initializePreferences()
        NotificationHelper.initializeNotificationChannels(this)
        checkOverlayPermission()
        if (isMainProcess()) {
            startBackgroundMonitoring()
        } else {
            Log.d(TAG, "Not main process - skipping background monitoring setup")
        }
    }

    private fun isMainProcess(): Boolean = packageName == getCurrentProcessName()

    private fun getCurrentProcessName(): String {
        return try {
            val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            activityManager?.runningAppProcesses
                ?.firstOrNull { it.pid == Process.myPid() }
                ?.processName ?: packageName
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get current process name", e)
            packageName
        }
    }

    private fun initializeServices() {
        try {
            if (isMainProcess()) {
                workManager = WorkManager.getInstance(this)
                Log.d(TAG, "WorkManager initialized in main process")
            } else {
                Log.d(TAG, "Skipping WorkManager initialization in separate process")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize WorkManager", e)
        }
    }

    private fun initializePreferences() {
        sharedPreferences = getSharedPreferences(getString(R.string.credit_preferences_file_name), Context.MODE_PRIVATE)
        sharedPreferences.registerOnSharedPreferenceChangeListener(this)
    }

    private fun checkOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (Settings.canDrawOverlays(this)) Log.d(TAG, "Overlay permission granted")
            else Log.w(TAG, "Overlay permission not granted - app may not block properly")
        }
    }

    fun startBackgroundMonitoring() {
        Log.d(TAG, "Starting background monitoring")
        ScreenLockService.startService(this)
        val manager = workManager
        if (manager == null) {
            Log.w(TAG, "WorkManager not initialized - service is running without periodic fallback")
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .setRequiresBatteryNotLow(false)
            .setRequiresCharging(false)
            .setRequiresDeviceIdle(false)
            .build()
        val request = PeriodicWorkRequest.Builder(ScreenTimeWorker::class.java, 15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .addTag(WORK_TAG)
            .build()
        manager.enqueueUniquePeriodicWork(WORK_TAG, ExistingPeriodicWorkPolicy.KEEP, request)
        Log.d(TAG, "Background monitoring started - WorkManager enqueued with 15-minute intervals")
        Log.w(TAG, "Note: Android may enforce minimum 15-minute intervals for PeriodicWorkRequest")
        Log.i(TAG, "Primary monitoring now handled by ScreenLockService with adaptive intervals")
    }

    fun stopBackgroundMonitoring() {
        workManager?.cancelUniqueWork(WORK_TAG)
        Log.d(TAG, "Stopped background monitoring")
        ScreenLockService.stopService(this)
    }

    fun getTodayCredit(): Credit? {
        if (credit == null || isNewCreditDay()) {
            Log.d(TAG, "Credit needs refresh - forcing sync")
            forceSyncCredit()
        }
        return credit
    }

    private fun forceSyncCredit() {
        try {
            credit = getTodayCreditPreferences().get()
            lastCreditSync = Utils.getTodayAsMillis()
            Log.d(TAG, "Credit synced: ${credit?.asString() ?: "null"}")
            credit?.let { currentCredit ->
                try {
                    creditCallback?.invoke(currentCredit)
                } catch (e: Exception) {
                    Log.e(TAG, "Error in credit callback", e)
                    creditCallback = null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync credit", e)
        }
    }

    private fun isNewCreditDay(): Boolean = lastCreditSync != Utils.getTodayAsMillis()

    fun getTodayCreditPreferences(): CreditPreferences =
        CreditPreferences.getTodayCreditPreferences(
            sharedPreferences,
            this,
            FamilyTaskStore(this).dailyLimitMinutes.toLong(),
        )

    fun registerCreditCallback(callback: ((Credit) -> Unit)?) {
        creditCallback = callback
        Log.d(TAG, if (callback != null) "Credit callback registered" else "Credit callback cleared")
    }

    @Synchronized fun isBlocked(): Boolean = blocked
    @Synchronized fun setBlocked(blocked: Boolean) { this.blocked = blocked }
    @Synchronized fun isRunning(): Boolean = running
    @Synchronized fun setRunning(running: Boolean) { this.running = running }
    @Synchronized fun getDuration(): Long = duration
    @Synchronized fun setDuration(duration: Long) { this.duration = duration }
    @Synchronized fun getInteractiveEventTracker(): Utils.EventTracker? = interactiveEventTracker
    @Synchronized fun setInteractiveEventTracker(tracker: Utils.EventTracker?) { interactiveEventTracker = tracker }
    @Synchronized fun getLastSync(): Long = lastSync
    @Synchronized fun setLastSync(lastSync: Long) { this.lastSync = lastSync }

    @Synchronized
    fun allowProofCameraPackages(packages: Set<String>): Boolean {
        val validPackages = packages.filter(String::isNotBlank).toSet()
        if (validPackages.isEmpty()) return false
        proofCameraPackages = validPackages
        proofCameraAccessExpiresAt = System.currentTimeMillis() + PROOF_CAMERA_ACCESS_TIMEOUT_MS
        return true
    }

    @Synchronized
    fun isProofCameraAllowed(packageName: String?): Boolean {
        if (System.currentTimeMillis() >= proofCameraAccessExpiresAt) {
            proofCameraPackages = emptySet()
            proofCameraAccessExpiresAt = 0L
            return false
        }
        return !packageName.isNullOrBlank() && packageName in proofCameraPackages
    }

    @Synchronized
    fun clearProofCameraAccess() {
        proofCameraPackages = emptySet()
        proofCameraAccessExpiresAt = 0L
    }

    @Synchronized
    fun allowRestrictedAppForSession(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        val grantStartedAt = System.currentTimeMillis()
        adminAuthorizedAppPackage = packageName
        adminAppGrantStartedAt = grantStartedAt
        adminAppReturnDeadline = grantStartedAt + ADMIN_APP_RETURN_TIMEOUT_MS
        adminAuthorizedAppEntered = false
        adminAuthorizedAppLeftBeforeEntry = false
        return true
    }

    @Synchronized
    fun isRestrictedAppAllowed(packageName: String?): Boolean =
        !packageName.isNullOrBlank() &&
            packageName == adminAuthorizedAppPackage &&
            !adminAuthorizedAppLeftBeforeEntry &&
            (adminAuthorizedAppEntered || System.currentTimeMillis() < adminAppReturnDeadline)

    @Synchronized
    fun clearRestrictedAppAccessAfterLeaving(
        packageName: String?,
        managerVisible: Boolean,
        eventTimestampMs: Long = System.currentTimeMillis(),
    ) {
        val authorizedPackage = adminAuthorizedAppPackage ?: return
        if (eventTimestampMs < adminAppGrantStartedAt) return
        if (packageName == authorizedPackage) {
            if (adminAuthorizedAppEntered) return
            if (adminAuthorizedAppLeftBeforeEntry || System.currentTimeMillis() >= adminAppReturnDeadline) {
                adminAuthorizedAppPackage = null
                adminAppReturnDeadline = 0L
                adminAppGrantStartedAt = 0L
                adminAuthorizedAppEntered = false
                adminAuthorizedAppLeftBeforeEntry = false
                return
            }
            adminAuthorizedAppEntered = true
            adminAppReturnDeadline = 0L
            return
        }
        if (managerVisible && !adminAuthorizedAppEntered) return
        if (adminAuthorizedAppEntered || adminAppReturnDeadline == 0L || System.currentTimeMillis() >= adminAppReturnDeadline) {
            adminAuthorizedAppPackage = null
            adminAppReturnDeadline = 0L
            adminAppGrantStartedAt = 0L
            adminAuthorizedAppEntered = false
            adminAuthorizedAppLeftBeforeEntry = false
        } else {
            // A departure before the app was observed in the foreground means the
            // launch handoff did not complete; never let a quick re-entry reuse it.
            adminAuthorizedAppLeftBeforeEntry = true
        }
    }

    @Synchronized
    fun lockDevice(): Boolean = try {
        TimeManager.updateBlockedState(this)
        if (isBlocked()) {
            Log.d(TAG, "Device is already blocked")
            true
        } else {
            val currentCredit = getTodayCredit()
            if (currentCredit == null) {
                Log.w(TAG, "Cannot lock device - no credit data available")
                false
            } else {
                currentCredit.minutes = (getDuration() - 1).coerceAtLeast(0)
                getTodayCreditPreferences().save(currentCredit)
                TimeManager.updateBlockedState(this)
                val lockSuccessful = isBlocked()
                Log.d(TAG, if (lockSuccessful) "Device successfully locked" else "Device lock failed")
                lockSuccessful
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Error locking device", e)
        false
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        Log.d(TAG, "SharedPreferences changed for key: $key")
        forceSyncCredit()
    }

    override fun onTerminate() {
        super.onTerminate()
        if (::sharedPreferences.isInitialized) {
            sharedPreferences.unregisterOnSharedPreferenceChangeListener(this)
        }
        stopBackgroundMonitoring()
        Log.d(TAG, "Application terminated")
    }

    companion object {
        private const val TAG = "ScreenTimeApplication"
        private const val WORK_TAG = "screen_time_monitoring"
        private const val PROOF_CAMERA_ACCESS_TIMEOUT_MS = 2 * 60 * 1000L
        private const val ADMIN_APP_RETURN_TIMEOUT_MS = 5 * 1000L

        @JvmStatic
        fun getFromContext(context: Context): ScreenTimeApplication {
            val applicationContext = context.applicationContext
            return when {
                context is ScreenTimeApplication -> context
                applicationContext is ScreenTimeApplication -> applicationContext
                else -> throw IllegalArgumentException("Context is not from ScreenTimeApplication")
            }
        }
    }
}
