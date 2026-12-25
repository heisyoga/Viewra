package com.yvgroup.viewra.ui.channels

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.RecyclerView
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.UpdatesJob
import com.yvgroup.viewra.core.data.Follow
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.model.RemotePlaylist
import com.yvgroup.viewra.core.model.Sort
import com.yvgroup.viewra.databinding.FragmentChannelBinding
import com.yvgroup.viewra.databinding.ItemChannelHeaderBinding
import com.yvgroup.viewra.databinding.ItemTopicBinding
import com.yvgroup.viewra.ui.common.ContentAdapter
import com.yvgroup.viewra.ui.common.Format
import com.yvgroup.viewra.ui.common.Holder
import com.yvgroup.viewra.ui.common.Option
import com.yvgroup.viewra.ui.common.Pager
import com.yvgroup.viewra.ui.common.Row
import com.yvgroup.viewra.ui.common.RowAdapter
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.setTextOrGone
import com.yvgroup.viewra.ui.common.Sheets
import com.yvgroup.viewra.ui.common.StatusAdapter
import com.yvgroup.viewra.ui.common.art
import com.yvgroup.viewra.ui.common.avatar
import com.yvgroup.viewra.ui.common.bindFollow
import com.yvgroup.viewra.ui.common.inflate
import com.yvgroup.viewra.ui.common.onNearEnd
import com.yvgroup.viewra.ui.common.stack
import com.yvgroup.viewra.ui.library.Collection
import com.yvgroup.viewra.ui.library.CollectionFragment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class ChannelTab(val label: Int) { HOME(R.string.home), VIDEOS(R.string.videos), PLAYLISTS(R.string.playlists), ABOUT(R.string.about) }

class ChannelViewModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    private val c = app.container
    val provider = ProviderId.valueOf(saved.get<String>("provider")!!)
    val id = saved.get<String>("id")!!
    val channel = MutableStateFlow(Channel(provider, id, saved.get<String>("name").orEmpty()))
    val tab = MutableStateFlow(ChannelTab.HOME)
    val key = ContentItem.keyOf(provider, id)
    val videos = Pager<Sort, ContentItem>(viewModelScope, { it.key }) { sort, t -> c.content.source.channelVideos(id, sort, t) }
    val playlists = Pager<Unit, RemotePlaylist>(viewModelScope, { it.id }) { _, t -> c.content.source.channelPlaylists(id, t) }

    init {
        videos.load(Sort.VIEWS)
        viewModelScope.launch {
            try { channel.value = c.content.source.channel(id) } catch (_: AppError) { /* the video list reports the problem */ }
        }
        viewModelScope.launch { c.library.markSeen(key, System.currentTimeMillis()) }
    }

    fun select(t: ChannelTab) {
        if (tab.value == t) return
        tab.value = t
        when (t) {
            ChannelTab.HOME -> videos.load(Sort.VIEWS)
            ChannelTab.VIDEOS -> videos.load(Sort.NEWEST)
            ChannelTab.PLAYLISTS -> if (playlists.state.value.items.isEmpty()) playlists.load(Unit)
            ChannelTab.ABOUT -> Unit
        }
    }
}

class ChannelFragment : ScreenFragment(R.layout.fragment_channel) {
    private val vm by viewModels<ChannelViewModel>()
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) enableBell() else main.message(R.string.notifications_blocked)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentChannelBinding.bind(view)
        insets(b.header, b.list)
        val head = HeaderAdapter()
        val videos = ContentAdapter(false, { main.play(it) }, { main.actions.menu(it) })
        val lists = RowAdapter { go(R.id.collection, CollectionFragment.args(Collection.REMOTE_PLAYLIST, remote = it.id, title = it.title, provider = vm.provider)) }
        val status = StatusAdapter()
        b.list.stack(head, videos, lists, status)
        b.list.itemAnimator = null
        b.list.onNearEnd { if (vm.tab.value == ChannelTab.PLAYLISTS) vm.playlists.more() else if (vm.tab.value != ChannelTab.ABOUT) vm.videos.more() }
        b.back.setOnClickListener { back() }
        b.more.setOnClickListener {
            val ch = vm.channel.value
            Sheets.show(requireContext(), ch.name) {
                listOf(
                    Option(getString(R.string.hide_channel, ch.name), R.drawable.ic_block, destructive = true) {
                        viewLifecycleOwner.lifecycleScope.launch { library.block(ch.key, ch.name); back() }
                    },
                )
            }
        }
        combine(vm.channel, library.follow(vm.key), vm.tab, ::Triple).collectHere { (c, f, t) -> head.set(c, f, t) }
        // The name moves into the bar once the header has scrolled away.
        b.list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val gone = (rv.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).findFirstVisibleItemPosition() > 0
                b.title.text = if (gone) vm.channel.value.name else ""
            }
        })
        combine(vm.tab, vm.videos.state, vm.playlists.state, ::Triple).collectHere { (tab, v, p) ->
            videos.submitList(if (tab == ChannelTab.HOME || tab == ChannelTab.VIDEOS) v.items else emptyList())
            lists.submitList(if (tab == ChannelTab.PLAYLISTS) p.items.map {
                Row.Item(it.id, it.title, resources.getQuantityString(R.plurals.videos, it.count, it.count), art = it.thumb, showArt = true)
            } else emptyList())
            val empty = StatusAdapter.Status(icon = R.drawable.ic_film, title = R.string.nothing_here)
            when (tab) {
                ChannelTab.ABOUT -> status.status = null
                ChannelTab.PLAYLISTS -> status.show(p, empty, vm.playlists::retry)
                else -> status.show(v, empty, vm.videos::retry)
            }
        }
    }

    private fun enableBell() {
        viewLifecycleOwner.lifecycleScope.launch {
            library.setNotify(vm.key, true)
            app.settings.update { it.copy(updates = true) }
            main.message(R.string.bell_on, vm.channel.value.name)
        }
    }

    private inner class HeaderAdapter : RecyclerView.Adapter<Holder>() {
        private var channel = vm.channel.value
        private var follow: Follow? = null
        private var tab = ChannelTab.HOME

        fun set(c: Channel, f: Follow?, t: ChannelTab) { channel = c; follow = f; tab = t; notifyItemChanged(0, Unit) }

        override fun getItemCount() = 1
        override fun getItemViewType(position: Int) = R.layout.item_channel_header
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(viewType)).also { h ->
            ItemChannelHeaderBinding.bind(h.itemView).run {
                follow.setOnClickListener {
                    viewLifecycleOwner.lifecycleScope.launch { if (this@HeaderAdapter.follow == null) library.follow(channel) else library.unfollow(channel.key) }
                }
                bell.setOnClickListener {
                    val f = this@HeaderAdapter.follow ?: return@setOnClickListener
                    when {
                        f.notify -> viewLifecycleOwner.lifecycleScope.launch { library.setNotify(f.channelKey, false) }
                        UpdatesJob.canNotify(requireContext()) -> enableBell()
                        Build.VERSION.SDK_INT >= 33 -> askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                ChannelTab.entries.forEach { t ->
                    val v = ItemTopicBinding.inflate(layoutInflater, tabs, false)
                    v.label.setText(t.label)
                    v.root.setOnClickListener { vm.select(t) }
                    v.root.tag = t
                    tabs.addView(v.root, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, v.root.layoutParams.height))
                }
            }
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) = onBindViewHolder(holder, position)
        override fun onBindViewHolder(holder: Holder, position: Int) = ItemChannelHeaderBinding.bind(holder.itemView).run {
            // Its place is kept while the channel loads; channels without a banner close the gap, as on YouTube.
            banner.isVisible = channel.url.isEmpty() || channel.banner != null
            if (banner.tag != channel.banner) { banner.tag = channel.banner; banner.art(channel.banner) }
            avatar.avatar(channel.avatar, channel.name)
            name.text = channel.name
            meta.setTextOrGone(Format.channel(root.context, channel))
            follow.bindFollow(this@HeaderAdapter.follow != null, channel.name)
            bell.isVisible = this@HeaderAdapter.follow != null
            bell.isSelected = this@HeaderAdapter.follow?.notify == true
            about.isVisible = tab == ChannelTab.ABOUT
            about.text = channel.description.trim().ifEmpty { getString(R.string.no_description) } + "\n\n" + channel.url
            for (i in 0 until tabs.childCount) {
                val v = ItemTopicBinding.bind(tabs.getChildAt(i))
                val on = v.root.tag == tab
                v.root.isSelected = on
                v.indicator.isInvisible = !on
                v.label.setTextColor(root.context.getColor(if (on) R.color.label else R.color.label_tertiary))
            }
        }
    }

    companion object {
        fun args(provider: ProviderId, id: String, name: String) = bundleOf("provider" to provider.name, "id" to id, "name" to name)
    }
}
