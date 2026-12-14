package io.github.childscreentime.utils

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.NavHostFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.childscreentime.R
import io.github.childscreentime.core.ParentPinStore

/** Shared, branded parent PIN gate and navigation helpers. */
object AdminPasswordDialog {
    private const val TAG = "AdminPasswordDialog"

    fun showPasswordDialog(fragment: Fragment, navigationAction: Int) {
        showPasswordDialog(fragment.context, onSuccess = {
            navigateToSecondFragment(fragment, navigationAction)
        })
    }

    fun showPasswordDialog(context: Context?, onSuccess: (() -> Unit)?, onCancel: (() -> Unit)? = null) {
        if (context == null) {
            Log.w(TAG, "Cannot show PIN screen - context is null")
            return
        }

        val dialog = Dialog(context, R.style.Theme_Childscreentime).apply {
            setContentView(R.layout.dialog_parent_pin)
            setCancelable(true)
            setCanceledOnTouchOutside(false)
        }
        val pinInput = dialog.findViewById<TextInputEditText>(R.id.parentPinInput)
        val pinLayout = dialog.findViewById<TextInputLayout>(R.id.parentPinInputLayout)
        val cancelButton = dialog.findViewById<MaterialButton>(R.id.parentPinCancel)
        val submitButton = dialog.findViewById<MaterialButton>(R.id.parentPinSubmit)
        var cancelHandled = false

        fun cancelAccess() {
            if (cancelHandled) return
            cancelHandled = true
            onCancel?.invoke()
        }

        fun submitPin() {
            val enteredPin = pinInput.text?.toString().orEmpty()
            if (isPasswordCorrect(context, enteredPin)) {
                Log.d(TAG, "Correct parent PIN entered")
                dialog.dismiss()
                onSuccess?.invoke()
            } else {
                Log.d(TAG, "Incorrect parent PIN entered")
                pinLayout.error = "PIN incorreto. Tente novamente."
                pinInput.text?.clear()
                pinInput.requestFocus()
            }
        }

        pinInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!s.isNullOrEmpty()) pinLayout.error = null
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        pinInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitPin()
                true
            } else {
                false
            }
        }
        cancelButton.setOnClickListener {
            cancelAccess()
            dialog.dismiss()
        }
        submitButton.setOnClickListener { submitPin() }
        dialog.setOnCancelListener { cancelAccess() }

        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val sideMargin = (32 * context.resources.displayMetrics.density).toInt()
            val minimumWidth = (280 * context.resources.displayMetrics.density).toInt()
            setLayout((context.resources.displayMetrics.widthPixels - sideMargin).coerceAtLeast(minimumWidth), ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    fun isPasswordCorrect(context: Context, password: String): Boolean = ParentPinStore(context).verify(password)

    private fun navigateToSecondFragment(fragment: Fragment, navigationAction: Int) {
        try {
            NavHostFragment.findNavController(fragment).navigate(navigationAction)
            Log.d(TAG, "Navigation to parent screen successful")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to navigate to parent screen", e)
        }
    }
}
