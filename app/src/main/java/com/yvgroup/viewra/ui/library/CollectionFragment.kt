package com.yvgroup.viewra.ui.library

import android.app.Application
import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.isInvisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.Page
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.playback.Downloads
import com.yvgroup.viewra.databinding.FragmentListBinding
import com.yvgroup.viewra.ui.common.ContentAdapter
import com.yvgroup.viewra.ui.common.ListState
import com.yvgroup.viewra.ui.common.Option
import com.yvgroup.viewra.ui.common.Pager
import com.yvgroup.viewra.ui.common.Row
import com.yvgroup.viewra.ui.common.RowAdapter
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.Sheets
import com.yvgroup.viewra.ui.common.StatusAdapter
import com.yvgroup.viewra.ui.common.onNearEnd
import com.yvgroup.viewra.ui.common.stack
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class Collection(val title: Int, val empty: Int, val emptyDetail: Int) {
    HISTORY(R.string.history, R.string.history_empty, R.string.history_empty_detail),
    LIKED(R.string.liked, R.string.liked_empty, R.string.liked_empty_detail),
    OFFLINE(R.string.downloads, R.string.downloads_empty, R.string.downloads_empty_detail),
    PLAYLIST(R.string.playlists, R.string.playlist_empty, R.string.playlist_empty_detail),
    UPDATES(R.string.updates, R.string.updates_empty, R.string.updates_empty_detail),
    REMOTE_PLAYLIST(R.string.playlists, R.string.nothing_here, R.string.nothing_here_detail),
}

class CollectionViewModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    private val c = app.container
    val kind = Collection.valueOf(saved.get<String>("kind")!!)
    val id = saved.get<Long>("id") ?: 0
    val title = saved.get<String>("title")
    private val remote = saved.get<String>("remote").orEmpty()
    private val provider = saved.get<String>("provider")?.let(ProviderId::valueOf) ?: ProviderId.PEERTUBE

    /** Network-backed kinds. */
    val pager: Pager<Unit, ContentItem>? = when (kind) {
        Collection.UPDATES -> Pager(viewModelScope, { it.key }) { _, _ ->
            Page(c.content.followedFeed(), null).also { p ->
                p.items.groupBy { ContentItem.keyOf(it.provider, it.creatorId) }.forEach { (k, v) -> c.library.markSeen(k, v.maxOf { it.publishedAt }) }
            }
        }
        Collection.REMOTE_PLAYLIST -> Pager(viewModelScope, { it.key }) { _, t -> c.content.of(provider).playlistVideos(remote, t) }
        else -> null
    }

    init { pager?.load(Unit) }

    /** key to watched fraction, for the progress bars in history. */
    val progress = HashMap<String, Float>()
    val notes = HashMap<String, String>()

    fun local(): Flow<List<ContentItem>> = when (kind) {
        Collection.HISTORY -> c.library.history(1_000).map { list ->
            list.map { h -> if (h.durationMs > 0) progress[h.item.key] = h.positionMs.toFloat() / h.durationMs; h.item }
        }
        Collection.LIKED -> c.library.liked
        Collection.OFFLINE -> c.library.offline.map { list -> list.map { it.item } }
        Collection.PLAYLIST -> c.library.playlistItems(id)
        else -> error("$kind is remote")
    }
}

class CollectionFragment : ScreenFragment(R.layout.fragment_list) {
    private val vm by viewModels<CollectionViewModel>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentListBinding.bind(view)
        insets(b.header, b.list)
        b.back.setOnClickListener { back() }
        b.title.text = vm.title ?: getString(vm.kind.title)
        b.more.isInvisible = vm.kind in setOf(Collection.LIKED, Collection.UPDATES, Collection.REMOTE_PLAYLIST, Collection.OFFLINE)

        lateinit var adapter: ContentAdapter
        val ordered = vm.kind == Collection.PLAYLIST || vm.kind == Collection.REMOTE_PLAYLIST
        adapter = ContentAdapter(false, { main.play(it, if (ordered) adapter.currentList else listOf(it)) }, { menu(it, adapter) },
            progress = { vm.progress[it.key] ?: 0f }, note = { vm.notes[it.key] })
        val playAll = RowAdapter { adapter.currentList.firstOrNull()?.let { first -> main.play(first, adapter.currentList) } }
        val status = StatusAdapter()
        b.list.stack(playAll, adapter, status)

        fun show(s: ListState<ContentItem>) {
            adapter.submitList(s.items)
            playAll.submitList(if (ordered && s.items.size > 1) listOf(Row.Item("all", getString(R.string.play_all), icon = R.drawable.ic_play, chevron = false)) else emptyList())
            status.show(s, StatusAdapter.Status(icon = R.drawable.ic_library, title = vm.kind.empty, message = vm.kind.emptyDetail)) { vm.pager?.retry() }
        }
        val pager = vm.pager
        if (pager != null) {
            b.list.onNearEnd { pager.more() }
            pager.state.collectHere(::show)
        } else {
            vm.local().collectHere { show(ListState(it, end = true)) }
        }
        when (vm.kind) {
            Collection.PLAYLIST -> {
                library.playlist(vm.id).collectHere { p ->
                    if (p == null) return@collectHere back()
                    val watchLater = p.system != null
                    b.title.text = if (watchLater) getString(R.string.watch_later) else p.title
                    b.more.isInvisible = watchLater
                }
                b.more.setOnClickListener { playlistMenu(b.title.text.toString()) }
                dragToReorder(adapter).attachToRecyclerView(b.list)
            }
            Collection.HISTORY -> b.more.setOnClickListener {
                Sheets.show(requireContext(), getString(R.string.history)) {
                    listOf(Option(getString(R.string.clear_history), R.drawable.ic_trash, destructive = true) {
                        Sheets.confirm(requireContext(), R.string.clear_history, R.string.clear_history_detail, R.string.clear) { launchHere { library.clearHistory() } }
                    })
                }
            }
            Collection.OFFLINE -> watchDownloads(adapter)
            else -> Unit
        }
    }

    private fun launchHere(block: suspend () -> Unit) { viewLifecycleOwner.lifecycleScope.launch { block() } }

    private fun menu(item: ContentItem, adapter: ContentAdapter) {
        val extra = when (vm.kind) {
            Collection.PLAYLIST -> {
                val keys = adapter.currentList.map { it.key }
                val at = keys.indexOf(item.key)
                buildList {
                    // The same reordering as dragging, for people who cannot drag.
                    if (at > 0) add(Option(getString(R.string.move_up), R.drawable.ic_up) { launchHere { library.reorder(vm.id, keys.moved(at, at - 1)) } })
                    add(Option(getString(R.string.remove_from_playlist), R.drawable.ic_trash, destructive = true) { launchHere { library.removeFromPlaylist(vm.id, item.key) } })
                }
            }
            Collection.HISTORY -> listOf(
                Option(getString(R.string.play_from_start), R.drawable.ic_repeat) { main.play(item, fromStart = true) },
                Option(getString(R.string.remove_from_history), R.drawable.ic_trash, destructive = true) { launchHere { library.deleteHistory(item.key) } },
            )
            Collection.OFFLINE -> listOf(Option(getString(R.string.delete_download), R.drawable.ic_trash, destructive = true) { launchHere { app.downloads.remove(item.key) } })
            else -> emptyList()
        }
        main.actions.menu(item, extra)
    }

    private fun playlistMenu(name: String) {
        Sheets.show(requireContext(), name) {
            listOf(
                Option(getString(R.string.rename), R.drawable.ic_edit) {
                    Sheets.input(requireContext(), R.string.rename, R.string.playlist_name, name) { launchHere { library.renamePlaylist(vm.id, it) } }
                },
                Option(getString(R.string.delete_playlist), R.drawable.ic_trash, destructive = true) {
                    Sheets.confirm(requireContext(), R.string.delete_playlist, R.string.delete_playlist_detail, R.string.delete) { launchHere { library.deletePlaylist(vm.id) } }
                },
            )
        }
    }

    private fun dragToReorder(adapter: ContentAdapter) = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        private var order: List<ContentItem>? = null
        override fun isLongPressDragEnabled() = true
        override fun getDragDirs(rv: RecyclerView, vh: RecyclerView.ViewHolder) =
            if (vh.bindingAdapter === adapter) super.getDragDirs(rv, vh) else 0
        override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
            if (b.bindingAdapter !== adapter) return false
            val list = (order ?: adapter.currentList).moved(a.bindingAdapterPosition, b.bindingAdapterPosition)
            order = list
            adapter.submitList(list)
            return true
        }
        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit
        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            order?.let { list -> launchHere { library.reorder(vm.id, list.map { it.key }) } }
            order = null
        }
    })

    /** Polls only while this screen is visible and something is still downloading. */
    private fun watchDownloads(adapter: ContentAdapter) {
        viewLifecycleOwner.lifecycleScope.launch {
            library.offline.collectLatest { list ->
                do {
                    var active = false
                    list.forEach { o ->
                        val p = app.downloads.progress(o.downloadId)
                        if (p.status == Downloads.Status.RUNNING || p.status == Downloads.Status.WAITING) active = true
                        val note = when (p.status) {
                            Downloads.Status.DONE -> getString(R.string.downloaded, o.height)
                            Downloads.Status.RUNNING -> getString(R.string.downloading, p.percent)
                            Downloads.Status.WAITING -> getString(R.string.download_waiting)
                            Downloads.Status.FAILED -> getString(R.string.download_failed)
                        }
                        if (vm.notes.put(o.item.key, note) != note) {
                            val at = adapter.currentList.indexOfFirst { it.key == o.item.key }
                            if (at >= 0) adapter.notifyItemChanged(at)
                        }
                    }
                    delay(1_000)
                } while (active)
            }
        }
    }

    companion object {
        fun args(kind: Collection, id: Long = 0, title: String? = null, remote: String? = null, provider: ProviderId = ProviderId.PEERTUBE) =
            bundleOf("kind" to kind.name, "id" to id, "title" to title, "remote" to remote, "provider" to provider.name)

        fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }
    }
}
