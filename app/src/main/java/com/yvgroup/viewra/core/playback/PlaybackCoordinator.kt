package com.yvgroup.viewra.core.playback

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.yvgroup.viewra.core.data.HdrMode
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.SettingsRepository
import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.ContentDetails
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.PlaybackDescriptor
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.provider.ContentRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ExecutionException

enum class PlayError { OFFLINE, UNSUPPORTED, UNAVAILABLE, LOCAL_GONE, SERVICE, DENIED, BLOCKED }

data class PlayerState(
    val item: ContentItem? = null,
    val loading: Boolean = false,
    val playing: Boolean = false,
    val error: PlayError? = null,
    /** The current item has shown its first picture or sound; until then the screen shows that it is loading. */
    val started: Boolean = false,
    val ended: Boolean = false,
    val queue: List<ContentItem> = emptyList(),
    val index: Int = 0,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val shuffle: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val audioOnly: Boolean = false,
    val shorts: Boolean = false,
    /** Elapsed-realtime deadline, [SLEEP_AT_END], or 0 for off. */
    val sleepAt: Long = 0,
    val videoAspect: Float = 16f / 9f,
    /** What starts by itself in [nextIn] seconds; null when nothing is counting down. */
    val nextUp: ContentItem? = null,
    val nextIn: Int = 0,
) {
    companion object { const val SLEEP_AT_END = -1L }
}

data class TrackOption(val label: String, val selected: Boolean, val group: Tracks.Group?, val index: Int)

/**
 * The only owner of playback. There is one session and one decoder: starting anything here replaces
 * what was playing. Main thread only.
 */
@OptIn(UnstableApi::class)
class PlaybackCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val content: ContentRepository,
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    /** What a PlayerView should attach to; null while nothing is loaded. */
    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()

    /** Resolved items by id. The session looks them up here because URIs do not cross the controller boundary. */
    private val resolved = HashMap<String, MediaItem>()
    private val items = HashMap<String, ContentItem>()
    private val details = LruCache<String, ContentDetails>(16)

    private val detailsLock = Mutex()
    /** The last refusal, so the player and its page do not each ask again. Opening or retrying an item clears it. */
    private var failed: Pair<String, AppError>? = null
    /** Queue entries around the loaded ones. Each is resolved only when its turn is near: stream links expire, and
     *  asking for a whole playlist at once looks like a bot to the source. */
    private val behind = ArrayDeque<ContentItem>()
    private val ahead = ArrayDeque<ContentItem>()
    private var extending: Job? = null

    private var controller: MediaController? = null
    private var starting: Job? = null
    private var ticker: Job? = null
    private var sleep: Job? = null
    private var countdown: Job? = null
    /** Turned down for this item, so its end stays the end. */
    private var stopAfter: String? = null
    /** Played since the player was opened, so autoplay does not go back and forth between two videos. */
    private val played = LinkedHashSet<String>()
    private var metered = false
    private val connectivity = context.getSystemService<ConnectivityManager>()!!

    init {
        scope.launch { settings.state.drop(1).collect { applyLimits() } }
    }

    fun resolvedItem(mediaId: String): MediaItem? = resolved[mediaId]

    /** The player and its page ask at the same moment; the lock turns that into one request. */
    suspend fun detailsOf(item: ContentItem, again: Boolean = false): ContentDetails = detailsLock.withLock {
        failed?.takeIf { it.first == item.key && !again }?.let { throw it.second }
        details.get(item.key) ?: try {
            content.details(item).also { details.put(item.key, it) }
        } catch (e: AppError) {
            failed = item.key to e
            throw e
        }
    }

    // --- commands ------------------------------------------------------------------------------

    fun play(item: ContentItem, queue: List<ContentItem> = listOf(item), shorts: Boolean = false, fromStart: Boolean = false) {
        failed = null
        countdown?.cancel()
        stopAfter = null
        played += item.key
        starting?.cancel()
        extending?.cancel()
        controller?.run { saveProgress(); stop(); clearMediaItems() }
        cancelSleep()
        resolved.clear()
        items.clear()
        val index = queue.indexOfFirst { it.key == item.key }.coerceAtLeast(0)
        behind.clear(); behind += queue.take(index)
        ahead.clear(); ahead += queue.drop(index + 1)
        _state.update {
            PlayerState(item = item, loading = true, queue = queue, index = index, shorts = shorts,
                repeat = if (shorts) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF)
        }
        starting = scope.launch {
            val media = resolveOrFail(item) ?: return@launch
            val c = connect() ?: return@launch fail(PlayError.SERVICE)
            c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
                .clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build()
            applyLimits()
            c.repeatMode = _state.value.repeat
            c.shuffleModeEnabled = false
            c.playbackParameters = PlaybackParameters.DEFAULT
            c.setMediaItem(media, if (shorts || fromStart) 0 else library.resumePosition(item.key))
            c.prepare()
            c.play()
            extend()
        }
    }

    /** Keeps one playable neighbour loaded on each side; entries that cannot be played are skipped. */
    private fun extend() {
        extending?.cancel()
        extending = scope.launch {
            while (controller?.run { currentMediaItemIndex == mediaItemCount - 1 } == true) {
                val item = ahead.firstOrNull() ?: break
                val media = resolveQuietly(item)
                ahead.removeFirstOrNull()
                if (media != null) controller?.addMediaItem(media)
            }
            while (controller?.currentMediaItemIndex == 0) {
                val item = behind.lastOrNull() ?: break
                val media = resolveQuietly(item)
                behind.removeLastOrNull()
                if (media != null) controller?.addMediaItem(0, media)
            }
        }
    }

    fun playNext(item: ContentItem) = enqueue(item) { c, m -> c.addMediaItem(c.currentMediaItemIndex + 1, m) }
    fun addToQueue(item: ContentItem) {
        if (ahead.isEmpty()) return enqueue(item) { c, m -> c.addMediaItem(m) }
        if (ahead.any { it.key == item.key }) return
        ahead += item
        _state.update { it.copy(queue = it.queue + item) }
    }

    private fun enqueue(item: ContentItem, add: (MediaController, MediaItem) -> Unit) {
        val c = controller
        if (c == null || _state.value.item == null) return play(item)
        if (resolved.containsKey(item.key)) return
        scope.launch { resolveQuietly(item)?.let { add(c, it) } }
    }

    fun toggle() {
        val c = controller ?: return
        when {
            _state.value.error != null -> retry()
            c.isPlaying -> c.pause()
            c.playbackState == Player.STATE_ENDED -> { c.seekToDefaultPosition(); c.play() }
            else -> c.play()
        }
    }

    fun pause() { controller?.pause() }
    fun next() {
        val c = controller ?: return
        if (c.hasNextMediaItem() || ahead.isEmpty()) c.seekToNextMediaItem() else jumpTo(_state.value.index + 1)
    }
    fun previous() { controller?.seekToPrevious() }
    fun seekTo(ms: Long) { controller?.seekTo(ms) }
    fun seekBy(ms: Long) {
        val c = controller ?: return
        val end = if (c.duration == C.TIME_UNSET) Long.MAX_VALUE else c.duration
        c.seekTo((c.currentPosition + ms).coerceIn(0, end))
    }

    fun retry() {
        val s = _state.value
        val item = s.item ?: return
        details.remove(item.key)
        val at = controller?.currentPosition ?: 0
        play(item, s.queue.ifEmpty { listOf(item) }, s.shorts)
        if (at > 0) scope.launch { starting?.join(); controller?.seekTo(at) }
    }

    fun setSpeed(speed: Float) { controller?.run { playbackParameters = PlaybackParameters(speed, playbackParameters.pitch) } }
    fun setPitch(pitch: Float) { controller?.run { playbackParameters = PlaybackParameters(playbackParameters.speed, pitch) } }
    fun setRepeat(mode: Int) { controller?.repeatMode = mode }
    fun setShuffle(on: Boolean) {
        if (on) ahead.shuffle()
        controller?.shuffleModeEnabled = on
    }

    /** [index] counts the whole queue, as [PlayerState.queue] does. */
    fun jumpTo(index: Int) {
        val c = controller ?: return
        val loaded = index - behind.size
        if (loaded in 0 until c.mediaItemCount) { c.seekToDefaultPosition(loaded); c.play() }
        else _state.value.queue.let { q -> q.getOrNull(index)?.let { play(it, q) } }
    }

    fun removeAt(index: Int) {
        val c = controller ?: return
        val loaded = index - behind.size
        when {
            loaded == c.currentMediaItemIndex -> return
            loaded < 0 -> behind.removeAt(index)
            loaded < c.mediaItemCount -> return c.removeMediaItem(loaded) // its event updates the state
            else -> ahead.removeAt(loaded - c.mediaItemCount)
        }
        _state.update { s -> s.copy(queue = s.queue.filterIndexed { i, _ -> i != index }, index = if (index < s.index) s.index - 1 else s.index) }
    }

    /** Music Mode: the video track is switched off, so nothing is decoded or downloaded for it. */
    fun setAudioOnly(on: Boolean) {
        val c = controller ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, on).build()
        _state.update { it.copy(audioOnly = on) }
    }

    /** [minutes] 0 turns it off, -1 stops when the current item ends. */
    fun setSleepTimer(minutes: Int) {
        cancelSleep()
        when {
            minutes < 0 -> _state.update { it.copy(sleepAt = PlayerState.SLEEP_AT_END) }
            minutes > 0 -> {
                val ms = minutes * 60_000L
                _state.update { it.copy(sleepAt = android.os.SystemClock.elapsedRealtime() + ms) }
                sleep = scope.launch {
                    delay(ms)
                    controller?.pause()
                    _state.update { it.copy(sleepAt = 0) }
                }
            }
        }
        controller?.sendCustomCommandSafe(minutes < 0)
    }

    private fun MediaController.sendCustomCommandSafe(pauseAtEnd: Boolean) {
        sendCustomCommand(PlaybackService.PAUSE_AT_END, androidx.core.os.bundleOf(PlaybackService.ARG_ON to pauseAtEnd))
    }

    private fun cancelSleep() {
        sleep?.cancel()
        sleep = null
        if (_state.value.sleepAt != 0L) controller?.sendCustomCommandSafe(false)
        _state.update { it.copy(sleepAt = 0) }
    }

    /** Ends the session and frees the decoder, the service and its notification. */
    fun close() {
        countdown?.cancel()
        stopAfter = null
        played.clear()
        starting?.cancel()
        extending?.cancel()
        behind.clear()
        ahead.clear()
        cancelSleep()
        saveProgress()
        ticker?.cancel()
        _player.value = null
        _state.value = PlayerState()
        controller?.run {
            removeListener(listener)
            stop()
            clearMediaItems()
            release()
        }
        controller = null
        resolved.clear()
        items.clear()
        runCatching { connectivity.unregisterNetworkCallback(network) } // not registered yet: nothing to undo
    }

    // --- quality and subtitles -------------------------------------------------------------------

    /** Real renditions of the current stream that this device can decode, best first. */
    fun qualities(): List<TrackOption> {
        val c = controller ?: return emptyList()
        val pinned = c.trackSelectionParameters.overrides.values.any { it.type == C.TRACK_TYPE_VIDEO && it.trackIndices.size == 1 }
        val list = c.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) && hdrAllowed(g.getTrackFormat(it)) }.map { i ->
                val f = g.getTrackFormat(i)
                f to TrackOption(label(f), pinned && g.isTrackSelected(i), g, i)
            }
        }
        return list.sortedByDescending { it.first.height * 1000 + it.first.frameRate }.map { it.second }.distinctBy { it.label }
    }

    fun isAutoQuality() = qualities().none { it.selected }

    fun selectQuality(option: TrackOption?) {
        val c = controller ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).apply {
            if (option?.group != null) {
                // An explicit choice is allowed to exceed the automatic caps.
                clearVideoSizeConstraints()
                setMaxVideoFrameRate(Int.MAX_VALUE)
                setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
            }
        }.build()
        if (option == null) applyLimits()
    }

    fun subtitles(): List<TrackOption> = controller?.currentTracks?.groups.orEmpty().filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
            val f = g.getTrackFormat(i)
            TrackOption(f.label ?: f.language ?: "?", g.isTrackSelected(i), g, i)
        }
    }

    fun selectSubtitle(option: TrackOption?) {
        val c = controller ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, option == null)
            .apply { if (option?.group != null) setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index)) }
            .build()
    }

    private fun label(f: Format): String {
        val h = QualityPolicy.nominal(f.width, f.height)
        val fps = if (f.frameRate >= 48) f.frameRate.toInt().toString() else ""
        val name = when {
            h <= 0 -> "${f.bitrate / 1000} kbps"
            h >= 2160 -> "4K$fps"
            else -> "${h}p$fps"
        }
        return if (f.isHdr()) "$name HDR" else name
    }

    private fun Format.isHdr() = colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 || colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG

    private fun hdrAllowed(f: Format): Boolean {
        if (!f.isHdr()) return true
        val display = context.getSystemService<android.hardware.display.DisplayManager>()?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        return settings.state.value.hdr == HdrMode.AUTO && display?.isHdr == true
    }

    private fun applyLimits() {
        val c = controller ?: return
        val params = c.trackSelectionParameters
        if (params.overrides.values.any { it.type == C.TRACK_TYPE_VIDEO && it.trackIndices.size == 1 }) return
        val s = settings.state.value
        val (w, h) = QualityPolicy.box(QualityPolicy.maxHeight(s, metered, _state.value.shorts))
        c.trackSelectionParameters = params.buildUpon()
            .setMaxVideoSize(w, h)
            .setMaxVideoFrameRate(if (s.maxFps == 0) Int.MAX_VALUE else s.maxFps + 1)
            .build()
    }

    /** Keeps HDR renditions out of automatic selection when the display or the user says no. */
    private fun excludeHdr(tracks: Tracks) {
        val c = controller ?: return
        val g = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected } ?: return
        if (c.trackSelectionParameters.overrides.containsKey(g.mediaTrackGroup)) return
        val ok = (0 until g.length).filter { hdrAllowed(g.getTrackFormat(it)) }
        if (ok.size == g.length || ok.isEmpty()) return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, ok)).build()
    }

    // --- resolving -------------------------------------------------------------------------------

    private suspend fun resolveOrFail(item: ContentItem): MediaItem? = try {
        resolve(item)
    } catch (e: AppError) {
        fail(when (e) {
            is AppError.Offline -> PlayError.OFFLINE
            is AppError.Denied -> PlayError.DENIED
            is AppError.NotFound -> PlayError.UNAVAILABLE
            is AppError.RateLimited -> PlayError.BLOCKED
            else -> PlayError.SERVICE
        })
        null
    }

    private suspend fun resolveQuietly(item: ContentItem): MediaItem? = try { resolve(item) } catch (_: AppError) { null }

    private suspend fun resolve(item: ContentItem): MediaItem? {
        resolved[item.key]?.let { return it }
        val b = MediaItem.Builder().setMediaId(item.key).setMediaMetadata(
            MediaMetadata.Builder().setTitle(item.title).setArtist(item.creatorName.ifEmpty { null })
                .setArtworkUri((item.thumbLarge ?: item.thumb)?.toUri()).build(),
        )
        val offline = library.offlineEntry(item.key)?.let { File(Downloads.dir(context), it.fileName) }?.takeIf { it.exists() && it.length() > 0 }
        if (item.provider == ProviderId.LOCAL) {
            b.setUri(item.url.toUri())
        } else if (offline != null) {
            b.setUri(offline.toUri())
        } else {
            when (val p = detailsOf(item).playback) {
                is PlaybackDescriptor.Native -> {
                    val s = settings.state.value
                    val hls = p.hlsUrl
                    if (hls != null) {
                        b.setUri(hls).setMimeType(MimeTypes.APPLICATION_M3U8)
                    } else {
                        val cap = QualityPolicy.maxHeight(s, isMetered(), _state.value.shorts)
                        val f = QualityPolicy.pick(p.files, cap, s.maxFps) ?: throw AppError.NotFound()
                        b.setUri(f.url)
                    }
                    b.setSubtitleConfigurations(p.captions.map {
                        MediaItem.SubtitleConfiguration.Builder(it.url.toUri()).setMimeType(MimeTypes.TEXT_VTT)
                            .setLanguage(it.language).setLabel(it.label).build()
                    })
                }
                is PlaybackDescriptor.OfficialLink -> {
                    if (_state.value.item?.key == item.key) fail(PlayError.UNSUPPORTED)
                    return null
                }
                else -> {
                    if (_state.value.item?.key == item.key) fail(PlayError.UNAVAILABLE)
                    return null
                }
            }
        }
        items[item.key] = item
        return b.build().also { resolved[item.key] = it }
    }

    // --- session -----------------------------------------------------------------------------------

    private suspend fun connect(): MediaController? {
        controller?.takeIf { it.isConnected }?.let { return it }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val c = try {
            MediaController.Builder(context, token).buildAsync().await()
        } catch (_: ExecutionException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        c.addListener(listener)
        controller = c
        _player.value = c
        metered = isMetered()
        connectivity.registerDefaultNetworkCallback(network)
        return c
    }

    private fun fail(error: PlayError) {
        _state.update { it.copy(loading = false, playing = false, error = error) }
    }

    private fun isMetered() = connectivity.isActiveNetworkMetered

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
            val now = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            scope.launch { if (now != metered) { metered = now; applyLimits() } }
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (player.mediaItemCount == 0) return
            val queue = (0 until player.mediaItemCount).mapNotNull { items[player.getMediaItemAt(it).mediaId] }
            val current = player.currentMediaItem?.mediaId?.let(items::get)
            _state.update {
                it.copy(
                    item = current ?: it.item,
                    loading = it.error == null && (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE && player.playerError == null),
                    playing = player.isPlaying,
                    started = player.isPlaying || it.started && (current == null || current.key == it.item?.key),
                    ended = player.playbackState == Player.STATE_ENDED,
                    queue = if (queue.isEmpty()) it.queue else behind + queue + ahead,
                    index = behind.size + player.currentMediaItemIndex,
                    repeat = player.repeatMode,
                    shuffle = player.shuffleModeEnabled,
                    speed = player.playbackParameters.speed,
                    pitch = player.playbackParameters.pitch,
                    videoAspect = player.videoSize.let { v -> if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else it.videoAspect },
                )
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            ticker?.cancel()
            if (isPlaying) {
                _state.update { it.copy(error = null) }
                ticker = scope.launch { while (isActive) { delay(5_000); saveProgress() } }
            } else {
                saveProgress()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                mediaItem?.mediaId?.let { played += it }
                _state.update { it.copy(error = null) }
                selectQuality(null)
                extend()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancelSleep()
            // Paused by the user, the sleep timer, or another app taking the sound.
            if (!playWhenReady) stopCountdown()
        }

        override fun onTracksChanged(tracks: Tracks) = excludeHdr(tracks)

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) return stopCountdown() // replayed or moved back
            val s = _state.value
            if (s.sleepAt == PlayerState.SLEEP_AT_END) return cancelSleep()
            if (ahead.isNotEmpty() && s.repeat != Player.REPEAT_MODE_ONE) return next()
            val item = s.item ?: return
            if (settings.state.value.autoplayNext && !s.shorts && stopAfter != item.key && controller?.playWhenReady == true) countDown(item)
        }

        override fun onPlayerError(error: PlaybackException) = fail(when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> PlayError.OFFLINE
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlayError.LOCAL_GONE
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> PlayError.UNSUPPORTED
            // Local files report a missing SAF grant as an unspecified IO error.
            else -> if (_state.value.item?.provider == ProviderId.LOCAL) PlayError.LOCAL_GONE else PlayError.SERVICE
        })
    }

    /** The suggestion that plays by itself: the first one not played yet, or simply the first. */
    fun upNext(suggestions: List<ContentItem>): ContentItem? = Autoplay.pick(suggestions, _state.value.item?.key, played)

    private fun countDown(item: ContentItem) {
        if (item.provider == ProviderId.LOCAL) return
        countdown?.cancel()
        countdown = scope.launch {
            val next = upNext(content.related(item, details.get(item.key))) ?: return@launch
            for (left in Autoplay.SECONDS downTo 1) {
                _state.update { it.copy(nextUp = next, nextIn = left) }
                delay(1_000)
            }
            play(next)
        }
    }

    private fun stopCountdown() {
        countdown?.cancel()
        countdown = null
        if (_state.value.nextUp != null) _state.update { it.copy(nextUp = null, nextIn = 0) }
    }

    /** The user does not want anything to follow the current item by itself. */
    fun cancelNext() {
        stopAfter = _state.value.item?.key
        stopCountdown()
    }

    private fun saveProgress() {
        val c = controller ?: return
        val item = c.currentMediaItem?.mediaId?.let(items::get) ?: return
        val position = c.currentPosition
        val duration = c.duration.takeIf { it != C.TIME_UNSET } ?: (item.durationSec * 1000)
        if (position < 1_000 || c.isCurrentMediaItemLive) return
        scope.launch { library.recordProgress(item, position, duration) }
    }
}
