package io.github.childscreentime.ui.fragments

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import io.github.childscreentime.databinding.FragmentFirstBinding
import io.github.childscreentime.ui.activities.StatusActivity

/** Presents a child-safe route from the lock state to today's task list. */
class FirstFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val binding = FragmentFirstBinding.inflate(inflater, container, false)
        binding.openTasksButton.setOnClickListener {
            startActivity(Intent(requireContext(), StatusActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            })
        }
        return binding.root
    }
}
