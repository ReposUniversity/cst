package io.github.childscreentime.ui.fragments

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import io.github.childscreentime.R
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.databinding.FragmentStatusBinding
import io.github.childscreentime.model.Credit
import io.github.childscreentime.utils.AdminPasswordDialog
import io.github.childscreentime.utils.Utils

/** Displays current screen-time status and admin access. */
class StatusFragment : Fragment() {
    private var binding: FragmentStatusBinding? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val viewBinding = FragmentStatusBinding.inflate(inflater, container, false)
        binding = viewBinding
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().let { activity ->
            (activity as MenuHost).addMenuProvider(object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.menu_main, menu)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    if (menuItem.itemId == R.id.action_settings) {
                        Log.d(TAG, "Admin settings menu clicked from StatusFragment")
                        AdminPasswordDialog.showPasswordDialog(this@StatusFragment, R.id.action_StatusFragment_to_SecondFragment)
                        return true
                    }
                    return false
                }
            }, viewLifecycleOwner, Lifecycle.State.RESUMED)
        }
        refreshStatus()
        binding?.root?.findViewById<View>(R.id.refreshButton)?.setOnClickListener { refreshStatus() }
        binding?.root?.findViewById<View>(R.id.settingsButton)?.setOnClickListener {
            Log.d(TAG, "Settings button clicked - opening admin dialog")
            AdminPasswordDialog.showPasswordDialog(this, R.id.action_StatusFragment_to_SecondFragment)
        }
    }

    private fun refreshStatus() {
        val currentContext = context ?: return
        val viewBinding = binding ?: return
        val app = ScreenTimeApplication.getFromContext(currentContext)
        Log.d(TAG, "Before refresh - duration: ${app.getDuration()} minutes")
        TimeManager.updateBlockedState(currentContext)
        Log.d(TAG, "After refresh - duration: ${app.getDuration()} minutes")
        val credit: Credit? = app.getTodayCredit()
        val status = String.format(
            java.util.Locale.ROOT,
            "Current Usage: %d minutes\nCredit: %s\nBlocked: %s\n\nInteractive Events: %s",
            app.getDuration(), credit?.asString() ?: "No credit", if (app.isBlocked()) "YES" else "NO",
            getEventTrackerInfo(app),
        )
        viewBinding.statusText.text = status
        Log.d(TAG, "Status updated: $status")
    }

    private fun getEventTrackerInfo(app: ScreenTimeApplication): String {
        return try {
            val tracker = app.getInteractiveEventTracker()
            if (tracker != null) String.format(java.util.Locale.ROOT, "Count: %d, Duration: %dms", tracker.count, tracker.duration)
            else "No tracking data"
        } catch (e: Exception) {
            Log.e(TAG, "Error getting event tracker info", e)
            "No tracking data"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding = null
    }

    companion object {
        private const val TAG = "StatusFragment"
    }
}
