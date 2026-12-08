package io.github.childscreentime.ui.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.util.Log
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import io.github.childscreentime.R
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.databinding.FragmentFirstBinding
import io.github.childscreentime.model.Credit
import io.github.childscreentime.utils.AdminPasswordDialog
import io.github.childscreentime.utils.Utils

/** Screen-time status and extension controls. */
class FirstFragment : Fragment() {
    private var binding: FragmentFirstBinding? = null
    private var app: ScreenTimeApplication? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val viewBinding = FragmentFirstBinding.inflate(inflater, container, false)
        binding = viewBinding
        app = ScreenTimeApplication.getFromContext(requireActivity())
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val viewBinding = binding ?: return
        viewBinding.buttonFirst.setOnClickListener { context?.let { TimeManager.extendTimeWithCredits(it, 1) } }
        viewBinding.buttonExtfive.setOnClickListener { context?.let { TimeManager.extendTimeWithCredits(it, 5) } }
        app?.let { currentApp ->
            currentApp.registerCreditCallback(::setButtonVisibility)
            currentApp.getTodayCredit()?.let(::setButtonVisibility)
        }

        (activity as? MenuHost)?.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.menu_main, menu)
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                if (menuItem.itemId != R.id.action_settings) return false
                AdminPasswordDialog.showPasswordDialog(this@FirstFragment, R.id.action_FirstFragment_to_SecondFragment)
                return true
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    private fun setButtonVisibility(credit: Credit) {
        val viewBinding = binding ?: run {
            Log.w(TAG, "setButtonVisibility called but binding is null - fragment view destroyed")
            return
        }
        val currentActivity = activity
        val currentContext = context
        if (currentActivity == null || currentContext == null || !isAdded) {
            Log.w(TAG, "setButtonVisibility called but activity/context is unavailable")
            return
        }
        try {
            val currentApp = app ?: return
            viewBinding.buttonFirst.isEnabled = credit.tenExtends > 0
            viewBinding.buttonExtfive.isEnabled = credit.fiveExtends > 0
            val hasUsageAccess = Utils.isUsageAccessAllowed(currentContext)
            val debugInfo = String.format(
                java.util.Locale.ROOT,
                "Time: %d min | Credit: %s\nUsage Access: %s | Blocked: %s",
                currentApp.getDuration(), credit.asString(), if (hasUsageAccess) "✅" else "❌",
                if (currentApp.isBlocked()) "YES" else "NO",
            )
            viewBinding.duration.text = debugInfo
            Log.d(TAG, "=== UI Update ===")
            Log.d(TAG, "Duration: ${currentApp.getDuration()} minutes")
            Log.d(TAG, "Credit: ${credit.asString()}")
            Log.d(TAG, "Blocked: ${currentApp.isBlocked()}")
            Log.d(TAG, "Usage Access: $hasUsageAccess")
            currentApp.getInteractiveEventTracker()?.let { tracker ->
                Log.d(TAG, "EventTracker - Count: ${tracker.count}, Duration: ${tracker.duration}ms, CurStart: ${tracker.curStartTime}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error updating UI in setButtonVisibility", e)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        app?.registerCreditCallback(null)
        Log.d(TAG, "Unregistered credit callback on fragment destroy")
        binding = null
    }

    companion object {
        private const val TAG = "FirstFragment"
    }
}
