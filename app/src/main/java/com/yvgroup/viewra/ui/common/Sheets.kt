package com.yvgroup.viewra.ui.common

import android.app.Activity
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yvgroup.viewra.R
import com.yvgroup.viewra.databinding.DialogInputBinding
import com.yvgroup.viewra.databinding.ItemOptionBinding
import com.yvgroup.viewra.databinding.SheetBinding

data class Option(
    val label: String,
    val icon: Int = 0,
    val detail: String? = null,
    val selected: Boolean = false,
    val destructive: Boolean = false,
    /** Sheets with toggles stay open. */
    val keepOpen: Boolean = false,
    val action: () -> Unit = {},
)

object Sheets {
    /** The one sheet used for menus and choices. Rows that are only a heading have no action. */
    fun show(context: Context, title: String, build: () -> List<Option>): BottomSheetDialog? {
        if ((context as? Activity)?.isFinishing == true) return null
        val dialog = BottomSheetDialog(context)
        val b = SheetBinding.inflate(LayoutInflater.from(context))
        b.title.text = title
        val adapter = OptionAdapter(build()) { option, self ->
            option.action()
            if (option.keepOpen) self.replace(build()) else dialog.dismiss()
        }
        b.list.adapter = adapter
        dialog.setContentView(b.root)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
        return dialog
    }

    fun <T> choose(context: Context, title: Int, options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) =
        show(context, context.getString(title)) { options.map { o -> Option(label(o), selected = o == selected) { onPick(o) } } }

    fun confirm(context: Context, title: Int, message: Int, action: Int, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(context).setTitle(title).setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(action) { _, _ -> onConfirm() }.show()
    }

    /** [validate] returns an error string id or 0. */
    fun input(context: Context, title: Int, hint: Int, initial: String = "", validate: (String) -> Int = { if (it.isBlank()) R.string.required else 0 }, onDone: (String) -> Unit) {
        val b = DialogInputBinding.inflate(LayoutInflater.from(context))
        b.input.setHint(hint)
        b.input.setText(initial)
        b.input.setSelection(initial.length)
        val dialog = MaterialAlertDialogBuilder(context).setTitle(title).setView(b.root)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.done, null).create()
        fun submit() {
            val error = validate(b.input.text.toString())
            if (error != 0) b.input.error = context.getString(error) else { onDone(b.input.text.toString()); dialog.dismiss() }
        }
        dialog.setOnShowListener { dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() } }
        b.input.setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_DONE).also { if (it) submit() } }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        b.input.requestFocus()
    }

    private class OptionAdapter(private var options: List<Option>, private val onPick: (Option, OptionAdapter) -> Unit) : RecyclerView.Adapter<Holder>() {
        fun replace(new: List<Option>) {
            options = new
            notifyItemRangeChanged(0, new.size)
        }
        override fun getItemCount() = options.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(R.layout.item_option)).also { h ->
            h.itemView.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                options.getOrNull(h.bindingAdapterPosition)?.let { o -> onPick(o, this) }
            }
        }
        override fun onBindViewHolder(holder: Holder, position: Int) = ItemOptionBinding.bind(holder.itemView).run {
            val o = options[position]
            label.text = o.label
            val color = root.context.getColor(if (o.destructive) R.color.accent_text else R.color.label)
            label.setTextColor(color)
            icon.isVisible = o.icon != 0
            if (o.icon != 0) { icon.setImageResource(o.icon); icon.setColorFilter(color) }
            detail.text = o.detail
            detail.isVisible = o.detail != null
            check.isVisible = o.selected
            root.isSelected = o.selected
        }
    }
}

fun TextView.setTextOrGone(value: String?) { text = value; isVisible = !value.isNullOrEmpty() }
