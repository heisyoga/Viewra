package com.yvgroup.viewra.ui.common

import android.os.Bundle
import android.view.View
import androidx.annotation.LayoutRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.yvgroup.viewra.MainActivity
import com.yvgroup.viewra.container
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

abstract class ScreenFragment(@LayoutRes layout: Int) : Fragment(layout) {
    protected val main get() = requireActivity() as MainActivity
    protected val app get() = requireContext().container
    protected val library get() = app.library

    /** Edge to edge: [header] clears the status bar, [scrolling] ends above the floating bottom panel. */
    protected fun insets(header: View?, vararg scrolling: View) {
        if (header != null) {
            val base = header.paddingTop
            ViewCompat.setOnApplyWindowInsetsListener(header) { v, i ->
                val bars = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                v.updatePadding(top = base + bars.top)
                i
            }
            ViewCompat.requestApplyInsets(header)
        }
        val gap = (16 * resources.displayMetrics.density).toInt()
        main.bottomInset.collectHere { b -> scrolling.forEach { it.updatePadding(bottom = b + gap) } }
    }

    protected fun <T> Flow<T>.collectHere(block: suspend (T) -> Unit) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { collect { block(it) } }
        }
    }

    /** Ignores a second tap that arrives while the first navigation is running. */
    protected fun go(destination: Int, args: Bundle? = null) {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) findNavController().navigate(destination, args)
    }

    protected fun back() { findNavController().popBackStack() }
}
