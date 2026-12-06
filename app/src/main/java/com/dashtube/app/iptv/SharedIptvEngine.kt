/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.iptv

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.media.DashTubeMediaService
import com.dashtube.app.media.ResumeSessionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide Media3 ExoPlayer singleton for IPTV playback.
 *
 * Keeping the ExoPlayer instance outside [com.dashtube.app.MainActivity] enables seamless,
 * zero-interruption handoff between:
 * - **Parked video mode:** [IptvPlayerController] attaches its `PlayerView` to [player].
 * - **Driving audio-only mode:** When Android Auto pauses/stops the video Activity, the surface
 *   detaches while audio keeps streaming via [DashTubeMediaService] with steering-wheel controls.
 * - **Re-parked video mode:** Re-attaching `PlayerView` restores video immediately without rebuffering.
 */
@OptIn(UnstableApi::class)
object SharedIptvEngine {

    private const val TAG = "SharedIptvEngine"
    private const val DEFAULT_USER_AGENT = "DashTube/1.1 (Linux; Android)"

    data class EngineUiState(
        val isActive: Boolean = false,
        val channel: IptvChannel? = null,
        val isBuffering: Boolean = false,
        val isPlaying: Boolean = false,
        val isMuted: Boolean = false,
        val errorMessage: String? = null
    )

    private var exoPlayer: ExoPlayer? = null
    private var lastUserAgent: String? = null
    private var lastReferrer: String? = null

    private val _uiState = MutableStateFlow(EngineUiState())
    val uiState: StateFlow<EngineUiState> = _uiState.asStateFlow()

    val player: ExoPlayer?
        get() = exoPlayer

    val isActive: Boolean
        get() = _uiState.value.isActive

    val currentChannel: IptvChannel?
        get() = _uiState.value.channel

    private fun ensurePlayer(context: Context, userAgent: String?, referrer: String?): ExoPlayer {
        val appContext = context.applicationContext
        val normalizedUa = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT
        val normalizedRef = referrer?.takeIf { it.isNotBlank() }

        val existing = exoPlayer
        if (existing != null && normalizedUa == lastUserAgent && normalizedRef == lastReferrer) {
            return existing
        }

        existing?.release()
        lastUserAgent = normalizedUa
        lastReferrer = normalizedRef

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setUserAgent(normalizedUa)

        if (normalizedRef != null) {
            httpFactory.setDefaultRequestProperties(mapOf("Referer" to normalizedRef))
        }

        val dataSourceFactory = DefaultDataSource.Factory(appContext, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val created = ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                volume = if (_uiState.value.isMuted) 0f else 1f
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val buffering = playbackState == Player.STATE_BUFFERING
                        val clearError = playbackState == Player.STATE_READY
                        _uiState.value = _uiState.value.copy(
                            isBuffering = buffering,
                            isPlaying = isPlaying,
                            errorMessage = if (clearError) null else _uiState.value.errorMessage
                        )
                        publishToBridge()
                    }

                    override fun onIsPlayingChanged(playing: Boolean) {
                        _uiState.value = _uiState.value.copy(isPlaying = playing)
                        publishToBridge()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        Log.w(TAG, "IPTV playback error for ${currentChannel?.name}: ${error.errorCodeName}", error)
                        _uiState.value = _uiState.value.copy(
                            isBuffering = false,
                            isPlaying = false,
                            errorMessage = "Unable to play stream (${error.errorCodeName})"
                        )
                        publishToBridge()
                    }
                })
            }

        exoPlayer = created
        return created
    }

    fun playChannel(context: Context, channel: IptvChannel) {
        val appContext = context.applicationContext
        CarPlaybackBridge.setIptvActive(true)
        ResumeSessionStore.saveIptv(appContext, channel.streamUrl, channel.name)

        _uiState.value = _uiState.value.copy(
            isActive = true,
            channel = channel,
            isBuffering = true,
            errorMessage = null
        )

        val p = ensurePlayer(appContext, channel.userAgent, channel.referrer)
        val mediaItem = MediaItem.fromUri(channel.streamUrl)
        p.setMediaItem(mediaItem)
        p.prepare()
        p.playWhenReady = true

        publishToBridge()
        DashTubeMediaService.startForPlayback(appContext)
    }

    fun playAdjacentChannel(context: Context, delta: Int): IptvChannel? {
        val next = IptvRepository.findAdjacentChannel(
            currentStreamUrl = currentChannel?.streamUrl,
            delta = delta
        ) ?: return null
        playChannel(context, next)
        return next
    }

    fun togglePlayPause() {
        val p = exoPlayer ?: return
        if (p.isPlaying) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) {
                p.prepare()
            }
            p.play()
        }
        publishToBridge()
    }

    fun play() {
        val p = exoPlayer ?: return
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) {
            p.prepare()
        }
        p.play()
        publishToBridge()
    }

    fun pause() {
        exoPlayer?.pause()
        publishToBridge()
    }

    fun toggleMute() {
        val nextMuted = !_uiState.value.isMuted
        _uiState.value = _uiState.value.copy(isMuted = nextMuted)
        exoPlayer?.volume = if (nextMuted) 0f else 1f
        publishToBridge()
    }

    fun stop(context: Context? = null) {
        CarPlaybackBridge.setIptvActive(false)
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        _uiState.value = EngineUiState(isMuted = _uiState.value.isMuted)
        CarPlaybackBridge.updateIptvPlaybackState(
            CarPlaybackBridge.playbackState.value.copy(
                isIptvMode = false,
                isPlaying = false,
                isBuffering = false,
                errorMessage = null
            )
        )
        context?.let { DashTubeMediaService.stopIfIdle(it) }
    }

    fun release() {
        CarPlaybackBridge.setIptvActive(false)
        exoPlayer?.release()
        exoPlayer = null
        lastUserAgent = null
        lastReferrer = null
        _uiState.value = EngineUiState()
    }

    private fun publishToBridge() {
        val state = _uiState.value
        val ch = state.channel ?: return
        CarPlaybackBridge.updateIptvPlaybackState(
            CarPlaybackBridge.CarPlaybackState(
                title = ch.name,
                channel = ch.group.ifBlank { "Live TV" },
                videoUrl = ch.streamUrl,
                isPlaying = exoPlayer?.isPlaying == true,
                isMuted = state.isMuted,
                isWatchPage = false,
                isTheaterMode = true,
                currentTimeSeconds = 0,
                durationSeconds = 0,
                isIptvMode = state.isActive,
                isBuffering = state.isBuffering,
                errorMessage = state.errorMessage
            )
        )
    }
}
