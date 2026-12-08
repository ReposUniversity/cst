package io.github.childscreentime.ui.activities

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import io.github.childscreentime.R

/** Activity that hosts the screen-time status and navigation fragments. */
class StatusActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_status)
        Log.d(TAG, "StatusActivity started with Navigation Component")
    }

    companion object {
        private const val TAG = "StatusActivity"
    }
}
