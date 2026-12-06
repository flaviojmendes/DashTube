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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Car-screen video surface controller for IPTV playback.
 *
 * Delegates actual Media3 ExoPlayer ownership to [SharedIptvEngine] so detaching the
 * `PlayerView` when Android Auto locks the video screen while driving allows seamless,
 * zero-interruption audio-only continuation via [com.dashtube.app.media.DashTubeMediaService]
 * and instant video restoration upon parking.
 */
@OptIn(UnstableApi::class)
class IptvPlayerController(
    private val context: Context,
    private val container: FrameLayout,
    private val onUserTouch: () -> Unit
) {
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

    private var lastShownChannelUrl: String? = null

    val currentChannel: IptvChannel?
        get() = SharedIptvEngine.currentChannel

    val isActive: Boolean
        get() = SharedIptvEngine.isActive

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureViews() {
        if (playerView != null) return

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

    fun playChannel(channel: IptvChannel) {
        ensureViews()
        container.visibility = View.VISIBLE
        container.bringToFront()
        SharedIptvEngine.playChannel(context, channel)
        playerView?.player = SharedIptvEngine.player
        renderState(SharedIptvEngine.uiState.value, forceShowOsd = true)
    }

    /**
     * Re-attaches the video surface to an already-playing [SharedIptvEngine] session
     * (e.g., when the vehicle parks after continuing IPTV audio while driving).
     */
    fun attachActiveSessionIfRunning(): Boolean {
        if (!SharedIptvEngine.isActive || SharedIptvEngine.player == null) return false
        ensureViews()
        container.visibility = View.VISIBLE
        container.bringToFront()
        playerView?.player = SharedIptvEngine.player
        renderState(SharedIptvEngine.uiState.value, forceShowOsd = true)
        return true
    }

    /**
     * Detaches the video surface without stopping audio playback, enabling seamless
     * audio-only continuation while the vehicle is in motion.
     */
    fun detachSurfaceForBackgroundAudio() {
        handler.removeCallbacks(hideOsdRunnable)
        playerView?.player = null
    }

    fun renderState(state: SharedIptvEngine.EngineUiState, forceShowOsd: Boolean = false) {
        if (!state.isActive) {
            playerView?.player = null
            container.visibility = View.GONE
            lastShownChannelUrl = null
            return
        }
        if (playerView == null && container.visibility != View.VISIBLE) {
            return
        }
        ensureViews()
        if (playerView?.player !== SharedIptvEngine.player) {
            playerView?.player = SharedIptvEngine.player
        }
        bufferingSpinner?.visibility = if (state.isBuffering) View.VISIBLE else View.GONE
        val err = state.errorMessage
        if (err != null) {
            errorText?.text = err
            errorText?.visibility = View.VISIBLE
        } else {
            errorText?.visibility = View.GONE
        }

        val ch = state.channel
        if (ch != null) {
            osdTitle?.text = ch.name
            osdSubtitle?.text = buildString {
                append("LIVE")
                if (ch.group.isNotBlank()) {
                    append(" • ")
                    append(ch.group)
                }
            }
            if (forceShowOsd || ch.streamUrl != lastShownChannelUrl) {
                lastShownChannelUrl = ch.streamUrl
                showOsdTemporarily()
            }
        }
    }

    fun togglePlayPause() {
        SharedIptvEngine.togglePlayPause()
        showOsdTemporarily()
    }

    fun toggleMute() {
        SharedIptvEngine.toggleMute()
    }

    fun onPause() {
        SharedIptvEngine.pause()
    }

    fun onResume() {
        if (SharedIptvEngine.isActive) {
            attachActiveSessionIfRunning()
            SharedIptvEngine.play()
        }
    }

    fun stopAndHide() {
        handler.removeCallbacks(hideOsdRunnable)
        lastShownChannelUrl = null
        playerView?.player = null
        SharedIptvEngine.stop(context)
        container.visibility = View.GONE
    }

    fun detachAndCleanupViews() {
        handler.removeCallbacks(hideOsdRunnable)
        playerView?.player = null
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
}
