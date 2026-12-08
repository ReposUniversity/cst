package io.github.childscreentime.ui.fragments

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import io.github.childscreentime.R
import io.github.childscreentime.core.DeviceSecurityManager
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.databinding.FragmentSecondBinding
import io.github.childscreentime.service.ParentDiscoveryService

/** Admin settings and custom time extension controls. */
class SecondFragment : Fragment() {
    private var binding: FragmentSecondBinding? = null
    private var securityManager: DeviceSecurityManager? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        binding = FragmentSecondBinding.inflate(inflater, container, false)
        Log.d(TAG, "onCreateView completed, deferring security manager initialization")
        return binding!!.root
    }

    private fun initializeSecurityManager() {
        Log.d(TAG, "Attempting to initialize SecurityManager...")
        try {
            val currentContext = activity ?: context
            if (currentContext == null) {
                Log.e(TAG, "No context available for SecurityManager initialization")
                scheduleSecurityManagerRetry()
                return
            }
            securityManager = DeviceSecurityManager(currentContext)
            Log.d(TAG, "SecurityManager initialized successfully")
            setupParentDiscoveryToggle()
            setupDeviceIdDisplay()
        } catch (e: Exception) {
            Log.e(TAG, "Security initialization failed", e)
            securityManager = null
            scheduleSecurityManagerRetry()
        }
    }

    private fun scheduleSecurityManagerRetry() {
        Log.d(TAG, "Scheduling SecurityManager retry...")
        Handler(Looper.getMainLooper()).postDelayed({
            if (securityManager == null && isAdded && view != null) {
                Log.d(TAG, "Retrying SecurityManager initialization...")
                try {
                    activity?.let { currentActivity ->
                        securityManager = DeviceSecurityManager(currentActivity)
                        Log.d(TAG, "SecurityManager retry successful")
                        setupParentDiscoveryToggle()
                        setupDeviceIdDisplay()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "SecurityManager retry failed", e)
                }
            }
        }, 2_000)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupExitButton()
        setupExtendButton()
        hideVirtualKeyboard()
        initializeSecurityManager()
    }

    override fun onResume() {
        super.onResume()
        Log.d(TAG, "onResume - refreshing UI elements")
        hideVirtualKeyboard()
        when {
            securityManager == null -> {
                Log.w(TAG, "SecurityManager is null in onResume, forcing reinitialization")
                initializeSecurityManager()
            }
            securityManager?.isSecurityEnabled() == true -> {
                Log.d(TAG, "SecurityManager exists, refreshing UI elements")
                setupParentDiscoveryToggle()
                setupDeviceIdDisplay()
            }
            else -> {
                Log.w(TAG, "SecurityManager not enabled in onResume, attempting reinitialization")
                securityManager = null
                initializeSecurityManager()
            }
        }
    }

    private fun hideVirtualKeyboard() {
        try {
            val currentView = view ?: return
            binding?.numExtend?.clearFocus()
            val inputMethodManager = activity?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            inputMethodManager?.hideSoftInputFromWindow(currentView.windowToken, 0)
            currentView.requestFocus()
            Log.d(TAG, "Virtual keyboard hidden and focus cleared")
        } catch (e: Exception) {
            Log.e(TAG, "Error hiding virtual keyboard", e)
        }
    }

    private fun setupExitButton() {
        binding?.buttonSecond?.setOnClickListener {
            val app = ScreenTimeApplication.getFromContext(requireActivity())
            app.stopBackgroundMonitoring()
            activity?.finishAndRemoveTask()
            System.exit(0)
        }
    }

    private fun setupExtendButton() {
        binding?.buttonEtendCust?.setOnClickListener {
            try {
                hideVirtualKeyboard()
                val minutes = binding?.numExtend?.text?.toString()?.toInt() ?: 0
                context?.let { TimeManager.directTimeExtension(it, minutes) }
                binding?.numExtend?.setText("")
            } catch (e: NumberFormatException) {
                Log.e(TAG, "Invalid extend time entered", e)
                hideVirtualKeyboard()
            }
        }
        binding?.numExtend?.apply {
            clearFocus()
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    hideVirtualKeyboard()
                    true
                } else false
            }
        }
    }

    private fun setupParentDiscoveryToggle() {
        val viewBinding = binding ?: run {
            Log.w(TAG, "Binding is null, cannot setup parent discovery toggle")
            return
        }
        val toggle: CheckBox = viewBinding.parentDiscoveryToggle
        val description: TextView = viewBinding.parentDiscoveryDescription
        toggle.setOnCheckedChangeListener(null)
        if (securityManager?.isSecurityEnabled() != true) {
            Log.w(TAG, "SecurityManager not available, disabling parent discovery controls")
            toggle.isEnabled = false
            toggle.isChecked = false
            description.text = "Parent discovery unavailable - security initialization failed"
            description.setTextColor(0xFFFF0000.toInt())
            return
        }
        Log.d(TAG, "Setting up parent discovery toggle with SecurityManager")
        toggle.isEnabled = true
        val enabled = context?.let { ParentDiscoveryService.isDiscoveryEnabled(it) } == true
        toggle.isChecked = enabled
        updateDiscoveryStatus(description, enabled)
        toggle.setOnCheckedChangeListener { _, isChecked ->
            context?.let { ParentDiscoveryService.setDiscoveryEnabled(it, isChecked) }
            updateDiscoveryStatus(description, isChecked)
            Toast.makeText(context, if (isChecked) "Parent discovery enabled" else "Parent discovery disabled", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateDiscoveryStatus(statusView: TextView, enabled: Boolean) {
        if (!enabled) {
            statusView.text = "Parent discovery disabled"
            statusView.setTextColor(0xFF666666.toInt())
            return
        }
        val isRunning = context?.let { ParentDiscoveryService.isServiceRunning(it) } == true
        statusView.text = if (isRunning) "Ready for parent device discovery" else "Discovery service starting..."
        statusView.setTextColor(if (isRunning) 0xFF00AA00.toInt() else 0xFFFF8800.toInt())
    }

    private fun setupDeviceIdDisplay() {
        val viewBinding = binding ?: run {
            Log.w(TAG, "Binding is null, cannot setup device ID display")
            return
        }
        val deviceIdText = viewBinding.deviceIdText
        val deviceIdCopy = viewBinding.deviceIdCopy
        deviceIdCopy.setOnClickListener(null)
        if (securityManager?.isSecurityEnabled() != true) {
            Log.w(TAG, "SecurityManager not available, showing security disabled")
            deviceIdText.text = "SECURITY_DISABLED"
            deviceIdText.setTextColor(0xFFFF0000.toInt())
            deviceIdCopy.isEnabled = false
            return
        }
        val deviceId = securityManager!!.getDeviceId()
        deviceIdText.text = deviceId
        deviceIdText.setTextColor(0xFF000000.toInt())
        deviceIdCopy.isEnabled = true
        Log.d(TAG, "Device ID display updated: $deviceId")
        deviceIdCopy.setOnClickListener {
            try {
                val clipboard = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Device ID", deviceId))
                Toast.makeText(context, R.string.device_id_copied, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.e(TAG, "Error copying device ID", e)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding = null
    }

    companion object {
        private const val TAG = "SecondFragment"
    }
}
