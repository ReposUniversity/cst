package io.github.childscreentime.ui.activities

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import io.github.childscreentime.R
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.model.FamilyTaskStore
import io.github.childscreentime.service.AppRestrictionAccessibilityService
import io.github.childscreentime.service.ScreenLockService
import io.github.childscreentime.utils.AdminPasswordDialog

/** PIN-gated route from the blocking screen so a parent can release the current day. */
class ParentUnlockActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_RESTRICTED_PACKAGE = "restricted_app_package"
    }

    private var pinDialogShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_parent_unlock)
    }

    override fun onStart() {
        super.onStart()
        AppRestrictionAccessibilityService.onPinActivityVisible()
        ScreenLockService.setManagerVisible(this, true)
    }

    override fun onResume() {
        super.onResume()
        if (pinDialogShowing) return
        pinDialogShowing = true
        window.decorView.post {
            if (!isFinishing && !isDestroyed) {
                AdminPasswordDialog.showPasswordDialog(
                    this,
                    onSuccess = {
                        val restrictedPackage = intent.getStringExtra(EXTRA_RESTRICTED_PACKAGE)
                        if (restrictedPackage.isNullOrBlank()) {
                            FamilyTaskStore(this).unlockToday()
                            TimeManager.updateBlockedState(this)
                            Toast.makeText(this, "O dia de hoje foi liberado", Toast.LENGTH_LONG).show()
                        } else if (ScreenTimeApplication.getFromContext(this).allowRestrictedAppForSession(restrictedPackage)) {
                            Toast.makeText(this, "Acesso autorizado até sair deste app", Toast.LENGTH_LONG).show()
                            openAuthorizedApp(restrictedPackage)
                        }
                        ScreenLockService.updateOverlayState(this)
                        finish()
                    },
                    onCancel = {
                        leaveRestrictedAppOnCancel()
                        finish()
                    },
                )
            } else {
                pinDialogShowing = false
            }
        }
    }

    private fun openAuthorizedApp(packageName: String) {
        val launchIntent = if (packageName == "com.android.settings") {
            Intent(Settings.ACTION_SETTINGS)
        } else {
            packageManager.getLaunchIntentForPackage(packageName)
        } ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(launchIntent)
    }

    private fun leaveRestrictedAppOnCancel() {
        if (intent.getStringExtra(EXTRA_RESTRICTED_PACKAGE).isNullOrBlank()) return
        startActivity(Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        })
    }

    override fun onStop() {
        super.onStop()
        AppRestrictionAccessibilityService.onPinActivityHidden()
        ScreenLockService.setManagerVisible(this, false)
    }
}
