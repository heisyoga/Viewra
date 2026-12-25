package com.yvgroup.viewra.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.yvgroup.viewra.MainActivity
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.net.Link
import com.yvgroup.viewra.core.playback.QualityPolicy
import com.yvgroup.viewra.core.provider.PeerTubeProvider
import com.yvgroup.viewra.core.provider.channelKey
import com.yvgroup.viewra.ui.common.Option
import com.yvgroup.viewra.ui.common.Sheets
import com.yvgroup.viewra.ui.common.message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What can be done with an item, shared by every list and the player. */
class ItemActions(private val activity: MainActivity) {
    private val app get() = activity.container
    private val library get() = app.library

    fun menu(item: ContentItem, extra: List<Option> = emptyList()) {
        Sheets.show(activity, item.title) {
            buildList {
                if (item.provider != ProviderId.YOUTUBE) {
                    add(Option(str(R.string.play_next), R.drawable.ic_next) { app.playback.playNext(item); activity.message(R.string.added_next) })
                    add(Option(str(R.string.add_to_queue), R.drawable.ic_queue) { app.playback.addToQueue(item); activity.message(R.string.added_queue) })
                }
                add(Option(str(R.string.add_to_playlist), R.drawable.ic_playlist_add) { saveTo(item) })
                if (item.provider == ProviderId.PEERTUBE && !item.live) add(Option(str(R.string.download), R.drawable.ic_download) { download(item) })
                if (item.provider != ProviderId.LOCAL) {
                    add(Option(str(R.string.share), R.drawable.ic_share) { share(item) })
                    add(Option(str(R.string.open_official), R.drawable.ic_open) { browse(item.url) })
                    if (item.creatorId.isNotEmpty()) {
                        add(Option(str(R.string.open_channel), R.drawable.ic_channels) { activity.openChannel(item) })
                        add(Option(activity.getString(R.string.hide_channel, item.creatorName), R.drawable.ic_block) { hide(item) })
                    }
                    // Reports go to the people who moderate the source, not to a form that leads nowhere.
                    add(Option(str(R.string.report), R.drawable.ic_flag, detail = str(R.string.report_detail)) { browse(item.url) })
                }
                addAll(extra)
            }
        }
    }

    private fun hide(item: ContentItem) {
        activity.lifecycleScope.launch {
            library.block(item.channelKey, item.creatorName)
            activity.message(R.string.channel_hidden, item.creatorName, action = R.string.undo) {
                activity.lifecycleScope.launch { library.unblock(item.channelKey) }
            }
        }
    }

    fun saveTo(item: ContentItem) {
        activity.lifecycleScope.launch {
            library.ensureWatchLater(str(R.string.watch_later))
            val lists = library.playlists.first()
            val inside = library.playlistsWith(item.key)
            Sheets.show(activity, str(R.string.add_to_playlist)) {
                lists.map { p ->
                    val title = if (p.playlist.system != null) str(R.string.watch_later) else p.playlist.title
                    val has = p.playlist.id in inside
                    Option(title, if (p.playlist.system != null) R.drawable.ic_clock else R.drawable.ic_queue, selected = has) {
                        activity.lifecycleScope.launch {
                            if (has) {
                                library.removeFromPlaylist(p.playlist.id, item.key)
                                activity.message(R.string.removed_from, title)
                            } else {
                                val added = library.addToPlaylist(p.playlist.id, item)
                                activity.message(if (added) R.string.saved_to else R.string.already_in, title)
                            }
                        }
                    }
                } + Option(str(R.string.new_playlist), R.drawable.ic_plus) { newPlaylist(item) }
            }
        }
    }

    fun newPlaylist(item: ContentItem? = null) = Sheets.input(activity, R.string.new_playlist, R.string.playlist_name) { name ->
        activity.lifecycleScope.launch {
            val id = library.createPlaylist(name) ?: return@launch
            if (item != null) library.addToPlaylist(id, item)
            activity.message(if (item != null) R.string.saved_to else R.string.playlist_created, name.trim())
        }
    }

    fun download(item: ContentItem) {
        activity.lifecycleScope.launch {
            val files = try {
                app.playback.detailsOf(item).downloads
            } catch (e: AppError) {
                return@launch activity.message(e.message())
            }
            if (files.isEmpty()) return@launch activity.message(R.string.download_not_allowed)
            val cap = QualityPolicy.maxHeight(app.settings.state.value, metered = false, shorts = false)
            val suggested = QualityPolicy.pick(files, cap, 0)
            Sheets.show(activity, str(R.string.download)) {
                files.distinctBy { it.height }.sortedByDescending { it.height }.map { f ->
                    Option("${f.height}p", R.drawable.ic_download, detail = android.text.format.Formatter.formatShortFileSize(activity, f.sizeBytes),
                        selected = f == suggested) {
                        activity.lifecycleScope.launch { app.downloads.start(item, f); activity.message(R.string.download_started) }
                    }
                }
            }
        }
    }

    fun share(item: ContentItem) {
        if (item.provider == ProviderId.LOCAL) return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.url).putExtra(Intent.EXTRA_SUBJECT, item.title)
        activity.startActivity(Intent.createChooser(send, null))
    }

    fun browse(url: String) {
        if (!url.startsWith("https://")) return
        try {
            CustomTabsIntent.Builder().setShareState(CustomTabsIntent.SHARE_STATE_ON).build().launchUrl(activity, url.toUri())
        } catch (_: ActivityNotFoundException) {
            activity.message(R.string.no_browser)
        }
    }

    /** The grant is persisted so the file still opens from history and playlists after a restart. */
    suspend fun openLocal(uri: Uri) {
        try {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some pickers grant one-time access only; it still plays now.
        }
        val item = withContext(Dispatchers.IO) { describe(uri) }
        activity.play(item)
    }

    private fun describe(uri: Uri): ContentItem {
        val name = activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: str(R.string.local_file)
        val type = activity.contentResolver.getType(uri).orEmpty()
        val meta = MediaMetadataRetriever()
        try {
            meta.setDataSource(activity, uri)
            val ms = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            return local(uri, name, type, ms, meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
        } catch (_: RuntimeException) {
            return local(uri, name, type, 0, null) // unreadable tags: the player reports real playback problems
        } finally {
            meta.release()
        }
    }

    private fun local(uri: Uri, name: String, type: String, ms: Long, artist: String?) = ContentItem(
        key = ContentItem.keyOf(ProviderId.LOCAL, uri.toString()), provider = ProviderId.LOCAL, externalId = uri.toString(),
        title = name.substringBeforeLast('.'), creatorName = artist ?: str(R.string.on_this_device), durationSec = ms / 1000,
        url = uri.toString(), audioOnly = type.startsWith("audio/"),
    )

    /** Links may point at any PeerTube server, so ask before contacting one the user has not chosen. */
    fun openRemote(link: Link.Video) {
        val load = {
            activity.lifecycleScope.launch {
                try {
                    activity.play(app.content.of(ProviderId.PEERTUBE).details("${link.host}/${link.id}").item)
                } catch (e: AppError) {
                    activity.message(e.message())
                }
            }
        }
        if (link.host == app.settings.state.value.instance || link.host in PeerTubeProvider.PRESETS) load()
        else com.google.android.material.dialog.MaterialAlertDialogBuilder(activity).setTitle(R.string.open_link)
            .setMessage(activity.getString(R.string.link_new_host, link.host))
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.open) { _, _ -> load() }.show()
    }

    private fun str(id: Int) = activity.getString(id)
}
