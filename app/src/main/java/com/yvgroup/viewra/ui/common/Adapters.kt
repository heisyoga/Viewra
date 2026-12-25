package com.yvgroup.viewra.ui.common

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.request.transformations
import coil3.transform.CircleCropTransformation
import com.yvgroup.viewra.R
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.databinding.ItemCardBinding
import com.yvgroup.viewra.databinding.ItemChannelBinding
import com.yvgroup.viewra.databinding.ItemCompactBinding
import com.yvgroup.viewra.databinding.ItemRowBinding
import com.yvgroup.viewra.databinding.ItemStatusBinding
import com.yvgroup.viewra.databinding.ItemStoryBinding

fun ViewGroup.inflate(@LayoutRes id: Int): View = LayoutInflater.from(context).inflate(id, this, false)
class Holder(view: View) : RecyclerView.ViewHolder(view)

fun ImageView.art(url: String?) = if (url == null) { dispose(); setImageDrawable(null) } else { load(url) }

fun ImageView.avatar(url: String?, name: String) {
    if (url == null) {
        dispose()
        setImageDrawable(InitialDrawable(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•", context.getColor(R.color.label)))
    } else {
        load(url) { transformations(CircleCropTransformation()) }
    }
}

class ContentAdapter(
    private val large: Boolean,
    private val onClick: (ContentItem) -> Unit,
    private val onMore: (ContentItem) -> Unit,
    private val onCreator: ((ContentItem) -> Unit)? = null,
    private val progress: (ContentItem) -> Float = { 0f },
    private val note: (ContentItem) -> String? = { null },
) : ListAdapter<ContentItem, Holder>(Diff { it.key }) {

    override fun getItemViewType(position: Int) = if (large) R.layout.item_card else R.layout.item_compact

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val h = Holder(parent.inflate(viewType))
        fun item() = currentList.getOrNull(h.bindingAdapterPosition)
        h.itemView.setOnClickListener { item()?.let(onClick) }
        h.itemView.setOnLongClickListener { item()?.let(onMore); true }
        h.itemView.findViewById<View>(R.id.more).setOnClickListener { item()?.let(onMore) }
        if (large) h.itemView.findViewById<View>(R.id.avatar).setOnClickListener { item()?.let { i -> onCreator?.invoke(i) } }
        return h
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val i = getItem(position)
        val c = holder.itemView.context
        val art: ArtView
        if (large) ItemCardBinding.bind(holder.itemView).run {
            art = this.art
            title.text = i.title
            meta.text = Format.meta(c, i)
            avatar.avatar(i.creatorAvatar, i.creatorName)
            more.contentDescription = c.getString(R.string.more_for, i.title)
        } else ItemCompactBinding.bind(holder.itemView).run {
            art = this.art
            title.text = i.title
            creator.text = i.creatorName
            creator.isVisible = i.creatorName.isNotEmpty()
            meta.text = note(i) ?: Format.viewsAndAge(c, i)
            meta.isVisible = meta.text.isNotEmpty()
            more.contentDescription = c.getString(R.string.more_for, i.title)
        }
        holder.itemView.contentDescription = Format.spoken(c, i)
        art.art(if (large) i.thumbLarge ?: i.thumb else i.thumb ?: i.thumbLarge)
        art.badge = Format.duration(i.durationSec)
        art.live = i.live
        art.watched = progress(i)
    }
}

class ChannelAdapter(
    private val onClick: (Channel) -> Unit,
    private val onFollow: (Channel, Boolean) -> Unit,
) : ListAdapter<Channel, Holder>(Diff { it.key }) {
    var followed: Set<String> = emptySet()
        set(value) {
            val changed = (field - value) + (value - field)
            field = value
            currentList.forEachIndexed { i, c -> if (c.key in changed) notifyItemChanged(i) }
        }

    override fun getItemViewType(position: Int) = R.layout.item_channel
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(viewType)).also { h ->
        val b = ItemChannelBinding.bind(h.itemView)
        h.itemView.setOnClickListener { currentList.getOrNull(h.bindingAdapterPosition)?.let(onClick) }
        b.follow.setOnClickListener { currentList.getOrNull(h.bindingAdapterPosition)?.let { onFollow(it, it.key !in followed) } }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = ItemChannelBinding.bind(holder.itemView).run {
        val ch = getItem(position)
        name.text = ch.name
        meta.setTextOrGone(Format.channel(root.context, ch))
        avatar.avatar(ch.avatar, ch.name)
        follow.bindFollow(ch.key in followed, ch.name)
    }
}

fun TextView.bindFollow(on: Boolean, name: String) {
    isSelected = on
    setText(if (on) R.string.following else R.string.follow)
    contentDescription = context.getString(if (on) R.string.unfollow_name else R.string.follow_name, name)
}

data class Story(val key: String, val name: String, val avatar: String?, val icon: Int = 0, val fresh: Boolean = false, val onClick: () -> Unit)

class StoryAdapter : ListAdapter<Story, Holder>(Diff { it.key }) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(R.layout.item_story)).also { h ->
        h.itemView.setOnClickListener { currentList.getOrNull(h.bindingAdapterPosition)?.onClick?.invoke() }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = ItemStoryBinding.bind(holder.itemView).run {
        val s = getItem(position)
        name.text = s.name
        dot.isVisible = s.fresh
        root.contentDescription = if (s.fresh) root.context.getString(R.string.has_new, s.name) else s.name
        if (s.icon != 0) {
            avatar.dispose()
            avatar.scaleType = ImageView.ScaleType.CENTER
            avatar.setImageResource(s.icon)
            avatar.setColorFilter(root.context.getColor(R.color.label))
        } else {
            avatar.scaleType = ImageView.ScaleType.FIT_CENTER
            avatar.clearColorFilter()
            avatar.avatar(s.avatar, s.name)
        }
    }
}

/** A horizontal strip (stories, chips, history) as one row of a vertical list. Scroll position survives rebinding. */
class StripAdapter(private val inner: RecyclerView.Adapter<*>) : RecyclerView.Adapter<Holder>() {
    var visible = true
        set(value) {
            if (field == value) return
            field = value
            if (value) notifyItemInserted(0) else notifyItemRemoved(0)
        }

    override fun getItemCount() = if (visible) 1 else 0
    override fun getItemViewType(position: Int) = R.layout.item_horizontal
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(viewType)).also {
        (it.itemView as RecyclerView).run {
            itemAnimator = null
        }
        it.setIsRecyclable(false)
    }
    override fun onBindViewHolder(holder: Holder, position: Int) {
        (holder.itemView as RecyclerView).run { if (adapter !== inner) adapter = inner }
    }
}

class ChipAdapter<T>(private val items: List<T>, private val label: (T) -> Int, private val onPick: (T) -> Unit) : RecyclerView.Adapter<Holder>() {
    var selected: T = items.first()
        set(value) {
            val old = items.indexOf(field)
            field = value
            notifyItemChanged(old)
            notifyItemChanged(items.indexOf(value))
        }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(R.layout.item_chip)).also { h ->
        h.itemView.setOnClickListener { items.getOrNull(h.bindingAdapterPosition)?.takeIf { it != selected }?.let { selected = it; onPick(it) } }
    }
    override fun onBindViewHolder(holder: Holder, position: Int) = (holder.itemView as TextView).run {
        setText(label(items[position]))
        isSelected = items[position] == selected
    }
}

/** Loading, empty and error states share one row, so every list explains itself the same way. */
class StatusAdapter : RecyclerView.Adapter<Holder>() {
    data class Status(
        val loading: Boolean = false, val icon: Int = 0, val title: Int = 0, val message: Int = 0,
        val action: Int = 0, val onAction: () -> Unit = {},
    )

    var status: Status? = null
        set(value) {
            val old = field
            field = value
            when {
                old == null && value != null -> notifyItemInserted(0)
                old != null && value == null -> notifyItemRemoved(0)
                old != value -> notifyItemChanged(0)
            }
        }

    fun <T> show(s: ListState<T>, empty: Status, retry: () -> Unit) {
        status = when {
            s.loading -> Status(loading = true)
            s.error != null -> Status(icon = if (s.error is com.yvgroup.viewra.core.model.AppError.Offline) R.drawable.ic_offline else R.drawable.ic_info,
                title = R.string.cannot_load, message = s.error.message(), action = R.string.retry, onAction = retry)
            s.items.isEmpty() && s.end -> empty
            else -> null
        }
    }

    override fun getItemCount() = if (status == null) 0 else 1
    override fun getItemViewType(position: Int) = R.layout.item_status
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(viewType))
    override fun onBindViewHolder(holder: Holder, position: Int): Unit = ItemStatusBinding.bind(holder.itemView).run {
        val s = status ?: return
        progress.isVisible = s.loading
        icon.isVisible = s.icon != 0
        if (s.icon != 0) icon.setImageResource(s.icon)
        title.isVisible = s.title != 0
        if (s.title != 0) title.setText(s.title)
        message.isVisible = s.message != 0
        if (s.message != 0) message.setText(s.message)
        action.isVisible = s.action != 0
        if (s.action != 0) action.setText(s.action)
        action.setOnClickListener { s.onAction() }
    }
}

/** Inset-grouped rows, as in iOS Settings. */
sealed interface Row {
    val id: String

    data class LargeTitle(val text: String) : Row { override val id get() = "title" }
    data class Section(val text: String) : Row { override val id get() = "section:$text" }
    data class Item(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val icon: Int = 0,
        val art: String? = null,
        val showArt: Boolean = false,
        val value: String? = null,
        val toggle: Boolean? = null,
        val chevron: Boolean = true,
        val destructive: Boolean = false,
    ) : Row
}

class RowAdapter(private val onLongClick: (Row.Item) -> Boolean = { false }, private val onClick: (Row.Item) -> Unit) : ListAdapter<Row, Holder>(Diff { it.id }) {
    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is Row.LargeTitle -> R.layout.item_large_title
        is Row.Section -> R.layout.item_section
        is Row.Item -> R.layout.item_row
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(viewType)).also { h ->
        if (viewType != R.layout.item_row) return@also
        h.itemView.setOnClickListener { (currentList.getOrNull(h.bindingAdapterPosition) as? Row.Item)?.let(onClick) }
        h.itemView.setOnLongClickListener { (currentList.getOrNull(h.bindingAdapterPosition) as? Row.Item)?.let(onLongClick) == true }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        when (val r = getItem(position)) {
            is Row.LargeTitle -> (holder.itemView as TextView).text = r.text
            is Row.Section -> (holder.itemView as TextView).text = r.text
            is Row.Item -> bind(ItemRowBinding.bind(holder.itemView), r, position)
        }
    }

    private fun bind(b: ItemRowBinding, r: Row.Item, position: Int) = b.run {
        val c = root.context
        val first = position == 0 || currentList[position - 1] !is Row.Item
        val last = position == currentList.lastIndex || currentList[position + 1] !is Row.Item
        root.background = GroupBackground.create(c, first, last)
        title.text = r.title
        title.setTextColor(c.getColor(if (r.destructive) R.color.accent_text else R.color.label))
        subtitle.text = r.subtitle
        subtitle.isVisible = !r.subtitle.isNullOrEmpty()
        icon.isVisible = r.icon != 0
        if (r.icon != 0) icon.setImageResource(r.icon)
        art.isVisible = r.showArt
        if (r.showArt) art.art(r.art)
        value.text = r.value
        value.isVisible = r.value != null
        toggle.isVisible = r.toggle != null
        toggle.isChecked = r.toggle == true
        chevron.isVisible = r.chevron && r.toggle == null
        chevron.setImageResource(R.drawable.ic_forward)
        androidx.core.view.ViewCompat.setStateDescription(root, r.toggle?.let { c.getString(if (it) R.string.on else R.string.off) })
    }

    /** Corners depend on neighbours, so rows next to an insertion have to be redrawn too. */
    override fun onCurrentListChanged(previousList: MutableList<Row>, currentList: MutableList<Row>) {
        if (previousList.size != currentList.size && previousList.isNotEmpty()) notifyItemRangeChanged(0, currentList.size)
    }
}

class Diff<T : Any>(private val key: (T) -> Any) : DiffUtil.ItemCallback<T>() {
    override fun areItemsTheSame(a: T, b: T) = key(a) == key(b)
    @android.annotation.SuppressLint("DiffUtilEquals") // only used with data classes
    override fun areContentsTheSame(a: T, b: T) = a == b
}

private val concatConfig = ConcatAdapter.Config.Builder().setIsolateViewTypes(false).build()

/** Cards flow into two columns on wide screens; everything else keeps the full width. */
fun RecyclerView.stack(vararg adapters: RecyclerView.Adapter<out RecyclerView.ViewHolder>) {
    val columns = resources.getInteger(R.integer.columns)
    val concat = ConcatAdapter(concatConfig, *adapters)
    layoutManager = GridLayoutManager(context, columns).apply {
        spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = when (concat.getItemViewType(position)) {
                R.layout.item_card, R.layout.item_compact, R.layout.item_channel -> 1
                else -> columns
            }
        }
    }
    adapter = concat
}

fun RecyclerView.onNearEnd(threshold: Int = 6, block: () -> Unit) = addOnScrollListener(object : RecyclerView.OnScrollListener() {
    override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
        val lm = rv.layoutManager as LinearLayoutManager
        fun near() = lm.findLastVisibleItemPosition() >= lm.itemCount - threshold
        // Checked again after layout: while new rows are being inserted the end only looks near.
        if (dy >= 0 && near()) rv.post { if (near()) block() }
    }
})
