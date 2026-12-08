package io.github.childscreentime.utils

import android.content.Context
import android.util.Log
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.NavHostFragment

/** Shared admin password dialog and navigation helpers. */
object AdminPasswordDialog {
    private const val TAG = "AdminPasswordDialog"
    private const val ADMIN_PASSWORD = "3443"

    fun showPasswordDialog(fragment: Fragment, navigationAction: Int) {
        showPasswordDialog(fragment.context) {
            navigateToSecondFragment(fragment, navigationAction)
        }
    }

    fun showPasswordDialog(context: Context?, onSuccess: (() -> Unit)?) {
        if (context == null) {
            Log.w(TAG, "Cannot show dialog - context is null")
            return
        }

        val passwordInput = EditText(context).apply {
            hint = "Enter admin password"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }

        AlertDialog.Builder(context)
            .setTitle("Admin Access Required")
            .setMessage("Enter password to access admin settings:")
            .setView(passwordInput)
            .setPositiveButton("OK") { _, _ ->
                if (isPasswordCorrect(passwordInput.text.toString())) {
                    Log.d(TAG, "Correct password entered - executing success callback")
                    onSuccess?.invoke()
                } else {
                    Log.d(TAG, "Incorrect password entered")
                    showPasswordError(context)
                }
            }
            .setNegativeButton("Cancel") { dialog, _ ->
                Log.d(TAG, "Password dialog cancelled")
                dialog.dismiss()
            }
            .setCancelable(true)
            .show()
    }

    fun isPasswordCorrect(password: String): Boolean = ADMIN_PASSWORD == password

    private fun navigateToSecondFragment(fragment: Fragment, navigationAction: Int) {
        try {
            NavHostFragment.findNavController(fragment).navigate(navigationAction)
            Log.d(TAG, "Navigation to SecondFragment successful")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to navigate to SecondFragment", e)
        }
    }

    private fun showPasswordError(context: Context) {
        AlertDialog.Builder(context)
            .setTitle("Access Denied")
            .setMessage("Incorrect password!\nAccess denied.")
            .setPositiveButton("OK") { dialog, _ -> dialog.dismiss() }
            .setCancelable(true)
            .show()
    }
}
