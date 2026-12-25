package com.yvgroup.viewra.ui.shorts

import android.app.Application
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.FeedQuery
import com.yvgroup.viewra.core.model.Page
import com.yvgroup.viewra.core.model.Sort
import com.yvgroup.viewra.databinding.FragmentShortsBinding
import com.yvgroup.viewra.databinding.ItemShortBinding
import com.yvgroup.viewra.ui.common.Diff
import com.yvgroup.viewra.ui.common.Holder
import com.yvgroup.viewra.ui.common.Pager
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.art
import com.yvgroup.viewra.ui.common.avatar
import com.yvgroup.viewra.ui.common.inflate
import com.yvgroup.viewra.ui.common.message
import com.yvgroup.viewra.ui.player.CommentsSheet
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ShortsViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    var following = false
        private set
    var position = 0
    val pager = Pager<Boolean, ContentItem>(viewModelScope, { it.key }) { following, token ->
        if (following) Page(c.content.followedFeed(portraitOnly = true), null)
        else c.content.feed(FeedQuery(shortsOnly = true, sort = Sort.NEWEST), token)
    }

    init { pager.load(false) }
    fun select(f: Boolean) { if (f != following) { following = f; position = 0; pager.load(f) } }
}

/** One vertical page per short; a single player view moves to whichever page is current. */
@OptIn(UnstableApi::class)
class ShortsFragment : ScreenFragment(R.layout.fragment_shorts) {
    private val vm by viewModels<ShortsViewModel>()
    private var surface: PlayerView? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentShortsBinding.bind(view)
        insets(b.header)
        app.playback.close()
        val pages = ShortAdapter()
        b.pager.adapter = pages
        b.pager.offscreenPageLimit = 1
        surface = (layoutInflater.inflate(R.layout.view_texture_player, b.root, false) as PlayerView).apply {
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        b.add.setOnClickListener { main.showAdd() }
        b.following.setOnClickListener { vm.select(true); tabs(b) }
        b.forYou.setOnClickListener { vm.select(false); tabs(b) }
        b.statusRetry.setOnClickListener { vm.pager.retry() }
        tabs(b)

        b.pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                vm.position = position
                b.pager.post { start(b, pages, position) }
                if (position >= pages.itemCount - 3) vm.pager.more()
            }
        })
        vm.pager.state.collectHere { s ->
            b.progress.isVisible = s.loading && s.items.isEmpty()
            b.status.isVisible = !s.loading && s.items.isEmpty()
            b.statusRetry.isVisible = s.error != null
            b.statusText.setText(s.error?.message() ?: if (vm.following) R.string.shorts_following_empty else R.string.shorts_empty)
            pages.submitList(s.items) {
                if (s.items.isEmpty()) { app.playback.close(); return@submitList }
                if (b.pager.currentItem != vm.position) b.pager.setCurrentItem(vm.position, false)
                if (app.playback.state.value.item == null) b.pager.post { start(b, pages, vm.position) }
            }
        }
        app.playback.player.collectHere { surface?.player = it }
        app.playback.state.collectHere { s ->
            val h = holder(b, vm.position) ?: return@collectHere
            ItemShortBinding.bind(h.itemView).run {
                val mine = s.item?.key == pages.currentList.getOrNull(vm.position)?.key
                val started = mine && s.started && s.error == null
                poster.isVisible = !started
                paused.isVisible = mine && !s.playing && !s.loading && s.error == null
                loading.isVisible = mine && s.loading
                failed.isVisible = mine && s.error != null
                if (s.error != null) failedText.setText(s.error.message())
            }
        }
        main.bottomInset.collectHere { pages.bottom = it }
    }

    private fun tabs(b: FragmentShortsBinding) { b.following.isSelected = vm.following; b.forYou.isSelected = !vm.following }

    private fun holder(b: FragmentShortsBinding, position: Int) =
        (b.pager.getChildAt(0) as RecyclerView).findViewHolderForAdapterPosition(position)

    private fun start(b: FragmentShortsBinding, pages: ShortAdapter, position: Int) {
        if (view == null) return
        val item = pages.currentList.getOrNull(position) ?: return
        val h = holder(b, position) ?: return
        val box = ItemShortBinding.bind(h.itemView).video
        surface?.let { v -> if (v.parent !== box) { (v.parent as? ViewGroup)?.removeView(v); box.addView(v) } }
        if (app.playback.state.value.item?.key != item.key) app.playback.play(item, shorts = true)
    }

    override fun onDestroyView() {
        surface?.player = null
        surface = null
        if (app.playback.state.value.shorts) app.playback.close()
        super.onDestroyView()
    }

    private inner class ShortAdapter : ListAdapter<ContentItem, Holder>(Diff { it.key }) {
        private val jobs = HashMap<Holder, Job>()
        var bottom = 0
            set(value) { if (field != value) { field = value; notifyItemRangeChanged(0, itemCount, Unit) } }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(R.layout.item_short)).also { h ->
            fun item() = currentList.getOrNull(h.bindingAdapterPosition)
            ItemShortBinding.bind(h.itemView).run {
                root.setOnClickListener { app.playback.toggle() }
                failedRetry.setOnClickListener { app.playback.retry() }
                failedOpen.setOnClickListener { item()?.let(main.actions::openOfficial) }
                avatar.setOnClickListener { item()?.let(main::openChannel) }
                share.setOnClickListener { item()?.let(main.actions::share) }
                comment.setOnClickListener { item()?.let { i -> CommentsSheet.show(main, i) } }
                like.setOnClickListener { _ ->
                    val i = item() ?: return@setOnClickListener
                    viewLifecycleOwner.lifecycleScope.launch { library.react(i, true, library.reaction(i.key).first()) }
                }
            }
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
            if (payloads.isEmpty()) onBindViewHolder(holder, position)
            else ItemShortBinding.bind(holder.itemView).overlay.pad()
        }

        private fun View.pad() = updatePadding(bottom = this@ShortAdapter.bottom + (40 * resources.displayMetrics.density).toInt())

        override fun onBindViewHolder(holder: Holder, position: Int) = ItemShortBinding.bind(holder.itemView).run {
            val i = getItem(position)
            title.text = i.title
            creator.text = i.creatorName
            avatar.avatar(i.creatorAvatar, i.creatorName)
            poster.isVisible = true
            poster.art(i.thumbLarge ?: i.thumb)
            paused.isVisible = false
            loading.isVisible = false
            failed.isVisible = false
            overlay.pad()
            jobs.remove(holder)?.cancel()
            jobs[holder] = viewLifecycleOwner.lifecycleScope.launch { library.reaction(i.key).collect { like.isSelected = it?.liked == true } }
        }

        override fun onViewRecycled(holder: Holder) { jobs.remove(holder)?.cancel() }
    }
}
