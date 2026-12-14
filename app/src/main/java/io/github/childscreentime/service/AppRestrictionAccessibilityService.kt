package io.github.childscreentime.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.model.FamilyTaskStore
import io.github.childscreentime.ui.activities.ParentUnlockActivity
import io.github.childscreentime.utils.Utils

/** Responds to app switches immediately; UsageStats polling remains as a fallback. */
class AppRestrictionAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pinActivityVisible = false
    private var pendingPromptPackage: String? = null
    private var pendingPromptStartedAt = 0L
    private var pinActivityLaunchStarted = false
    private var pendingPinLaunch: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        val foregroundPackage = runCatching {
            Utils.getForegroundPackage(this)
        }.getOrNull()
        if (!foregroundPackage.isNullOrBlank()) handleForegroundPackage(foregroundPackage)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val foregroundPackage = event.packageName?.toString()?.takeIf(String::isNotBlank) ?: return
        handleForegroundPackage(foregroundPackage)
    }

    private fun handleForegroundPackage(foregroundPackage: String) {
        val application = ScreenTimeApplication.getFromContext(this)

        if (foregroundPackage == packageName) {
            return
        }

        pendingPromptPackage?.takeIf {
            !pinActivityVisible && isHomePackage(foregroundPackage)
        }?.let { restrictedPackage ->
            launchPinForRestrictedApp(restrictedPackage)
            return
        }

        if (pinActivityVisible && foregroundPackage == pendingPromptPackage &&
            !application.isRestrictedAppAllowed(foregroundPackage)
        ) {
            return
        } else if (pendingPromptStartedAt != 0L &&
            System.currentTimeMillis() - pendingPromptStartedAt >= PROMPT_TRANSITION_GRACE_MS
        ) {
            pendingPromptPackage = null
            pendingPromptStartedAt = 0L
        }

        application.clearRestrictedAppAccessAfterLeaving(foregroundPackage, managerVisible = pinActivityVisible)
        if (isAuthorizedAppOrUnrestricted(foregroundPackage, application)) return

        val now = System.currentTimeMillis()
        if (pendingPromptPackage == foregroundPackage && pendingPromptStartedAt != 0L) {
            if (!pinActivityLaunchStarted) returnHomeAndSchedulePin(foregroundPackage)
            return
        }
        pendingPromptPackage = foregroundPackage
        pendingPromptStartedAt = now
        pinActivityLaunchStarted = false
        returnHomeAndSchedulePin(foregroundPackage)
    }

    private fun returnHomeAndSchedulePin(restrictedPackage: String) {
        performGlobalAction(GLOBAL_ACTION_HOME)
        if (pinActivityLaunchStarted || pinActivityVisible) return
        pendingPinLaunch?.let(mainHandler::removeCallbacks)
        pendingPinLaunch = Runnable {
            launchPinForRestrictedApp(restrictedPackage)
        }.also { launch -> mainHandler.postDelayed(launch, PIN_HOME_FALLBACK_DELAY_MS) }
    }

    private fun isHomePackage(candidatePackage: String): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homePackage = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        return candidatePackage == homePackage
    }

    private fun launchPinForRestrictedApp(restrictedPackage: String) {
        if (pendingPromptPackage != restrictedPackage || pinActivityVisible || pinActivityLaunchStarted) return
        pinActivityLaunchStarted = true
        pendingPinLaunch?.let(mainHandler::removeCallbacks)
        pendingPinLaunch = null
        runCatching {
            startActivity(Intent(this, ParentUnlockActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(ParentUnlockActivity.EXTRA_RESTRICTED_PACKAGE, restrictedPackage)
            })
            Log.i(TAG, "Opened admin PIN screen for restricted app $restrictedPackage")
        }.onFailure { error ->
            pinActivityLaunchStarted = false
            Log.e(TAG, "Could not open admin PIN screen for restricted app $restrictedPackage", error)
        }
    }

    private fun isAuthorizedAppOrUnrestricted(packageName: String, application: ScreenTimeApplication): Boolean {
        if (application.isRestrictedAppAllowed(packageName)) return true
        val store = FamilyTaskStore(this)
        val blocked = store.isAppBlocked(packageName)
        val limit = store.appDailyLimitMinutes(packageName)
        val overLimit = limit != null && Utils.getAppUsageMinutesToday(this, packageName) >= limit
        return !blocked && !overLimit
    }

    override fun onDestroy() {
        pendingPinLaunch?.let(mainHandler::removeCallbacks)
        pendingPinLaunch = null
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val TAG = "AppRestrictionAccessibility"
        private const val PROMPT_TRANSITION_GRACE_MS = 2_000L
        private const val PIN_HOME_FALLBACK_DELAY_MS = 120L
        @Volatile private var activeInstance: AppRestrictionAccessibilityService? = null

        fun onPinActivityVisible() {
            activeInstance?.pinActivityVisible = true
        }

        fun onPinActivityHidden() {
            activeInstance?.apply {
                pinActivityVisible = false
                pendingPromptPackage = null
                pendingPromptStartedAt = 0L
                pinActivityLaunchStarted = false
                pendingPinLaunch?.let(mainHandler::removeCallbacks)
                pendingPinLaunch = null
            }
        }

        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
                info.resolveInfo?.serviceInfo?.let { serviceInfo ->
                    serviceInfo.packageName == context.packageName &&
                        serviceInfo.name == AppRestrictionAccessibilityService::class.java.name
                } == true
            }
        }
    }
}
