package com.yvgroup.viewra.ui.home

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.yvgroup.viewra.AppContainer
import com.yvgroup.viewra.R
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.PlaybackDescriptor
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.playback.QualityPolicy
import com.yvgroup.viewra.ui.common.ContentAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Muted preview of the card in view. Off by default (PRD 9.3). It only runs while nothing else is loaded and
 * releases its decoder on scroll, so there is never a second one.
 */
@OptIn(UnstableApi::class)
class FeedPreview(owner: LifecycleOwner, private val list: RecyclerView, private val feed: ContentAdapter, private val app: AppContainer) :
    RecyclerView.OnScrollListener(), DefaultLifecycleObserver {
    private val scope = owner.lifecycleScope
    private var allowed = false
    private var pending: Job? = null
    private var player: ExoPlayer? = null
    private var view: PlayerView? = null

    init {
        list.addOnScrollListener(this)
        owner.lifecycle.addObserver(this)
        scope.launch {
            combine(app.settings.state, app.playback.state) { s, p -> s.feedPreview && p.item == null }.distinctUntilChanged().collect {
                allowed = it
                if (it) schedule() else stop()
            }
        }
    }

    override fun onScrollStateChanged(rv: RecyclerView, state: Int) { if (state == RecyclerView.SCROLL_STATE_IDLE) schedule() else stop() }
    override fun onStop(owner: LifecycleOwner) = stop()
    override fun onDestroy(owner: LifecycleOwner) = stop()

    private fun schedule() {
        if (!allowed) return
        pending?.cancel()
        pending = scope.launch {
            delay(800)
            val (item, box) = target() ?: return@launch
            val native = try {
                (app.playback.detailsOf(item).playback as? PlaybackDescriptor.Native)
            } catch (_: AppError) { null }
            val url = native?.run { hlsUrl ?: QualityPolicy.pick(files, 360, 30)?.url } ?: return@launch
            if (allowed && box.isAttachedToWindow) start(box, url)
        }
    }

    private fun target(): Pair<ContentItem, ViewGroup>? {
        val lm = list.layoutManager as LinearLayoutManager
        for (i in lm.findFirstVisibleItemPosition()..lm.findLastVisibleItemPosition()) {
            val h = list.findViewHolderForAdapterPosition(i) ?: continue
            val box = h.itemView.findViewById<ViewGroup>(R.id.art_box) ?: continue
            if (h.itemView.top < 0 || h.itemView.top + box.height > list.height - list.paddingBottom) continue
            val item = feed.currentList.getOrNull(h.bindingAdapterPosition) ?: continue
            if (item.provider == ProviderId.YOUTUBE && !item.live) return item to box
        }
        return null
    }

    private fun start(box: ViewGroup, url: String) {
        stop()
        val p = ExoPlayer.Builder(list.context).build().apply {
            volume = 0f
            trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(640, 640).build()
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(url), 10_000)
            prepare()
            play()
        }
        val v = android.view.LayoutInflater.from(list.context).inflate(R.layout.view_texture_player, box, false) as PlayerView
        v.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        v.player = p
        v.isClickable = false
        v.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: android.view.View, o: android.graphics.Outline) =
                o.setRoundRect(0, 0, view.width, view.height, 22 * view.resources.displayMetrics.density)
        }
        v.clipToOutline = true
        box.addView(v)
        player = p
        view = v
    }

    private fun stop() {
        pending?.cancel()
        view?.run { player = null; (parent as? ViewGroup)?.removeView(this) }
        view = null
        player?.release()
        player = null
    }
}
