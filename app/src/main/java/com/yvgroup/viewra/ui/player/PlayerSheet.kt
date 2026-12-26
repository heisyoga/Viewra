package com.yvgroup.viewra.ui.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.RecyclerView
import com.yvgroup.viewra.MainActivity
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.data.Follow
import com.yvgroup.viewra.core.data.Reaction
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentDetails
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.playback.PlayError
import com.yvgroup.viewra.core.playback.PlayerState
import com.yvgroup.viewra.core.provider.channelKey
import com.yvgroup.viewra.databinding.ItemEndCardBinding
import com.yvgroup.viewra.databinding.ItemPlayerHeaderBinding
import com.yvgroup.viewra.databinding.ViewPlayerBinding
import com.yvgroup.viewra.ui.common.ContentAdapter
import com.yvgroup.viewra.ui.common.Format
import com.yvgroup.viewra.ui.common.Holder
import com.yvgroup.viewra.ui.common.Option
import com.yvgroup.viewra.ui.common.Sheets
import com.yvgroup.viewra.ui.common.art
import com.yvgroup.viewra.ui.common.avatar
import com.yvgroup.viewra.ui.common.bindFollow
import com.yvgroup.viewra.ui.common.inflate
import com.yvgroup.viewra.ui.common.message
import com.yvgroup.viewra.ui.common.stack
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Full player: video, gestures, controls and the detail panel below. Playback itself lives in the coordinator. */
@OptIn(UnstableApi::class)
class PlayerSheet(private val activity: MainActivity, private val b: ViewPlayerBinding) {
    private val playback = activity.container.playback
    private val library get() = activity.container.library
    private val settings get() = activity.container.settings.state.value
    private val header = HeaderAdapter()
    private val related = ContentAdapter(false, { activity.play(it) }, { activity.actions.menu(it) })

    var expanded = false
        private set
    private var fullscreen = false
    private var forcedFullscreen = false
    private var locked = false
    private var inPip = false
    private var hideJob: Job? = null
    private var hintJob: Job? = null
    private var shownKey: String? = null
    private var slowJob: Job? = null
    /** The item whose suggestions were closed; they stay closed until something else plays. */
    private var endClosed: String? = null
    private var endCards: List<String> = emptyList()
    private var barsTop = 0
    private var seeking = false

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                locked -> showUnlock()
                fullscreen -> setFullscreen(false)
                else -> collapse()
            }
        }
    }

    init {
        activity.onBackPressedDispatcher.addCallback(activity, back)
        b.root.handle = b.videoBox
        b.root.onCollapsed = { onCollapsed() }
        b.playerList.stack(header, related)
        b.playerList.itemAnimator = null
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, i ->
            val bars = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            barsTop = bars.top
            b.playerList.updatePadding(bottom = bars.bottom + 24)
            applyLayout()
            i
        }
        wireControls()
        wireGestures()
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { playback.state.collect(::render) }
                launch { playback.player.collect { attach() } }
                launch { while (isActive) { renderPosition(); delay(500) } }
            }
        }
    }

    // --- open, close, layout ---------------------------------------------------------------------

    fun expand() {
        if (expanded) return
        expanded = true
        back.isEnabled = true
        val fresh = !b.root.isVisible
        b.root.isVisible = true
        if (fresh) b.root.translationY = activity.window.decorView.height.toFloat()
        applyLayout()
        attach()
        b.root.settle(true)
        showControls()
        activity.updatePip()
    }

    fun collapse() {
        if (!expanded) return
        if (fullscreen) setFullscreen(false)
        b.root.settle(false)
    }

    private fun onCollapsed() {
        expanded = false
        back.isEnabled = false
        b.root.isVisible = false
        b.playerView.player = null // no surface, so the decoder has nothing to render while minimised
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity.updatePip()
    }

    private fun attach() {
        if (!expanded || playback.state.value.shorts) { b.playerView.player = null; return }
        b.playerView.player = playback.player.value
    }

    fun onConfiguration() {
        val phone = activity.resources.configuration.smallestScreenWidthDp < 600
        val landscape = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (expanded && phone && !inPip) {
            if (landscape && !fullscreen) setFullscreen(true, rotate = false)
            else if (!landscape && fullscreen && !forcedFullscreen) setFullscreen(false, rotate = false)
        }
        b.root.post { applyLayout() }
    }

    private fun setFullscreen(on: Boolean, rotate: Boolean = true) {
        fullscreen = on
        val wide = playback.state.value.videoAspect > 1f
        forcedFullscreen = on && rotate && !wide
        val phone = activity.resources.configuration.smallestScreenWidthDp < 600
        if (rotate && phone) activity.requestedOrientation = when {
            on && wide -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            on -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        WindowCompat.getInsetsController(activity.window, b.root).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        b.fullscreen.setImageResource(if (on) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen)
        b.fullscreen.contentDescription = activity.getString(if (on) R.string.exit_fullscreen else R.string.fullscreen)
        b.root.dragEnabled = !on
        b.root.keepScreenOn = on
        if (!on) setBrightness(-1f)
        applyLayout()
    }

    private fun applyLayout() {
        val full = fullscreen || inPip
        b.playerList.isVisible = !full
        b.fullTitle.isInvisible = !full
        val side = if (fullscreen) (24 * activity.resources.displayMetrics.density).toInt() else 0
        // As in the design, video runs edge to edge under the status bar; only the controls avoid it.
        b.controlsTop.updatePadding(top = if (full) 8 else barsTop, left = 16 + side, right = 16 + side)
        b.controlsBottom.updatePadding(left = side, right = side, bottom = if (fullscreen) 24 else 0)
        (16 * activity.resources.displayMetrics.density).toInt().let { b.endBox.updatePadding(left = it + side, right = it + side) }
        val width = activity.window.decorView.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val screen = activity.window.decorView.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        val aspect = playback.state.value.videoAspect.coerceIn(0.5f, 16f / 9f)
        val h = if (full) ViewGroup.LayoutParams.MATCH_PARENT else minOf((width / aspect).toInt(), screen * 55 / 100) + barsTop
        if (b.videoBox.layoutParams.height != h) b.videoBox.updateLayoutParams { height = h }
        val pad = if (full) 0 else barsTop
        b.playerView.setPadding(0, pad, 0, 0)
        b.poster.setPadding(0, pad, 0, 0)
    }

    fun onPip(on: Boolean) {
        inPip = on
        b.controls.isVisible = false
        b.thinProgress.isVisible = !on
        b.unlock.isVisible = !on && locked
        applyLayout()
        renderEnd()
    }

    // --- rendering -------------------------------------------------------------------------------

    private var aspect = 0f

    private fun render(s: PlayerState) {
        val item = s.item
        if (item == null || s.shorts) {
            shownKey = null
            if (b.root.isVisible) { if (fullscreen) setFullscreen(false); b.root.settle(false, animate = expanded) }
            return
        }
        if (item.key != shownKey) {
            shownKey = item.key
            endClosed = null
            b.fullTitle.text = item.title
            b.poster.art(item.thumbLarge ?: item.thumb)
            header.bind(item)
            b.playerList.scrollToPosition(0)
        }
        if (s.videoAspect != aspect) { aspect = s.videoAspect; applyLayout() }
        val noPicture = item.audioOnly || s.audioOnly
        b.poster.isVisible = noPicture || !s.started
        if (noPicture && item.thumb == null) b.poster.setImageResource(R.drawable.ic_music)
        val opening = s.loading && !s.started && s.error == null
        b.buffering.isVisible = s.loading && s.error == null
        b.loadingShade.isVisible = opening
        b.loadingText.isVisible = opening
        b.controlsBottom.isInvisible = opening
        if (!opening) { slowJob?.cancel(); slowJob = null }
        else if (slowJob == null) {
            b.loadingText.setText(R.string.loading_video)
            slowJob = activity.lifecycleScope.launch { delay(8_000); b.loadingText.setText(R.string.loading_slow) }
        }
        b.transport.isInvisible = s.loading || s.error != null
        b.play.setImageResource(if (s.playing) R.drawable.ic_pause else R.drawable.ic_play)
        b.play.contentDescription = activity.getString(if (s.playing) R.string.pause else R.string.play)
        b.next.isEnabled = s.index < s.queue.lastIndex || s.repeat == Player.REPEAT_MODE_ALL || s.shuffle && s.queue.size > 1
        b.next.alpha = if (b.next.isEnabled) 1f else 0.4f
        b.captions.isVisible = playback.subtitles().isNotEmpty()
        b.errorBox.isVisible = s.error != null
        if (s.error != null) {
            b.errorText.setText(s.error.message())
            b.errorRetry.setText(if (s.error == PlayError.LOCAL_GONE) R.string.choose_again else R.string.retry)
            b.errorOpen.isVisible = item.provider == ProviderId.YOUTUBE
        }
        if (!expanded) return
        b.root.keepScreenOn = s.playing || fullscreen
        if (s.playing) scheduleHide()
        else if (s.ended && endClosed != item.key && endItems(s).isNotEmpty()) { if (!wasEnded) b.controls.isVisible = false }
        else if (s.error == null && !locked && !inPip) { hideJob?.cancel(); b.controls.isVisible = true }
        wasEnded = s.ended
        renderEnd()
    }

    private var wasEnded = false

    // --- suggestions at the end ------------------------------------------------------------------

    private fun queued(s: PlayerState) = s.queue.getOrNull(s.index + 1)?.takeIf { s.repeat != Player.REPEAT_MODE_ONE }

    /** What plays next by itself comes first, so the cards never promise something else. */
    private fun endItems(s: PlayerState): List<ContentItem> {
        val queue = s.queue.mapTo(HashSet()) { it.key }
        val rest = related.currentList.filter { it.key !in queue && !it.live }
        return (listOfNotNull(queued(s) ?: s.nextUp ?: playback.upNext(rest)) + rest).distinctBy { it.key }.take(if (fullscreen && b.root.width > b.root.height) 4 else 2)
    }

    /** Shown over the last seconds and after the end, whenever the controls are not in the way. */
    private fun renderEnd() {
        val s = playback.state.value
        val p = playback.player.value
        val item = s.item
        val duration = p?.duration?.takeIf { it != C.TIME_UNSET } ?: 0
        val left = duration - (p?.currentPosition ?: 0)
        val due = item != null && item.key != endClosed && s.error == null && s.started && !s.shorts && p?.isCurrentMediaItemLive == false &&
            EndScreen.due(left, duration, s.ended) && expanded && !inPip && !locked && !seeking && !b.controls.isVisible
        val items = if (due) endItems(s) else emptyList()
        b.endBox.isVisible = items.isNotEmpty()
        if (items.isEmpty()) return
        b.endReplay.isVisible = s.ended
        b.endCancel.isVisible = s.nextUp != null
        // A queue goes on at once; a suggestion waits until the video is over and counts down there.
        val automatic = !s.ended && s.sleepAt != PlayerState.SLEEP_AT_END && queued(s) != null
        b.endTitle.text = when {
            s.nextUp != null -> str(R.string.next_in, s.nextIn)
            automatic -> str(R.string.next_in, (left / 1000f / s.speed).toInt() + 1)
            else -> str(R.string.watch_next)
        }
        val keys = items.map { it.key }
        if (keys == endCards && b.endCards.childCount == items.size) return
        endCards = keys
        b.endCards.removeAllViews()
        items.forEachIndexed { n, i ->
            val card = ItemEndCardBinding.inflate(activity.layoutInflater, b.endCards, false)
            card.art.art(i.thumb)
            card.art.badge = Format.duration(i.durationSec)
            card.title.text = i.title
            card.root.contentDescription = i.title
            card.root.setOnClickListener {
                val now = playback.state.value
                if (n == 0 && queued(now)?.key == i.key) playback.next() else activity.play(i)
            }
            if (n == items.lastIndex) card.root.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginEnd = 0 }
            b.endCards.addView(card.root)
        }
    }

    private fun renderPosition() {
        val p = playback.player.value ?: return
        if (!expanded) return
        renderEnd()
        val live = p.isCurrentMediaItemLive
        val d = if (p.duration == C.TIME_UNSET) 0 else p.duration
        b.position.text = if (live) activity.getString(R.string.live) else clock(p.currentPosition)
        b.duration.text = if (live) "" else clock(d)
        if (seeking) return
        val at = if (d > 0) (p.currentPosition * 1000 / d).toInt() else 0
        b.seek.isEnabled = d > 0
        b.seek.progress = at
        b.seek.secondaryProgress = p.bufferedPercentage * 10
        b.thinProgress.progress = at
        ViewCompat.setStateDescription(b.seek, "${b.position.text} / ${b.duration.text}")
    }

    private fun clock(ms: Long) = Format.duration(ms / 1000) ?: "0:00"

    private fun showControls() {
        if (locked) return showUnlock()
        if (inPip) return
        b.controls.isVisible = true
        b.thinProgress.isVisible = false
        renderEnd()
        scheduleHide()
    }

    private fun scheduleHide() {
        hideJob?.cancel()
        hideJob = activity.lifecycleScope.launch {
            // Screen readers need the controls to stay.
            if (activity.getSystemService<android.view.accessibility.AccessibilityManager>()?.isTouchExplorationEnabled == true) return@launch
            delay(3_000)
            if (!seeking && playback.state.value.playing) { b.controls.isVisible = false; b.thinProgress.isVisible = !inPip; renderEnd() }
        }
    }

    private fun showUnlock() {
        b.unlock.isVisible = true
        hideJob?.cancel()
        hideJob = activity.lifecycleScope.launch { delay(3_000); b.unlock.isVisible = false }
    }

    private fun hint(text: String) {
        b.hint.text = text
        b.hint.isVisible = true
        hintJob?.cancel()
        hintJob = activity.lifecycleScope.launch { delay(700); b.hint.isVisible = false }
    }

    // --- input -----------------------------------------------------------------------------------

    private fun wireControls() = b.run {
        collapse.setOnClickListener { this@PlayerSheet.collapse() }
        gear.setOnClickListener { showSettings() }
        captions.setOnClickListener { chooseSubtitles() }
        play.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); playback.toggle() }
        previous.setOnClickListener { playback.previous() }
        next.setOnClickListener { playback.next() }
        fullscreen.setOnClickListener { setFullscreen(!this@PlayerSheet.fullscreen) }
        unlock.setOnClickListener { locked = false; unlock.isVisible = false; root.dragEnabled = !this@PlayerSheet.fullscreen; showControls() }
        errorRetry.setOnClickListener {
            if (playback.state.value.error == PlayError.LOCAL_GONE) activity.pickFile(arrayOf("video/*", "audio/*")) else playback.retry()
        }
        endReplay.setOnClickListener { playback.toggle() }
        endCancel.setOnClickListener { playback.cancelNext() }
        endClose.setOnClickListener {
            playback.cancelNext()
            endClosed = playback.state.value.item?.key
            if (playback.state.value.ended) showControls() else renderEnd()
        }
        errorOpen.setOnClickListener { playback.state.value.item?.let(activity.actions::openOfficial) }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                val d = playback.player.value?.duration ?: return
                if (!fromUser || d == C.TIME_UNSET) return
                position.text = clock(d * value / 1000)
                if (!seeking) playback.seekTo(d * value / 1000) // keyboard and accessibility steps
            }
            override fun onStartTrackingTouch(bar: SeekBar) { seeking = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                seeking = false
                val d = playback.player.value?.duration ?: return
                if (d != C.TIME_UNSET) playback.seekTo(d * bar.progress / 1000)
                showControls()
            }
        })
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // every gesture also has a button or a system control
    private fun wireGestures() {
        val audio = activity.getSystemService<AudioManager>()!!
        var scroll = 0 // 0 undecided, 1 brightness, 2 volume, 3 ignored
        var start = 0f
        val detector = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { scroll = 0; return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                // Touching the player means staying with this video.
                if (!locked && playback.state.value.nextUp != null) playback.cancelNext()
                if (locked || !b.controls.isVisible) showControls() else { b.controls.isVisible = false; b.thinProgress.isVisible = true; renderEnd() }
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (locked) return true
                val third = b.videoBox.width / 3
                when {
                    e.x < third -> { playback.seekBy(-10_000); hint("−10 s") }
                    e.x > 2 * third -> { playback.seekBy(10_000); hint("+10 s") }
                    else -> playback.toggle()
                }
                b.videoBox.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (locked || !settings.gestures || e1 == null) return true
                val w = b.videoBox.width
                if (scroll == 0) {
                    scroll = when {
                        abs(e2.x - e1.x) > abs(e2.y - e1.y) -> 3
                        e1.x < w * 0.2f -> 1
                        e1.x > w * 0.8f -> 2
                        else -> 3
                    }
                    start = if (scroll == 1) brightness() else audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                }
                if (scroll == 3) return true
                val value = (start + (e1.y - e2.y) / (b.videoBox.height * 0.8f)).coerceIn(0f, 1f)
                if (scroll == 1) {
                    setBrightness(value.coerceAtLeast(0.02f))
                    hint(activity.getString(R.string.brightness_value, (value * 100).toInt()))
                } else {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max + 0.5f).toInt(), 0)
                    hint(activity.getString(R.string.volume_value, (value * 100).toInt()))
                }
                return true
            }
        })
        val listener = View.OnTouchListener { _, e -> detector.onTouchEvent(e) }
        b.playerView.setOnTouchListener(listener)
        b.controls.setOnTouchListener(listener)
        b.playerView.contentDescription = activity.getString(R.string.video)
        ViewCompat.replaceAccessibilityAction(b.playerView, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
            activity.getString(R.string.show_controls)) { _, _ -> showControls(); true }
    }

    private fun brightness() = activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
    private fun setBrightness(v: Float) { activity.window.attributes = activity.window.attributes.apply { screenBrightness = v } }

    // --- sheets ----------------------------------------------------------------------------------

    private fun str(id: Int, vararg a: Any) = activity.getString(id, *a)

    private fun showSettings() {
        Sheets.show(activity, str(R.string.player_settings)) {
            val s = playback.state.value
            val qualities = playback.qualities()
            buildList {
                if (qualities.isNotEmpty()) add(Option(str(R.string.quality), R.drawable.ic_quality,
                    detail = qualities.firstOrNull { it.selected }?.label ?: str(R.string.auto)) { chooseQuality() })
                add(Option(str(R.string.speed), R.drawable.ic_speed, detail = "${num(s.speed)}×") {
                    Sheets.choose(activity, R.string.speed, SPEEDS, s.speed, { "${num(it)}×" }, playback::setSpeed)
                })
                add(Option(str(R.string.pitch), R.drawable.ic_pitch, detail = "${num(s.pitch)}×") {
                    Sheets.choose(activity, R.string.pitch, PITCHES, s.pitch, { "${num(it)}×" }, playback::setPitch)
                })
                if (playback.subtitles().isNotEmpty()) add(Option(str(R.string.subtitles), R.drawable.ic_captions) { chooseSubtitles() })
                if (s.item?.audioOnly == false) add(Option(str(R.string.music_mode), R.drawable.ic_headphones, detail = str(R.string.music_mode_detail), selected = s.audioOnly) {
                    playback.setAudioOnly(!s.audioOnly)
                })
                add(Option(str(R.string.queue), R.drawable.ic_queue, detail = activity.resources.getQuantityString(R.plurals.queue_count, s.queue.size, s.queue.size)) { showQueue() })
                add(Option(str(R.string.repeat), R.drawable.ic_repeat, detail = str(repeatLabel(s.repeat))) {
                    Sheets.choose(activity, R.string.repeat, listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL), s.repeat, { str(repeatLabel(it)) }, playback::setRepeat)
                })
                add(Option(str(R.string.shuffle), R.drawable.ic_shuffle, selected = s.shuffle) { playback.setShuffle(!s.shuffle) })
                add(Option(str(R.string.sleep_timer), R.drawable.ic_timer, detail = sleepLabel(s)) {
                    Sheets.choose(activity, R.string.sleep_timer, listOf(0, 15, 30, 45, 60, -1), if (s.sleepAt == PlayerState.SLEEP_AT_END) -1 else if (s.sleepAt == 0L) 0 else -2,
                        { when (it) { 0 -> str(R.string.off); -1 -> str(R.string.end_of_video); else -> activity.resources.getQuantityString(R.plurals.minutes, it, it) } }, playback::setSleepTimer)
                })
                add(Option(str(R.string.lock_player), R.drawable.ic_lock) {
                    locked = true
                    b.root.dragEnabled = false
                    b.controls.isVisible = false
                    showUnlock()
                })
            }
        }
    }

    private fun sleepLabel(s: PlayerState) = when (s.sleepAt) {
        0L -> str(R.string.off)
        PlayerState.SLEEP_AT_END -> str(R.string.end_of_video)
        else -> str(R.string.minutes_left, maxOf(1, (s.sleepAt - android.os.SystemClock.elapsedRealtime()) / 60_000 + 1))
    }

    private fun repeatLabel(mode: Int) = when (mode) {
        Player.REPEAT_MODE_ONE -> R.string.repeat_one
        Player.REPEAT_MODE_ALL -> R.string.repeat_all
        else -> R.string.off
    }

    private fun num(f: Float) = java.text.DecimalFormat("0.##").format(f)

    private fun chooseQuality() {
        Sheets.show(activity, str(R.string.quality)) {
            listOf(Option(str(R.string.auto), detail = str(R.string.quality_auto_detail), selected = playback.isAutoQuality()) { playback.selectQuality(null) }) +
                playback.qualities().map { o -> Option(o.label, selected = o.selected) { playback.selectQuality(o) } }
        }
    }

    private fun chooseSubtitles() {
        val list = playback.subtitles()
        Sheets.show(activity, str(R.string.subtitles)) {
            listOf(Option(str(R.string.off), selected = list.none { it.selected }) { playback.selectSubtitle(null) }) +
                list.map { o -> Option(o.label, selected = o.selected) { playback.selectSubtitle(o) } }
        }
    }

    private fun showQueue() {
        val s = playback.state.value
        Sheets.show(activity, str(R.string.queue)) {
            s.queue.mapIndexed { i, item ->
                Option(item.title, if (i == s.index) R.drawable.ic_play else 0, detail = item.creatorName) {
                    if (i != s.index) Sheets.show(activity, item.title) {
                        listOf(Option(str(R.string.play), R.drawable.ic_play) { playback.jumpTo(i) },
                            Option(str(R.string.remove_from_queue), R.drawable.ic_trash, destructive = true) { playback.removeAt(i) })
                    }
                }
            }
        }
    }

    // --- detail panel ------------------------------------------------------------------------------

    private inner class HeaderAdapter : RecyclerView.Adapter<Holder>() {
        private var item: ContentItem? = null
        private var details: ContentDetails? = null
        private var follow: Follow? = null
        private var reaction: Reaction? = null
        private var saved = false
        private var open = false
        private var jobs: Job? = null

        fun bind(new: ContentItem) {
            val first = item == null
            item = new
            details = null
            follow = null
            reaction = null
            saved = false
            open = false
            if (first) notifyItemInserted(0) else notifyItemChanged(0)
            related.submitList(emptyList())
            jobs?.cancel()
            jobs = activity.lifecycleScope.launch {
                launch {
                    combine(library.follow(new.channelKey), library.reaction(new.key), library.isSaved(new.key), ::Triple).collect { (f, r, s) ->
                        follow = f; reaction = r; saved = s
                        notifyItemChanged(0, Unit)
                    }
                }
                if (new.provider == ProviderId.LOCAL) return@launch
                launch {
                    details = try { playback.detailsOf(new) } catch (_: AppError) { null } // the player already shows the error
                    notifyItemChanged(0, Unit)
                }
                launch {
                    val list = activity.container.content.related(new, try { playback.detailsOf(new) } catch (_: AppError) { null })
                    val atTop = !b.playerList.canScrollVertically(-1)
                    related.submitList(list) {
                        notifyItemChanged(0, Unit)
                        if (atTop) b.playerList.scrollToPosition(0) // the header grows; keep its start in view
                    }
                }
            }
        }

        override fun getItemCount() = if (item == null) 0 else 1
        override fun getItemViewType(position: Int) = R.layout.item_player_header
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.inflate(viewType)).also { h ->
            ItemPlayerHeaderBinding.bind(h.itemView).run {
                titleRow.setOnClickListener { open = !open; notifyItemChanged(0, Unit) }
                avatar.setOnClickListener { item?.let(activity::openChannel) }
                like.setOnClickListener { react(it, true) }
                dislike.setOnClickListener { react(it, false) }
                share.setOnClickListener { item?.let(activity.actions::share) }
                save.setOnClickListener { item?.let(activity.actions::saveTo) }
                comments.setOnClickListener { item?.let { i -> CommentsSheet.show(activity, i) } }
                this.follow.setOnClickListener { toggleFollow() }
                bell.setOnClickListener { this@HeaderAdapter.follow?.let { f -> activity.lifecycleScope.launch { library.setNotify(f.channelKey, !f.notify) }; if (!f.notify) activity.message(R.string.bell_on, f.name) } }
            }
        }

        private fun react(v: View, liked: Boolean) {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            val i = item ?: return
            activity.lifecycleScope.launch { library.react(i, liked, reaction) }
        }

        private fun toggleFollow() {
            val i = item ?: return
            activity.lifecycleScope.launch {
                if (follow != null) library.unfollow(i.channelKey)
                else library.follow(Channel(i.provider, i.creatorId, i.creatorName, i.creatorAvatar))
            }
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) = onBindViewHolder(holder, position)

        override fun onBindViewHolder(holder: Holder, position: Int): Unit = ItemPlayerHeaderBinding.bind(holder.itemView).run {
            val i = item ?: return
            val d = details
            val remote = i.provider != ProviderId.LOCAL
            title.text = i.title
            creator.text = listOf(i.creatorName, if (remote) Format.viewsAndAge(activity, i) else "").filter { it.isNotEmpty() }.joinToString(" · ")
            avatar.avatar(i.creatorAvatar, i.creatorName)
            expand.rotation = if (open) 180f else 0f
            description.isVisible = open
            if (open) description.text = listOfNotNull(
                d?.description?.trim()?.ifEmpty { null } ?: str(R.string.no_description),
                d?.category, d?.licence?.let { str(R.string.licence, it) }, if (i.provider == ProviderId.YOUTUBE) str(R.string.source_name, activity.container.content.source.label) else null,
            ).joinToString("\n\n")
            like.isSelected = reaction?.liked == true
            dislike.isSelected = reaction?.liked == false
            like.text = d?.likes?.let { Format.count(activity, it) } ?: str(R.string.like)
            dislike.text = d?.dislikes?.let { Format.count(activity, it) } ?: str(R.string.dislike)
            like.contentDescription = str(R.string.like)
            dislike.contentDescription = str(R.string.dislike)
            share.isVisible = remote
            save.isSelected = saved
            val channel = i.creatorId.isNotEmpty()
            this.follow.isVisible = channel
            this.follow.bindFollow(this@HeaderAdapter.follow != null, i.creatorName)
            bell.isVisible = channel && this@HeaderAdapter.follow != null
            bell.isSelected = this@HeaderAdapter.follow?.notify == true
            comments.isVisible = remote
            relatedTitle.isVisible = related.itemCount > 0
        }
    }

    private companion object {
        val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        val PITCHES = listOf(0.5f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f)
    }
}
