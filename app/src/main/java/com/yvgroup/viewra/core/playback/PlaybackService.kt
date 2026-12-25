package com.yvgroup.viewra.core.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.yvgroup.viewra.MainActivity
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Hosts the single ExoPlayer. In the foreground only while media is playing. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    /** Stays on until the service is recreated, so one broken decoder costs one retry and not one per video. */
    private var preferSoftware = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val profile = container.settings.state.value.profile
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true).setMediaCodecSelector { mime, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            if (preferSoftware) all.sortedByDescending { it.softwareOnly } else all
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(profile.minBufferMs, profile.maxBufferMs, 1_000, 2_500)
                    .setTargetBufferBytes(MAX_BUFFER_BYTES)
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .build(),
            )
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.addListener(object : Player.Listener {
            /** Some vendor decoders accept a stream and then break on it; the platform's software decoder still plays it. */
            override fun onPlayerError(error: PlaybackException) {
                if (preferSoftware || error.errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED && error.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return
                preferSoftware = true
                player.prepare()
            }
        })
        scope.launch {
            container.settings.state.map { it.skipSilence }.distinctUntilChanged().collect { player.skipSilenceEnabled = it }
        }
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_stat) })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_PLAYER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(Callback(player)).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || !container.settings.state.value.background) {
            container.playback.close()
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }

    private inner class Callback(private val exo: ExoPlayer) : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            // Our own UI and the system (notification, lock screen, headset). Other apps are refused.
            if (controller.packageName != packageName && !controller.isTrusted) return MediaSession.ConnectionResult.reject()
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            if (controller.packageName == packageName) result.setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(PAUSE_AT_END).build(),
            )
            return result.build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand == PAUSE_AT_END) exo.pauseAtEndOfMediaItems = args.getBoolean(ARG_ON)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** Only ids that the coordinator resolved are playable; a controller cannot inject its own URI. */
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapNotNull { container.playback.resolvedItem(it.mediaId) })
    }

    companion object {
        val PAUSE_AT_END = SessionCommand("com.yvgroup.viewra.PAUSE_AT_END", Bundle.EMPTY)
        const val ARG_ON = "on"
        /** Keeps high-bitrate streams from filling RAM on 4 GB devices. */
        private const val MAX_BUFFER_BYTES = 32 * 1024 * 1024
    }
}
