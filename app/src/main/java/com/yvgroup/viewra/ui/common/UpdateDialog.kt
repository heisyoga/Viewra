package com.yvgroup.viewra.ui.common

import android.text.format.Formatter
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yvgroup.viewra.BuildConfig
import com.yvgroup.viewra.MainActivity
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.update.UpdateError
import com.yvgroup.viewra.core.update.UpdateState
import com.yvgroup.viewra.databinding.DialogUpdateBinding

/**
 * Updating is required, so there is no "later". The one way past it is after a failure: a broken download or a
 * full phone must not lock anyone out of the app.
 */
class UpdateDialog(private val activity: MainActivity) {
    private val updater = activity.container.updater
    private var dialog: AlertDialog? = null
    private var b: DialogUpdateBinding? = null
    /** The version the user went past after a failure; asked again the next time the app starts. */
    private var skipped: String? = null

    fun render(s: UpdateState, playing: Boolean) {
        val r = s.release
        if (r == null || r.version == skipped) return close()
        // Never on top of a video that is running; it waits for a pause.
        if (dialog == null) { if (playing) return; open() }
        val b = b ?: return
        val busy = s.step == UpdateState.Step.DOWNLOADING || s.step == UpdateState.Step.INSTALLING
        b.version.text = activity.getString(R.string.update_versions, BuildConfig.VERSION_NAME, r.version, Formatter.formatShortFileSize(activity, r.apkSize))
        // Notes are written in Indonesian and then English, with a line between them.
        val notes = r.notes.split(Regex("\n-{3,}\n")).let { if (activity.resources.configuration.locales[0].language in setOf("in", "id")) it.first() else it.last() }.trim()
        if (b.notes.text.toString() != notes) b.notes.text = notes
        b.notes.isVisible = notes.isNotEmpty()
        b.progress.isVisible = busy
        b.progress.progress = s.percent
        b.status.isVisible = busy || s.error != null
        b.status.text = when {
            s.step == UpdateState.Step.DOWNLOADING -> activity.getString(R.string.update_downloading, s.percent)
            s.step == UpdateState.Step.INSTALLING -> activity.getString(R.string.update_confirm)
            s.error != null -> activity.getString(when (s.error) {
                UpdateError.OFFLINE -> R.string.error_offline
                UpdateError.SERVICE -> R.string.update_service
                UpdateError.DAMAGED -> R.string.update_damaged
                UpdateError.UNTRUSTED -> R.string.update_untrusted
                UpdateError.INSTALL -> R.string.update_install_failed
            })
            else -> ""
        }
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.run {
            isEnabled = !busy
            alpha = if (busy) 0.4f else 1f
            setText(if (s.error != null) R.string.retry else R.string.update_now)
        }
        dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.isVisible = s.error != null
    }

    private fun open() {
        val v = DialogUpdateBinding.inflate(activity.layoutInflater)
        b = v
        v.notes.movementMethod = android.text.method.ScrollingMovementMethod()
        dialog = MaterialAlertDialogBuilder(activity).setTitle(R.string.update_required).setView(v.root).setCancelable(false)
            .setPositiveButton(R.string.update_now, null)
            .setNegativeButton(R.string.update_continue) { _, _ -> skipped = updater.state.value.release?.version; dialog = null; b = null }
            .show().apply { getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { updater.install() } }
    }

    /** Asked for in Settings: a version that was skipped may come back. */
    fun unskip() { skipped = null }

    fun close() {
        dialog?.dismiss()
        dialog = null
        b = null
    }
}
