package io.github.childscreentime.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import io.github.childscreentime.R
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.model.Credit
import io.github.childscreentime.ui.activities.MainActivity
import io.github.childscreentime.ui.activities.StatusActivity

/** Foreground service that monitors screen time and displays the blocking overlay. */
class ScreenLockService : Service() {
    private var windowManager: WindowManager? = null
    private var blockingView: View? = null
    private lateinit var app: ScreenTimeApplication
    private var isShowingBlockingView = false
    private var periodicHandler: Handler? = null
    private var periodicCheck: Runnable? = null
    private var powerManager: PowerManager? = null
    private var isScreenOn = true
    private var screenReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "ScreenLockService created")
        app = ScreenTimeApplication.getFromContext(this)
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        setupScreenStateMonitoring()
        setupPeriodicChecks()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "ScreenLockService started")
        if (intent?.action == UPDATE_OVERLAY_ONLY) {
            Log.d(TAG, "Received blocking state update request")
            updateBlockingOverlay()
        } else {
            TimeManager.updateBlockedState(this)
            updateBlockingOverlay()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "ScreenLockService destroyed")
        stopPeriodicChecks()
        stopScreenStateMonitoring()
        hideBlockingOverlay()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    fun updateBlockingOverlay() {
        val shouldBlock = ScreenTimeApplication.getFromContext(this).isBlocked()
        Log.d(TAG, "updateBlockingOverlay - shouldBlock: $shouldBlock, isShowingBlockingView: $isShowingBlockingView")
        when {
            shouldBlock && !isShowingBlockingView -> {
                Log.d(TAG, "Showing blocking overlay")
                showBlockingOverlay()
            }
            !shouldBlock && isShowingBlockingView -> {
                Log.d(TAG, "Hiding blocking overlay")
                hideBlockingOverlay()
            }
            else -> Log.d(TAG, "Overlay state unchanged - no action needed")
        }
        updateNotification()
        periodicHandler?.postDelayed({ reschedulePeriodicCheckAfterUpdate() }, 100)
    }

    private fun reschedulePeriodicCheckAfterUpdate() {
        val handler = periodicHandler ?: return
        val check = periodicCheck ?: return
        if (!isScreenOn) {
            Log.d(TAG, "Screen is OFF - not rescheduling periodic check")
            return
        }
        handler.removeCallbacks(check)
        val nextInterval = getNextCheckInterval()
        if (nextInterval == -1L) {
            Log.d(TAG, "Plenty of time remaining - no periodic check rescheduled, WorkManager will handle monitoring")
        } else {
            handler.postDelayed(check, nextInterval)
            Log.d(TAG, "Periodic check rescheduled after overlay update (screen is ON)")
        }
    }

    private fun showBlockingOverlay() {
        if (isShowingBlockingView || !hasOverlayPermission()) return
        try {
            val view = LayoutInflater.from(this).inflate(R.layout.service_blocking_layout, null)
            blockingView = view
            setupBlockingContent(view)
            setupBlockingView(view)
            windowManager?.addView(view, createOverlayParams())
            isShowingBlockingView = true
            Thread { bringAppToForeground() }.start()
            Log.d(TAG, "Blocking overlay shown and app bring-to-foreground queued")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show blocking overlay", e)
        }
    }

    private fun hideBlockingOverlay() {
        val view = blockingView
        if (!isShowingBlockingView || view == null) return
        try {
            windowManager?.removeView(view)
            blockingView = null
            isShowingBlockingView = false
            Log.d(TAG, "Blocking overlay hidden")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to hide blocking overlay", e)
            blockingView = null
            isShowingBlockingView = false
        }
    }

    private fun bringAppToForeground() {
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT)
                putExtra(FOR_BLOCKING, true)
            }
            startActivity(intent)
            Log.d(TAG, "Started MainActivity for blocking with NEW_TASK | CLEAR_TASK | BROUGHT_TO_FRONT")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to bring app to foreground", e)
        }
    }

    private fun setupBlockingContent(target: View) {
        val contentArea = target.findViewById<FrameLayout>(R.id.content_area)
        if (contentArea == null) {
            Log.e(TAG, "Content area not found in service_blocking_layout")
            return
        }
        val firstFragmentView = LayoutInflater.from(this).inflate(R.layout.fragment_first, null)
        contentArea.addView(firstFragmentView)
        target.tag = firstFragmentView
        setupFirstFragmentButtons(firstFragmentView)
    }

    private fun setupFirstFragmentButtons(firstFragmentView: View?) {
        if (firstFragmentView == null) return
        val extend10Button = firstFragmentView.findViewById<Button>(R.id.button_first)
        val extend5Button = firstFragmentView.findViewById<Button>(R.id.button_extfive)
        val credit = app.getTodayCredit()
        extend10Button?.apply {
            isEnabled = credit?.tenExtends?.let { it > 0 } == true
            setOnClickListener {
                Log.d(TAG, "10-minute extension requested from overlay")
                if (TimeManager.extendTimeWithCredits(this@ScreenLockService, 10)) {
                    updateBlockingOverlay()
                    MainActivity.finishBlockingInstance()
                }
            }
        }
        extend5Button?.apply {
            isEnabled = credit?.fiveExtends?.let { it > 0 } == true
            setOnClickListener {
                Log.d(TAG, "5-minute extension requested from overlay")
                if (TimeManager.extendTimeWithCredits(this@ScreenLockService, 5)) {
                    updateBlockingOverlay()
                    MainActivity.finishBlockingInstance()
                }
            }
        }
    }

    private fun setupBlockingView(target: View?) {
        target ?: return
        target.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        target.isFocusable = true
        target.isFocusableInTouchMode = true
        target.requestFocus()
        target.setOnKeyListener { _, keyCode, _ ->
            val blockedKey = keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_HOME ||
                keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SEARCH ||
                keyCode == KeyEvent.KEYCODE_APP_SWITCH
            if (blockedKey) Log.d(TAG, "Blocked hardware key: $keyCode")
            blockedKey
        }
        target.findViewById<View>(R.id.fab)?.setOnClickListener {
            Log.d(TAG, "Settings FAB clicked from overlay - requesting password")
            showPasswordDialog()
        }
        updateTimeDisplay(target)
    }

    private fun updateTimeDisplay(target: View?) {
        val firstFragmentView = target?.tag as? View ?: return
        firstFragmentView.findViewById<TextView>(R.id.duration)?.text = "RESTRICTED"
    }

    private fun updateTimeDisplay() = updateTimeDisplay(blockingView)

    private fun showPasswordDialog() {
        try {
            val passwordLayout = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(50, 50, 50, 50)
                setBackgroundColor(0xFF2C2C2C.toInt())
            }
            val title = TextView(this).apply {
                text = "Admin Password Required"
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 18f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 30)
            }
            passwordLayout.addView(title)
            val passwordInput = android.widget.EditText(this).apply {
                hint = "Enter password"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
                setTextColor(0xFFFFFFFF.toInt())
                setHintTextColor(0xFFAAAAAA.toInt())
                setBackgroundColor(0xFF444444.toInt())
                setPadding(20, 20, 20, 20)
            }
            passwordLayout.addView(passwordInput)
            val buttonsLayout = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                setPadding(0, 30, 0, 0)
            }
            buttonsLayout.addView(android.widget.Button(this).apply {
                text = "Cancel"
                setBackgroundColor(0xFF666666.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                setOnClickListener {
                    Log.d(TAG, "Password dialog cancelled")
                    showMainBlockingContent()
                }
            })
            buttonsLayout.addView(android.widget.Button(this).apply {
                text = "OK"
                setBackgroundColor(0xFF4CAF50.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                setOnClickListener {
                    if (passwordInput.text.toString() == ADMIN_PASSWORD) {
                        Log.d(TAG, "Correct password entered - extending time and showing status activity")
                        TimeManager.directTimeExtension(this@ScreenLockService, 5)
                        updateBlockingOverlay()
                        MainActivity.finishBlockingInstance()
                        val statusIntent = Intent(this@ScreenLockService, StatusActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        startActivity(statusIntent)
                    } else {
                        Log.d(TAG, "Incorrect password entered")
                        showPasswordError()
                    }
                }
            })
            passwordLayout.addView(buttonsLayout)
            val contentArea = blockingView?.findViewById<FrameLayout>(R.id.content_area)
            contentArea?.removeAllViews()
            contentArea?.addView(passwordLayout)
            Log.d(TAG, "Password dialog shown")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show password dialog", e)
        }
    }

    private fun showPasswordError() {
        try {
            val errorLayout = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(50, 50, 50, 50)
                setBackgroundColor(0xFF2C2C2C.toInt())
            }
            errorLayout.addView(TextView(this).apply {
                text = "Incorrect Password!\nAccess Denied"
                setTextColor(0xFFFF4444.toInt())
                textSize = 20f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 30)
            })
            errorLayout.addView(android.widget.Button(this).apply {
                text = "OK"
                setBackgroundColor(0xFF666666.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                setOnClickListener {
                    Log.d(TAG, "Password error acknowledged - returning to main screen")
                    showMainBlockingContent()
                }
            })
            blockingView?.findViewById<FrameLayout>(R.id.content_area)?.apply {
                removeAllViews()
                addView(errorLayout)
            }
            Log.d(TAG, "Password error dialog shown")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show password error", e)
            showMainBlockingContent()
        }
    }

    private fun showMainBlockingContent() {
        try {
            val view = blockingView ?: return
            val contentArea = view.findViewById<FrameLayout>(R.id.content_area) ?: return
            contentArea.removeAllViews()
            val firstFragmentView = LayoutInflater.from(this).inflate(R.layout.fragment_first, null)
            contentArea.addView(firstFragmentView)
            view.tag = firstFragmentView
            setupFirstFragmentButtons(firstFragmentView)
            view.findViewById<View>(R.id.fab)?.setOnClickListener {
                Log.d(TAG, "Settings FAB clicked from main screen - requesting password")
                showPasswordDialog()
            }
            updateTimeDisplay()
            Log.d(TAG, "Restored main blocking content")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show main blocking content", e)
        }
    }

    private fun createOverlayParams(): WindowManager.LayoutParams {
        val params = WindowManager.LayoutParams()
        params.type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        params.flags = WindowManager.LayoutParams.FLAG_FULLSCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_SECURE
        params.format = PixelFormat.TRANSLUCENT
        params.gravity = Gravity.TOP or Gravity.START
        params.width = WindowManager.LayoutParams.MATCH_PARENT
        params.height = WindowManager.LayoutParams.MATCH_PARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return params
    }

    private fun hasOverlayPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || android.provider.Settings.canDrawOverlays(this)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, "Screen Lock Service", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Monitoring screen time and blocking when limit exceeded"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0,
        )
        val contentText = if (app.isBlocked()) {
            "Screen is blocked - time limit exceeded"
        } else {
            String.format(java.util.Locale.ROOT, "Monitoring screen time - %d minutes used", app.getDuration())
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Kid Screen Lock")
            .setContentText(contentText)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun updateNotification() {
        (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.notify(NOTIFICATION_ID, createNotification())
    }

    private fun setupPeriodicChecks() {
        periodicHandler = Handler(Looper.getMainLooper())
        periodicCheck = Runnable {
            Thread {
                try {
                    if (!isScreenOn) {
                        Log.d(TAG, "Screen is OFF - skipping periodic check to save battery")
                        return@Thread
                    }
                    val credit: Credit? = app.getTodayCredit()
                    if (credit == null) {
                        Log.w(TAG, "Credit is null - skipping check")
                        return@Thread
                    }
                    val remainingMinutes = credit.minutes - app.getDuration()
                    Log.d(TAG, "=== Background Periodic Check === (Remaining: $remainingMinutes min, Screen: ON)")
                    val wasBlocked = app.isBlocked()
                    TimeManager.updateBlockedState(this@ScreenLockService)
                    val isNowBlocked = app.isBlocked()
                    if (wasBlocked != isNowBlocked) {
                        periodicHandler?.post {
                            Log.d(TAG, "State change detected: $wasBlocked -> $isNowBlocked")
                            updateBlockingOverlay()
                        }
                    }
                    val nextCheckInterval = getNextCheckInterval()
                    periodicHandler?.post { scheduleNextCheckIfNeeded(nextCheckInterval, remainingMinutes) }
                } catch (e: Exception) {
                    Log.e(TAG, "Error in background periodic check", e)
                }
            }.start()
        }
        startPeriodicChecksIfScreenOn()
    }

    private fun startPeriodicChecksIfScreenOn() {
        if (isScreenOn) {
            periodicHandler?.post(periodicCheck!!)
            Log.d(TAG, "Periodic state checking initialized (screen is ON)")
        } else {
            Log.d(TAG, "Periodic state checking deferred (screen is OFF - will start when screen turns on)")
        }
    }

    private fun scheduleNextCheckIfNeeded(nextCheckInterval: Long, remainingMinutes: Long) {
        if (nextCheckInterval == -1L) {
            Log.d(TAG, "Plenty of time remaining ($remainingMinutes min) - no more foreground service checks needed, WorkManager will handle monitoring")
            return
        }
        if (!isScreenOn) {
            Log.d(TAG, "Screen turned OFF during check - not scheduling next check")
            return
        }
        if (nextCheckInterval >= 300_000) {
            Log.d(TAG, "Blocked state - minimal monitoring, next check in ${nextCheckInterval / 60_000} minutes")
        } else {
            Log.d(TAG, "Close to limit - active monitoring, next check in ${nextCheckInterval / 1000} seconds")
        }
        periodicHandler?.postDelayed(periodicCheck!!, nextCheckInterval)
    }

    private fun getNextCheckInterval(): Long {
        return try {
            val credit = app.getTodayCredit() ?: return 30_000
            val remainingMinutes = credit.minutes - app.getDuration()
            when {
                app.isBlocked() -> 600_000
                remainingMinutes <= 1 -> 30_000
                remainingMinutes <= 5 -> 60_000
                remainingMinutes <= 15 -> 300_000
                else -> -1
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error calculating check interval", e)
            -1
        }
    }

    private fun stopPeriodicChecks() {
        val handler = periodicHandler
        val check = periodicCheck
        if (handler != null && check != null) {
            handler.removeCallbacks(check)
            Log.d(TAG, "Periodic state checking stopped")
        }
    }

    private fun setupScreenStateMonitoring() {
        powerManager?.let {
            isScreenOn = it.isInteractive
            Log.d(TAG, "Initial screen state: ${if (isScreenOn) "ON" else "OFF"}")
        }
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        isScreenOn = true
                        Log.d(TAG, "Screen turned ON - resuming periodic checks")
                        resumePeriodicChecks()
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        isScreenOn = false
                        Log.d(TAG, "Screen turned OFF - pausing periodic checks")
                        pausePeriodicChecks()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(screenReceiver, filter)
        Log.d(TAG, "Screen state monitoring initialized")
    }

    private fun stopScreenStateMonitoring() {
        screenReceiver?.let {
            try {
                unregisterReceiver(it)
                Log.d(TAG, "Screen state monitoring stopped")
            } catch (e: Exception) {
                Log.e(TAG, "Error stopping screen state monitoring", e)
            }
        }
    }

    private fun resumePeriodicChecks() {
        val handler = periodicHandler ?: return
        val check = periodicCheck ?: return
        handler.removeCallbacks(check)
        handler.post(check)
    }

    private fun pausePeriodicChecks() {
        val handler = periodicHandler ?: return
        periodicCheck?.let(handler::removeCallbacks)
    }

    companion object {
        private const val TAG = "ScreenLockService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "screen_lock_service"
        private const val UPDATE_OVERLAY_ONLY = "UPDATE_OVERLAY_ONLY"
        private const val FOR_BLOCKING = "FOR_BLOCKING"
        private const val ADMIN_PASSWORD = "3443"

        @JvmStatic
        fun startService(context: Context) {
            val intent = Intent(context, ScreenLockService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
            Log.d(TAG, "ScreenLockService start requested")
        }

        @JvmStatic
        fun stopService(context: Context) {
            context.stopService(Intent(context, ScreenLockService::class.java))
            Log.d(TAG, "ScreenLockService stop requested")
        }

        @JvmStatic
        fun updateOverlayState(context: Context) {
            val intent = Intent(context, ScreenLockService::class.java).setAction(UPDATE_OVERLAY_ONLY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
            Log.d(TAG, "ScreenLockService overlay update requested")
        }
    }
}
