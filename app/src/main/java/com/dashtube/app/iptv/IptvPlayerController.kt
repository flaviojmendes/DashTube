/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.iptv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.dashtube.app.car.CarPlaybackBridge

/**
 * Native Media3 ExoPlayer controller for full-screen IPTV playback (HLS, MPEG-TS, DASH, HTTP)
 * on the Android Auto display with minimal transient channel OSD and bridge state reporting.
 */
@OptIn(UnstableApi::class)
class IptvPlayerController(
    private val context: Context,
    private val container: FrameLayout,
    private val onUserTouch: () -> Unit
) {
    private var exoPlayer: ExoPlayer? = null
    private var playerView: PlayerView? = null
    private var osdContainer: LinearLayout? = null
    private var osdTitle: TextView? = null
    private var osdSubtitle: TextView? = null
    private var bufferingSpinner: ProgressBar? = null
    private var errorText: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable {
        osdContainer?.animate()?.alpha(0f)?.setDuration(250)?.start()
    }

    var currentChannel: IptvChannel? = null
        private set

    var isActive: Boolean = false
        private set

    private var isMuted: Boolean = false
    private var lastError: String? = null

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureViewsAndPlayer(userAgent: String?, referrer: String?) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setUserAgent(userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT)

        if (!referrer.isNullOrBlank()) {
            httpFactory.setDefaultRequestProperties(mapOf("Referer" to referrer))
        }

        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        exoPlayer?.release()
        val player = ExoPlayer.Builder(context)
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
                volume = if (isMuted) 0f else 1f
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val buffering = playbackState == Player.STATE_BUFFERING
                        bufferingSpinner?.visibility = if (buffering) View.VISIBLE else View.GONE
                        if (playbackState == Player.STATE_READY) {
                            lastError = null
                            errorText?.visibility = View.GONE
                        }
                        publishState(buffering = buffering)
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        publishState()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        Log.w(TAG, "IPTV playback error for ${currentChannel?.name}: ${error.errorCodeName}", error)
                        bufferingSpinner?.visibility = View.GONE
                        lastError = "Unable to play stream (${error.errorCodeName})"
                        errorText?.apply {
                            text = lastError
                            visibility = View.VISIBLE
                        }
                        publishState(buffering = false)
                    }
                })
            }
        exoPlayer = player

        if (playerView == null) {
            container.removeAllViews()
            container.setBackgroundColor(Color.BLACK)

            val pv = PlayerView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(Color.BLACK)
                keepScreenOn = true
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        onUserTouch()
                        showOsdTemporarily()
                    }
                    false
                }
            }
            playerView = pv
            container.addView(pv)

            val density = context.resources.displayMetrics.density
            val padH = (18 * density).toInt()
            val padV = (12 * density).toInt()
            val margin = (20 * density).toInt()

            val osd = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.argb(190, 10, 10, 12))
                setPadding(padH, padV, padH, padV)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.START
                ).apply {
                    setMargins(margin, margin, margin, margin)
                }
            }
            val titleView = TextView(context).apply {
                setTextColor(Color.WHITE)
                textSize = 18f
            }
            val subView = TextView(context).apply {
                setTextColor(Color.argb(185, 255, 255, 255))
                textSize = 12f
            }
            osd.addView(titleView)
            osd.addView(subView)
            osdTitle = titleView
            osdSubtitle = subView
            osdContainer = osd
            container.addView(osd)

            val spinner = ProgressBar(context).apply {
                isIndeterminate = true
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
                visibility = View.GONE
            }
            bufferingSpinner = spinner
            container.addView(spinner)

            val errView = TextView(context).apply {
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.argb(210, 20, 20, 24))
                setPadding(padH, padV, padH, padV)
                textSize = 14f
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
                visibility = View.GONE
            }
            errorText = errView
            container.addView(errView)
        }

        playerView?.player = player
    }

    fun playChannel(channel: IptvChannel) {
        currentChannel = channel
        isActive = true
        CarPlaybackBridge.setIptvActive(true)
        lastError = null
        container.visibility = View.VISIBLE
        container.bringToFront()

        ensureViewsAndPlayer(channel.userAgent, channel.referrer)
        errorText?.visibility = View.GONE
        bufferingSpinner?.visibility = View.VISIBLE

        osdTitle?.text = channel.name
        osdSubtitle?.text = buildString {
            append("LIVE")
            if (channel.group.isNotBlank()) {
                append(" • ")
                append(channel.group)
            }
        }
        showOsdTemporarily()

        val mediaItem = MediaItem.fromUri(channel.streamUrl)
        exoPlayer?.apply {
            setMediaItem(mediaItem)
            prepare()
            playWhenReady = true
        }
        publishState(buffering = true)
    }

    fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
                player.prepare()
            }
            player.play()
        }
        showOsdTemporarily()
        publishState()
    }

    fun toggleMute() {
        isMuted = !isMuted
        exoPlayer?.volume = if (isMuted) 0f else 1f
        publishState()
    }

    fun onPause() {
        exoPlayer?.pause()
    }

    fun onResume() {
        if (isActive && currentChannel != null) {
            exoPlayer?.play()
        }
    }

    fun stopAndHide() {
        handler.removeCallbacks(hideOsdRunnable)
        isActive = false
        CarPlaybackBridge.setIptvActive(false)
        lastError = null
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        container.visibility = View.GONE
        CarPlaybackBridge.updateIptvPlaybackState(
            CarPlaybackBridge.playbackState.value.copy(
                isIptvMode = false,
                isPlaying = false,
                isBuffering = false,
                errorMessage = null
            )
        )
    }

    fun release() {
        handler.removeCallbacks(hideOsdRunnable)
        isActive = false
        CarPlaybackBridge.setIptvActive(false)
        currentChannel = null
        playerView?.player = null
        exoPlayer?.release()
        exoPlayer = null
        playerView = null
        osdContainer = null
        osdTitle = null
        osdSubtitle = null
        bufferingSpinner = null
        errorText = null
        container.removeAllViews()
        container.visibility = View.GONE
    }

    private fun showOsdTemporarily() {
        handler.removeCallbacks(hideOsdRunnable)
        osdContainer?.apply {
            animate().cancel()
            alpha = 1f
        }
        handler.postDelayed(hideOsdRunnable, 3500L)
    }

    private fun publishState(buffering: Boolean = exoPlayer?.playbackState == Player.STATE_BUFFERING) {
        val ch = currentChannel ?: return
        CarPlaybackBridge.updateIptvPlaybackState(
            CarPlaybackBridge.CarPlaybackState(
                title = ch.name,
                channel = ch.group.ifBlank { "Live TV" },
                videoUrl = ch.streamUrl,
                isPlaying = exoPlayer?.isPlaying == true,
                isMuted = isMuted,
                isWatchPage = false,
                isTheaterMode = true,
                currentTimeSeconds = 0,
                durationSeconds = 0,
                isIptvMode = isActive,
                isBuffering = buffering,
                errorMessage = lastError
            )
        )
    }

    companion object {
        private const val TAG = "IptvPlayerController"
        private const val DEFAULT_USER_AGENT = "DashTube/1.0 (Linux; Android)"
    }
}
