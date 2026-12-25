package com.yvgroup.viewra.ui.library

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ListAdapter
import com.yvgroup.viewra.R
import com.yvgroup.viewra.core.data.HistoryItem
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.databinding.FragmentListBinding
import com.yvgroup.viewra.ui.common.Diff
import com.yvgroup.viewra.ui.common.Format
import com.yvgroup.viewra.ui.common.Holder
import com.yvgroup.viewra.ui.common.Row
import com.yvgroup.viewra.ui.common.RowAdapter
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.StripAdapter
import com.yvgroup.viewra.ui.common.art
import com.yvgroup.viewra.ui.common.inflate
import com.yvgroup.viewra.ui.common.stack
import kotlinx.coroutines.flow.combine

class LibraryFragment : ScreenFragment(R.layout.fragment_list) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentListBinding.bind(view)
        insets(b.header, b.list)
        b.back.isVisible = false
        b.more.setImageResource(R.drawable.ic_gear)
        b.more.contentDescription = getString(R.string.settings)
        b.more.setOnClickListener { go(R.id.settings) }

        val title = RowAdapter { }.apply { submitList(listOf(Row.LargeTitle(getString(R.string.library)))) }
        val recentTitle = RowAdapter { }
        val recent = RecentAdapter({ main.play(it.item) }, { main.actions.menu(it.item) })
        val strip = StripAdapter(recent).apply { visible = false }
        val rows = RowAdapter { open(it) }
        b.list.stack(title, recentTitle, strip, rows)

        library.history(12).collectHere {
            recent.submitList(it)
            strip.visible = it.isNotEmpty()
            recentTitle.submitList(if (it.isEmpty()) emptyList() else listOf(Row.Section(getString(R.string.continue_watching))))
        }
        combine(library.playlists, library.liked, library.offline, ::Triple).collectHere { (playlists, liked, offline) ->
            rows.submitList(buildList {
                add(Row.Section(getString(R.string.collections)))
                add(Row.Item(HISTORY, getString(R.string.history), icon = R.drawable.ic_history))
                add(Row.Item(LIKED, getString(R.string.liked), icon = R.drawable.ic_like, value = liked.size.toString()))
                add(Row.Item(DOWNLOADS, getString(R.string.downloads), icon = R.drawable.ic_download, value = offline.size.toString()))
                add(Row.Section(getString(R.string.playlists)))
                playlists.forEach { p ->
                    val name = if (p.playlist.system == LibraryRepository.WATCH_LATER) getString(R.string.watch_later) else p.playlist.title
                    add(Row.Item("$PLAYLIST${p.playlist.id}", name, resources.getQuantityString(R.plurals.videos, p.count, p.count), art = p.cover, showArt = true))
                }
                add(Row.Item(NEW, getString(R.string.new_playlist), icon = R.drawable.ic_plus, chevron = false))
                add(Row.Section(getString(R.string.on_this_device)))
                add(Row.Item(VIDEO, getString(R.string.open_video_file), icon = R.drawable.ic_film, chevron = false))
                add(Row.Item(AUDIO, getString(R.string.open_audio_file), icon = R.drawable.ic_music, chevron = false))
            })
        }
    }

    private fun open(row: Row.Item) {
        when {
            row.id == HISTORY -> go(R.id.collection, CollectionFragment.args(Collection.HISTORY))
            row.id == LIKED -> go(R.id.collection, CollectionFragment.args(Collection.LIKED))
            row.id == DOWNLOADS -> go(R.id.collection, CollectionFragment.args(Collection.OFFLINE))
            row.id == NEW -> main.actions.newPlaylist()
            row.id == VIDEO -> main.pickFile(arrayOf("video/*"))
            row.id == AUDIO -> main.pickFile(arrayOf("audio/*"))
            row.id.startsWith(PLAYLIST) -> go(R.id.collection, CollectionFragment.args(Collection.PLAYLIST, id = row.id.removePrefix(PLAYLIST).toLong(), title = row.title))
        }
    }

    private class RecentAdapter(val onClick: (HistoryItem) -> Unit, val onMore: (HistoryItem) -> Unit) : ListAdapter<HistoryItem, Holder>(Diff { it.item.key }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(R.layout.item_recent)).also { h ->
            h.itemView.setOnClickListener { currentList.getOrNull(h.bindingAdapterPosition)?.let(onClick) }
            h.itemView.setOnLongClickListener { currentList.getOrNull(h.bindingAdapterPosition)?.let(onMore); true }
        }
        override fun onBindViewHolder(holder: Holder, position: Int) = com.yvgroup.viewra.databinding.ItemRecentBinding.bind(holder.itemView).run {
            val h = getItem(position)
            title.text = h.item.title
            art.art(h.item.thumb)
            art.badge = Format.duration(h.item.durationSec)
            art.watched = if (h.durationMs > 0) h.positionMs.toFloat() / h.durationMs else 0f
        }
    }

    private companion object {
        const val HISTORY = "history"
        const val LIKED = "liked"
        const val DOWNLOADS = "downloads"
        const val PLAYLIST = "playlist:"
        const val NEW = "new"
        const val VIDEO = "video"
        const val AUDIO = "audio"
    }
}
