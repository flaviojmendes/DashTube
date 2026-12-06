/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.media

import android.app.ActivityOptions
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService
import android.util.Log
import android.view.Display
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dashtube.app.R
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.car.CarPlaybackBridge.CarRemoteCommand
import com.dashtube.app.iptv.IptvChannel
import com.dashtube.app.iptv.IptvRepository
import com.dashtube.app.iptv.SharedIptvEngine
import com.dashtube.app.remote.PhoneRemoteActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Sanctioned Android Auto [MediaBrowserService] + [MediaSession] enabling:
 * - Seamless audio-only continuation of IPTV & YouTube playback while the vehicle is moving.
 * - Native Android Auto Media controls (Play/Pause, Next/Previous Channel or Video, Voice Search).
 * - Browseable Favorites & Live TV categories inside Android Auto's native Media UI while driving.
 * - Clean AudioFocus arbitration so switching to Spotify/Radio/Podcasts pauses DashTube immediately.
 */
class DashTubeMediaService : MediaBrowserService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var mediaSession: MediaSession
    private var audioManager: AudioManager? = null
    private var youtubeAudioFocusRequest: AudioFocusRequest? = null
    private var isForegroundStarted = false

    private val youtubeFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (SharedIptvEngine.isActive) return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (CarPlaybackBridge.playbackState.value.isPlaying) {
                    CarPlaybackBridge.sendCommand(CarRemoteCommand.PlayPause)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        ensureNotificationChannel()

        mediaSession = MediaSession(this, TAG).apply {
            setCallback(sessionCallback)
            isActive = true
        }
        sessionToken = mediaSession.sessionToken

        serviceScope.launch {
            IptvRepository.ensureLoaded(applicationContext)
        }
        serviceScope.launch {
            CarPlaybackBridge.playbackState.collect { state ->
                syncMediaSession(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                SharedIptvEngine.stop()
                abandonYouTubeAudioFocus()
                stopForegroundCleanly()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PLAY_PAUSE -> {
                handleTogglePlayPause()
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                handleSkipNext()
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                handleSkipPrev()
                return START_NOT_STICKY
            }
            else -> {
                promoteToForeground(CarPlaybackBridge.playbackState.value)
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        abandonYouTubeAudioFocus()
        stopForegroundCleanly()
        mediaSession.isActive = false
        mediaSession.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        val extras = Bundle().apply {
            putBoolean(CONTENT_STYLE_SUPPORTED, true)
            putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
            putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
        }
        return BrowserRoot(MEDIA_ID_ROOT, extras)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowser.MediaItem>>
    ) {
        result.detach()
        serviceScope.launch {
            IptvRepository.ensureLoaded(applicationContext)
            val items = buildChildrenFor(parentId)
            result.sendResult(items.toMutableList())
        }
    }

    private fun buildChildrenFor(parentId: String): List<MediaBrowser.MediaItem> {
        return when {
            parentId == MEDIA_ID_ROOT -> buildRootItems()
            parentId == MEDIA_ID_FAVORITES -> {
                val favUrls = IptvRepository.favoriteUrls.value
                IptvRepository.channels.value
                    .asSequence()
                    .filter { it.streamUrl in favUrls }
                    .take(MAX_BROWSE_ITEMS)
                    .map(::channelToMediaItem)
                    .toList()
            }
            parentId == MEDIA_ID_CATEGORIES -> {
                IptvRepository.categories.value
                    .take(MAX_BROWSE_ITEMS)
                    .map { cat ->
                        val desc = MediaDescription.Builder()
                            .setMediaId("$MEDIA_ID_CATEGORY_PREFIX${cat.name}")
                            .setTitle(cat.name)
                            .setSubtitle("${cat.channelCount} channels")
                            .build()
                        MediaBrowser.MediaItem(desc, MediaBrowser.MediaItem.FLAG_BROWSABLE)
                    }
            }
            parentId == MEDIA_ID_ALL_CHANNELS -> {
                IptvRepository.channels.value
                    .take(MAX_BROWSE_ITEMS)
                    .map(::channelToMediaItem)
            }
            parentId.startsWith(MEDIA_ID_CATEGORY_PREFIX) -> {
                val catName = parentId.removePrefix(MEDIA_ID_CATEGORY_PREFIX)
                IptvRepository.channels.value
                    .asSequence()
                    .filter { it.group == catName }
                    .take(MAX_BROWSE_ITEMS)
                    .map(::channelToMediaItem)
                    .toList()
            }
            else -> emptyList()
        }
    }

    private fun buildRootItems(): List<MediaBrowser.MediaItem> {
        val list = mutableListOf<MediaBrowser.MediaItem>()
        val favCount = IptvRepository.favoriteUrls.value.size
        val catCount = IptvRepository.categories.value.size
        val totalChannels = IptvRepository.channels.value.size

        if (favCount > 0) {
            list.add(
                MediaBrowser.MediaItem(
                    MediaDescription.Builder()
                        .setMediaId(MEDIA_ID_FAVORITES)
                        .setTitle("Favorites")
                        .setSubtitle("$favCount Live TV channels")
                        .build(),
                    MediaBrowser.MediaItem.FLAG_BROWSABLE
                )
            )
        }
        if (catCount > 0) {
            list.add(
                MediaBrowser.MediaItem(
                    MediaDescription.Builder()
                        .setMediaId(MEDIA_ID_CATEGORIES)
                        .setTitle("Live TV Categories")
                        .setSubtitle("$catCount categories")
                        .build(),
                    MediaBrowser.MediaItem.FLAG_BROWSABLE
                )
            )
        }
        if (totalChannels > 0) {
            list.add(
                MediaBrowser.MediaItem(
                    MediaDescription.Builder()
                        .setMediaId(MEDIA_ID_ALL_CHANNELS)
                        .setTitle("All Live TV")
                        .setSubtitle("$totalChannels channels")
                        .build(),
                    MediaBrowser.MediaItem.FLAG_BROWSABLE
                )
            )
        }
        return list
    }

    private fun channelToMediaItem(channel: IptvChannel): MediaBrowser.MediaItem {
        val desc = MediaDescription.Builder()
            .setMediaId("$MEDIA_ID_CHANNEL_PREFIX${channel.streamUrl}")
            .setTitle(channel.name)
            .setSubtitle(channel.group.ifBlank { "Live TV" })
            .build()
        return MediaBrowser.MediaItem(desc, MediaBrowser.MediaItem.FLAG_PLAYABLE)
    }

    private val sessionCallback = object : MediaSession.Callback() {
        override fun onPlay() {
            if (SharedIptvEngine.isActive) {
                SharedIptvEngine.play()
            } else if (!CarPlaybackBridge.playbackState.value.isPlaying) {
                requestYouTubeAudioFocus()
                CarPlaybackBridge.sendCommand(CarRemoteCommand.PlayPause)
            }
        }

        override fun onPause() {
            if (SharedIptvEngine.isActive) {
                SharedIptvEngine.pause()
            } else if (CarPlaybackBridge.playbackState.value.isPlaying) {
                CarPlaybackBridge.sendCommand(CarRemoteCommand.PlayPause)
            }
        }

        override fun onStop() {
            if (SharedIptvEngine.isActive) {
                SharedIptvEngine.stop(applicationContext)
            } else if (CarPlaybackBridge.playbackState.value.isPlaying) {
                CarPlaybackBridge.sendCommand(CarRemoteCommand.PlayPause)
            }
            abandonYouTubeAudioFocus()
            stopForegroundCleanly()
        }

        override fun onSkipToNext() {
            handleSkipNext()
        }

        override fun onSkipToPrevious() {
            handleSkipPrev()
        }

        override fun onFastForward() {
            if (!SharedIptvEngine.isActive) {
                CarPlaybackBridge.sendCommand(CarRemoteCommand.SeekBy(10))
            }
        }

        override fun onRewind() {
            if (!SharedIptvEngine.isActive) {
                CarPlaybackBridge.sendCommand(CarRemoteCommand.SeekBy(-10))
            }
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            val id = mediaId ?: return
            if (!id.startsWith(MEDIA_ID_CHANNEL_PREFIX)) return
            val streamUrl = id.removePrefix(MEDIA_ID_CHANNEL_PREFIX)
            serviceScope.launch {
                IptvRepository.ensureLoaded(applicationContext)
                val channel = IptvRepository.channels.value.firstOrNull { it.streamUrl == streamUrl }
                    ?: return@launch
                if (CarPlaybackBridge.isCarSessionActive.value) {
                    CarPlaybackBridge.playIptvChannelOnCar(channel)
                } else {
                    SharedIptvEngine.playChannel(applicationContext, channel)
                }
            }
        }

        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            val q = query?.trim().orEmpty()
            serviceScope.launch {
                IptvRepository.ensureLoaded(applicationContext)
                val match = if (q.isEmpty()) {
                    IptvRepository.channels.value.firstOrNull()
                } else {
                    IptvRepository.channels.value.firstOrNull {
                        it.name.contains(q, ignoreCase = true)
                    } ?: IptvRepository.channels.value.firstOrNull {
                        it.group.contains(q, ignoreCase = true)
                    }
                } ?: return@launch

                if (CarPlaybackBridge.isCarSessionActive.value) {
                    CarPlaybackBridge.playIptvChannelOnCar(match)
                } else {
                    SharedIptvEngine.playChannel(applicationContext, match)
                }
            }
        }
    }

    private fun handleTogglePlayPause() {
        if (SharedIptvEngine.isActive) {
            SharedIptvEngine.togglePlayPause()
        } else {
            CarPlaybackBridge.sendCommand(CarRemoteCommand.PlayPause)
        }
    }

    private fun handleSkipNext() {
        if (SharedIptvEngine.isActive) {
            SharedIptvEngine.playAdjacentChannel(applicationContext, +1)
        } else {
            CarPlaybackBridge.sendCommand(CarRemoteCommand.NextVideo)
        }
    }

    private fun handleSkipPrev() {
        if (SharedIptvEngine.isActive) {
            SharedIptvEngine.playAdjacentChannel(applicationContext, -1)
        } else {
            CarPlaybackBridge.sendCommand(CarRemoteCommand.SeekBy(-10))
        }
    }

    private fun syncMediaSession(state: CarPlaybackBridge.CarPlaybackState) {
        val title = state.title.ifBlank {
            if (state.isIptvMode) "Live TV" else "DashTube"
        }
        val subtitle = state.channel.ifBlank {
            if (state.isIptvMode) "DashTube Live TV" else "YouTube Audio"
        }
        val durationMs = if (!state.isIptvMode && state.durationSeconds > 0) {
            state.durationSeconds * 1000L
        } else {
            -1L
        }

        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            .apply {
                if (durationMs > 0L) {
                    putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
                }
            }
            .build()
        mediaSession.setMetadata(metadata)

        val pbState = when {
            state.errorMessage != null -> PlaybackState.STATE_ERROR
            state.isBuffering -> PlaybackState.STATE_BUFFERING
            state.isPlaying -> PlaybackState.STATE_PLAYING
            state.isIptvMode || state.isWatchPage -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_STOPPED
        }

        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
            PlaybackState.ACTION_PLAY_FROM_SEARCH or
            (if (!state.isIptvMode) PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND else 0L)

        val positionMs = if (!state.isIptvMode) state.currentTimeSeconds * 1000L else PlaybackState.PLAYBACK_POSITION_UNKNOWN
        val playbackState = PlaybackState.Builder()
            .setActions(actions)
            .setState(pbState, positionMs, if (state.isPlaying) 1.0f else 0.0f)
            .apply {
                if (state.errorMessage != null) {
                    setErrorMessage(state.errorMessage)
                }
            }
            .build()
        mediaSession.setPlaybackState(playbackState)

        if (!state.isIptvMode && state.isPlaying && state.isWatchPage) {
            requestYouTubeAudioFocus()
        } else if (!state.isPlaying) {
            abandonYouTubeAudioFocus()
        }

        if (isForegroundStarted && (state.isPlaying || state.isBuffering || state.isIptvMode)) {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildMediaNotification(state))
        }
    }

    private fun requestYouTubeAudioFocus() {
        if (youtubeAudioFocusRequest != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            .setOnAudioFocusChangeListener(youtubeFocusListener)
            .build()
        youtubeAudioFocusRequest = req
        audioManager?.requestAudioFocus(req)
    }

    private fun abandonYouTubeAudioFocus() {
        val req = youtubeAudioFocusRequest ?: return
        audioManager?.abandonAudioFocusRequest(req)
        youtubeAudioFocusRequest = null
    }

    private fun promoteToForeground(state: CarPlaybackBridge.CarPlaybackState) {
        val notification = buildMediaNotification(state)
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
            isForegroundStarted = true
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Log.w(TAG, "Media FGS start blocked in background: ${e.message}")
        } catch (e: SecurityException) {
            Log.w(TAG, "Media FGS permission denied: ${e.message}")
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Media FGS illegal state: ${e.message}")
        }
    }

    private fun stopForegroundCleanly() {
        if (isForegroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForegroundStarted = false
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.media_service_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.media_service_channel_description)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildMediaNotification(state: CarPlaybackBridge.CarPlaybackState): Notification {
        val openRemoteIntent = Intent(this, PhoneRemoteActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val phoneDisplayOptions = runCatching {
            ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
        }.getOrNull()
        val contentIntent = PendingIntent.getActivity(
            this,
            10,
            openRemoteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            phoneDisplayOptions
        )

        val prevPending = serviceActionPendingIntent(11, ACTION_PREV)
        val playPausePending = serviceActionPendingIntent(12, ACTION_PLAY_PAUSE)
        val nextPending = serviceActionPendingIntent(13, ACTION_NEXT)

        val title = state.title.ifBlank { getString(R.string.app_name) }
        val subtitle = state.channel.ifBlank {
            if (state.isIptvMode) "Live TV Audio" else "Audio Playback"
        }

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.public_24px)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentIntent)
            .setOngoing(state.isPlaying)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, "Prev", prevPending).build())
            .addAction(
                Notification.Action.Builder(
                    null,
                    if (state.isPlaying) "Pause" else "Play",
                    playPausePending
                ).build()
            )
            .addAction(Notification.Action.Builder(null, "Next", nextPending).build())
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun serviceActionPendingIntent(requestCode: Int, action: String): PendingIntent {
        val intent = Intent(this, DashTubeMediaService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        private const val TAG = "DashTubeMediaService"
        private const val CHANNEL_ID = "dashtube_media_playback"
        private const val NOTIFICATION_ID = 2002
        private const val MAX_BROWSE_ITEMS = 100

        private const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        private const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1

        private const val MEDIA_ID_ROOT = "__ROOT__"
        private const val MEDIA_ID_FAVORITES = "__FAVORITES__"
        private const val MEDIA_ID_CATEGORIES = "__CATEGORIES__"
        private const val MEDIA_ID_ALL_CHANNELS = "__ALL_CHANNELS__"
        private const val MEDIA_ID_CATEGORY_PREFIX = "cat:"
        private const val MEDIA_ID_CHANNEL_PREFIX = "ch:"

        private const val ACTION_PLAY_PAUSE = "com.dashtube.app.media.PLAY_PAUSE"
        private const val ACTION_NEXT = "com.dashtube.app.media.NEXT"
        private const val ACTION_PREV = "com.dashtube.app.media.PREV"
        private const val ACTION_STOP = "com.dashtube.app.media.STOP"

        fun startForPlayback(context: Context) {
            val intent = Intent(context, DashTubeMediaService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "Cannot start media FGS from background: ${e.message}")
            } catch (e: SecurityException) {
                Log.w(TAG, "Media FGS security exception: ${e.message}")
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Media FGS illegal state: ${e.message}")
            }
        }

        fun stopIfIdle(context: Context) {
            if (!SharedIptvEngine.isActive && !CarPlaybackBridge.playbackState.value.isPlaying) {
                runCatching {
                    context.stopService(Intent(context, DashTubeMediaService::class.java))
                }
            }
        }
    }
}
