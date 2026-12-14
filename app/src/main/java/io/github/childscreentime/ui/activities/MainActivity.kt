package io.github.childscreentime.ui.activities

import android.app.AlarmManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import io.github.childscreentime.R
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.service.ScreenLockService
import io.github.childscreentime.utils.Utils

/** Launcher activity that checks permissions and starts the monitoring service. */
class MainActivity : AppCompatActivity() {
    private val overlayPermissionLauncher: ActivityResultLauncher<Intent> = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        Log.d(TAG, "Returned from overlay permission settings")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
            Log.i(TAG, "Overlay permission granted - continuing app initialization")
            continueInitialization()
        } else {
            Log.e(TAG, "Overlay permission denied - app cannot function")
            exitWithError("Show over other apps permission is required. Child Screen Time cannot block screen without this permission.")
        }
    }

    private val usageAccessLauncher: ActivityResultLauncher<Intent> = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        Log.d(TAG, "Returned from usage access settings")
        if (Utils.isUsageAccessAllowed(this)) {
            Log.i(TAG, "Usage access permission granted - checking overlay permission")
            checkOverlayPermission()
        } else {
            Log.e(TAG, "Usage access permission denied - app cannot function")
            exitWithError("Usage Access permission is required. Child Screen Time cannot function without accurate time tracking.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_launcher)
        Log.d(TAG, "MainActivity started - checking critical permissions")
        if (!Utils.isUsageAccessAllowed(this)) {
            Log.w(TAG, "Usage access permission not granted - requesting permission")
            requestUsageAccessPermission()
            return
        }
        Log.i(TAG, "Usage access permission confirmed - checking overlay permission")
        checkOverlayPermission()
    }

    private fun continueInitialization() {
        Log.d(TAG, "All critical permissions granted - initializing app")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!alarmManager.canScheduleExactAlarms()) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
            }
        }
        val app = ScreenTimeApplication.getFromContext(this)
        app.setRunning(true)
        checkNotificationPermission()
        ScreenLockService.startService(this)
        val isForBlocking = intent?.getBooleanExtra(FOR_BLOCKING, false) == true
        if (isForBlocking) {
            Log.d(TAG, "MainActivity started for blocking - staying in foreground to pause other apps")
            blockingInstance = this
        } else {
            if (ScreenTimeApplication.getFromContext(this).isBlocked()) {
                Log.d(TAG, "Device is blocked - finishing MainActivity, service will handle blocking UI")
                finish()
            } else {
                Log.d(TAG, "Device is not blocked - showing StatusActivity")
                showStatusActivity()
                finish()
            }
        }
    }

    private fun showStatusActivity() {
        try {
            val statusIntent = Intent(this, StatusActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            startActivity(statusIntent)
            Log.d(TAG, "StatusActivity launched successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch StatusActivity", e)
        }
    }

    private fun requestUsageAccessPermission() {
        Toast.makeText(this, "Usage Access permission is required for Child Screen Time to function properly", Toast.LENGTH_LONG).show()
        try {
            usageAccessLauncher.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open usage access settings", e)
            exitWithError("Cannot open usage access settings. Please grant Usage Access permission manually in Settings → Special access → Usage access")
        }
    }

    private fun exitWithError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        Log.e(TAG, "Exiting app: $message")
        Handler(mainLooper).postDelayed({
            finishAndRemoveTask()
            System.exit(1)
        }, 3_000)
    }

    private fun checkOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!Settings.canDrawOverlays(this)) {
                Log.w(TAG, "Overlay permission needed - showing explanation to user")
                showOverlayPermissionDialog()
            } else {
                Log.i(TAG, "Overlay permission already granted - continuing")
                continueInitialization()
            }
        } else {
            Log.i(TAG, "Overlay permission not required on this Android version - continuing")
            continueInitialization()
        }
    }

    private fun showOverlayPermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.overlay_permission_title)
            .setMessage(R.string.overlay_permission_message)
            .setPositiveButton(R.string.grant_permission) { _, _ ->
                val permissionIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    data = android.net.Uri.parse("package:$packageName")
                }
                try {
                    overlayPermissionLauncher.launch(permissionIntent)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to open overlay permission settings", e)
                    exitWithError("Unable to open permission settings. Please manually grant 'Show over other apps' permission in Settings.")
                }
            }
            .setNegativeButton(R.string.exit_app) { _, _ ->
                exitWithError("Show over other apps permission is required. Child Screen Time cannot function without this permission.")
            }
            .setCancelable(false)
            .show()
    }

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Notification permission needed - requesting")
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!Utils.isUsageAccessAllowed(this)) {
            Log.w(TAG, "User returned without granting usage access permission")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Log.w(TAG, "User returned without granting overlay permission")
            return
        }
        Log.d(TAG, "Activity resumed - checking current blocking state")
        TimeManager.updateBlockedState(this)
        if (!ScreenTimeApplication.getFromContext(this).isBlocked()) {
            Log.d(TAG, "Device is not blocked - finishing MainActivity to show normal content")
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (blockingInstance === this) blockingInstance = null
    }

    companion object {
        private const val TAG = "MainActivity"
        private const val FOR_BLOCKING = "FOR_BLOCKING"
        private const val NOTIFICATION_PERMISSION_REQUEST = 1001
        private var blockingInstance: MainActivity? = null

        @JvmStatic
        fun startMainActivity(context: Context) {
            Log.d(TAG, "Restarting service via MainActivity")
            ScreenLockService.startService(context)
        }

        @JvmStatic
        fun finishBlockingInstance() {
            blockingInstance?.let {
                Log.d(TAG, "Finishing MainActivity that was kept for blocking")
                it.finish()
                blockingInstance = null
            }
        }
    }
}
