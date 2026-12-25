package com.yvgroup.viewra.ui.player

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.text.HtmlCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ListAdapter
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.yvgroup.viewra.MainActivity
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.Comment
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.databinding.ItemCommentBinding
import com.yvgroup.viewra.databinding.SheetBinding
import com.yvgroup.viewra.ui.common.Diff
import com.yvgroup.viewra.ui.common.Format
import com.yvgroup.viewra.ui.common.Holder
import com.yvgroup.viewra.ui.common.Pager
import com.yvgroup.viewra.ui.common.StatusAdapter
import com.yvgroup.viewra.ui.common.avatar
import com.yvgroup.viewra.ui.common.inflate
import com.yvgroup.viewra.ui.common.message
import com.yvgroup.viewra.ui.common.onNearEnd
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Comments load only when opened. Writing needs an account at the source, so that opens the official page. */
object CommentsSheet {
    fun show(activity: MainActivity, item: ContentItem) {
        val provider = activity.container.content.of(item.provider)
        val dialog = BottomSheetDialog(activity)
        val b = SheetBinding.inflate(LayoutInflater.from(activity))
        val pager = Pager<Unit, Comment>(dialog.lifecycleScope, { it.id }) { _, token -> provider.comments(item.externalId, token) }
        val open = MutableStateFlow<Map<String, List<Comment>>>(emptyMap())
        val adapter = CommentAdapter { c ->
            if (open.value.containsKey(c.id)) { open.value -= c.id; return@CommentAdapter }
            dialog.lifecycleScope.launch {
                try {
                    open.value += c.id to provider.replies(item.externalId, c.id)
                } catch (e: AppError) {
                    activity.message(e.message())
                }
            }
        }
        val status = StatusAdapter()
        b.title.setText(R.string.comments)
        b.list.adapter = ConcatAdapter(adapter, status)
        b.list.itemAnimator = null
        b.list.onNearEnd { pager.more() }
        val write = StatusAdapter.Status(icon = R.drawable.ic_comment, title = R.string.no_comments, action = R.string.write_official, onAction = { activity.actions.browse(item.url) })
        dialog.lifecycleScope.launch {
            combine(pager.state, open, ::Pair).collect { (s, replies) ->
                adapter.submitList(s.items.flatMap { listOf(it) + replies[it.id].orEmpty() })
                status.show(s, write, pager::retry)
                if (s.end && s.items.isNotEmpty()) status.status = write.copy(icon = 0, title = 0)
            }
        }
        pager.load(Unit)
        dialog.setContentView(b.root)
        dialog.behavior.state = BottomSheetBehavior.STATE_HALF_EXPANDED
        b.root.minimumHeight = activity.resources.displayMetrics.heightPixels / 2
        dialog.show()
    }

    private class CommentAdapter(private val onReplies: (Comment) -> Unit) : ListAdapter<Comment, Holder>(Diff { it.id }) {
        override fun getItemViewType(position: Int) = R.layout.item_comment
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(viewType)).also { h ->
            ItemCommentBinding.bind(h.itemView).replies.setOnClickListener { currentList.getOrNull(h.bindingAdapterPosition)?.let(onReplies) }
        }
        override fun onBindViewHolder(holder: Holder, position: Int) = ItemCommentBinding.bind(holder.itemView).run {
            val c = getItem(position)
            val dp = root.resources.displayMetrics.density
            root.setPaddingRelative(((if (c.isReply) 68 else 20) * dp).toInt(), root.paddingTop, root.paddingEnd, root.paddingBottom)
            avatar.avatar(c.avatar, c.author)
            author.text = listOfNotNull(c.author, Format.ago(c.publishedAt)).joinToString(" · ")
            text.text = HtmlCompat.fromHtml(c.text, HtmlCompat.FROM_HTML_MODE_COMPACT).trim()
            replies.isVisible = c.replyCount > 0
            replies.text = root.resources.getQuantityString(R.plurals.replies, c.replyCount, c.replyCount)
        }
    }
}
