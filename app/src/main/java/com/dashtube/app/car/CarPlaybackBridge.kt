/*
 * Copyright (C) 2025 AABrowser Contributors (https://github.com/kododake/AABrowser)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://gnu.org>.
 */

package com.dashtube.app.car

import com.dashtube.app.iptv.IptvChannel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * In-process reactive bridge connecting the car head-unit Activity ([com.dashtube.app.MainActivity])
 * and phone-side remote controls ([com.dashtube.app.remote.PhoneRemoteActivity] and
 * [com.dashtube.app.remote.PlayInCarActivity]) with zero network or pairing overhead.
 */
object CarPlaybackBridge {

    const val YOUTUBE_HOME_URL = "https://m.youtube.com/"
    const val NETFLIX_HOME_URL = "https://www.netflix.com/browse"
    const val NETFLIX_LOGIN_URL = "https://www.netflix.com/login"
    const val NETFLIX_CLEAR_COOKIES_URL = "https://www.netflix.com/clearcookies"

    data class CarPlaybackState(
        val title: String = "",
        val channel: String = "",
        val videoUrl: String = "",
        val isPlaying: Boolean = false,
        val isMuted: Boolean = false,
        val isWatchPage: Boolean = false,
        val isTheaterMode: Boolean = false,
        val currentTimeSeconds: Int = 0,
        val durationSeconds: Int = 0,
        val isIptvMode: Boolean = false,
        val isNetflixMode: Boolean = false,
        val isBuffering: Boolean = false,
        val errorMessage: String? = null
    )

    sealed class CarRemoteCommand {
        data class LoadUrl(val url: String) : CarRemoteCommand()
        data class PlayIptvChannel(val channel: IptvChannel) : CarRemoteCommand()
        data object StopIptv : CarRemoteCommand()
        data object PreviousChannel : CarRemoteCommand()
        data object NextChannel : CarRemoteCommand()
        data object PlayPause : CarRemoteCommand()
        data class SeekBy(val seconds: Int) : CarRemoteCommand()
        data object ToggleMute : CarRemoteCommand()
        data object ToggleTheater : CarRemoteCommand()
        data object GoHome : CarRemoteCommand()
        data object GoBack : CarRemoteCommand()
        data object NextVideo : CarRemoteCommand()
    }

    private val _isCarSessionActive = MutableStateFlow(false)
    val isCarSessionActive: StateFlow<Boolean> = _isCarSessionActive.asStateFlow()

    private val _playbackState = MutableStateFlow(CarPlaybackState())
    val playbackState: StateFlow<CarPlaybackState> = _playbackState.asStateFlow()

    private val _commands = MutableSharedFlow<CarRemoteCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<CarRemoteCommand> = _commands.asSharedFlow()

    private data class TimedPending<T>(val value: T, val createdAtMs: Long)

    private val pendingVideoUrl = AtomicReference<TimedPending<String>?>(null)
    private val pendingIptvChannel = AtomicReference<TimedPending<IptvChannel>?>(null)
    private val iptvActiveFlag = AtomicBoolean(false)

    private const val PENDING_EXPIRY_MS = 30_000L

    fun isIptvActive(): Boolean = iptvActiveFlag.get()

    fun setIptvActive(active: Boolean) {
        iptvActiveFlag.set(active)
    }

    fun setCarSessionActive(active: Boolean) {
        _isCarSessionActive.value = active
        if (!active) {
            iptvActiveFlag.set(false)
            _playbackState.value = CarPlaybackState()
        }
    }

    fun updatePlaybackState(state: CarPlaybackState) {
        _playbackState.value = state
    }

    /**
     * Updates playback state from the YouTube WebView only when IPTV is NOT active,
     * preventing a suspended/background YouTube WebView timer from clobbering Live TV state.
     */
    fun updateYouTubePlaybackState(state: CarPlaybackState) {
        if (iptvActiveFlag.get()) return
        _playbackState.value = state.copy(isIptvMode = false)
    }

    fun updateIptvPlaybackState(state: CarPlaybackState) {
        iptvActiveFlag.set(state.isIptvMode)
        _playbackState.value = state
    }

    fun playVideoOnCar(rawUrl: String): String? {
        val normalized = normalizeCastUrl(rawUrl) ?: return null
        pendingIptvChannel.set(null)
        if (_isCarSessionActive.value) {
            _commands.tryEmit(CarRemoteCommand.LoadUrl(normalized))
        } else {
            pendingVideoUrl.set(TimedPending(normalized, System.currentTimeMillis()))
        }
        return normalized
    }

    fun playIptvChannelOnCar(channel: IptvChannel) {
        pendingVideoUrl.set(null)
        if (_isCarSessionActive.value) {
            _commands.tryEmit(CarRemoteCommand.PlayIptvChannel(channel))
        } else {
            pendingIptvChannel.set(TimedPending(channel, System.currentTimeMillis()))
        }
    }

    fun consumePendingVideoUrl(nowMs: Long = System.currentTimeMillis()): String? {
        val entry = pendingVideoUrl.getAndSet(null) ?: return null
        return if (nowMs - entry.createdAtMs <= PENDING_EXPIRY_MS) entry.value else null
    }

    fun consumePendingIptvChannel(nowMs: Long = System.currentTimeMillis()): IptvChannel? {
        val entry = pendingIptvChannel.getAndSet(null) ?: return null
        return if (nowMs - entry.createdAtMs <= PENDING_EXPIRY_MS) entry.value else null
    }

    fun sendCommand(command: CarRemoteCommand) {
        _commands.tryEmit(command)
    }

    /**
     * Normalizes any YouTube share/watch/shorts/live link into a canonical mobile YouTube watch URL
     * (`https://m.youtube.com/watch?v=...`), or passes through standard http/https URLs cleanly.
     */
    fun normalizeCastUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase().orEmpty()

        val videoId = extractYouTubeVideoId(uri, host)
        if (videoId != null) {
            val timestamp = extractQueryParam(uri.rawQuery, "t")
            return if (!timestamp.isNullOrBlank()) {
                "https://m.youtube.com/watch?v=$videoId&t=$timestamp"
            } else {
                "https://m.youtube.com/watch?v=$videoId"
            }
        }

        if (isYouTubeHost(host)) {
            val path = uri.rawPath.orEmpty().ifEmpty { "/" }
            val query = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            return "https://m.youtube.com$path$query"
        }

        val netflixId = extractNetflixTitleId(uri, host)
        if (netflixId != null) {
            return "https://www.netflix.com/watch/$netflixId"
        }

        if (isNetflixHost(host)) {
            val path = uri.rawPath.orEmpty().ifEmpty { "/browse" }
            val query = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            return "https://www.netflix.com$path$query"
        }

        return trimmed
    }

    fun isYouTubeHost(host: String?): Boolean {
        val h = host?.lowercase().orEmpty()
        return h == "youtu.be" ||
            h == "youtube.com" ||
            h.endsWith(".youtube.com") ||
            h == "youtube-nocookie.com" ||
            h.endsWith(".youtube-nocookie.com")
    }

    fun isNetflixHost(host: String?): Boolean {
        val h = host?.lowercase().orEmpty()
        return h == "netflix.com" || h.endsWith(".netflix.com")
    }

    fun isNetflixWatchUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        if (!isNetflixHost(host)) return false
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }
        return segments.firstOrNull()?.lowercase() == "watch" &&
            segments.getOrNull(1)?.all { it.isDigit() } == true
    }

    fun isNetflixAuthUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!isNetflixHost(uri.host)) return false
        val path = uri.rawPath.orEmpty().lowercase()
        return path.contains("/login") ||
            path.contains("/signup") ||
            path.contains("/clearcookies") ||
            path.contains("/loginhelp")
    }

    /**
     * Extracts a canonical `https://www.netflix.com/watch/<id>` URL when Netflix mobile web tries
     * to hand off playback via `nflx://` or `intent://` deep links.
     */
    fun extractNetflixWatchUrlFromDeepLink(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val lower = rawUrl.lowercase()
        if (!lower.startsWith("nflx://") && !lower.startsWith("intent://")) return null
        if (!lower.contains("netflix")) return null
        val match = Regex("""/(?:watch|title)/(\d{4,16})""", RegexOption.IGNORE_CASE).find(rawUrl)
        val id = match?.groupValues?.getOrNull(1) ?: return null
        return "https://www.netflix.com/watch/$id"
    }

    fun isYouTubeVideoUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        return extractYouTubeVideoId(uri, host) != null
    }

    private fun extractNetflixTitleId(uri: URI, host: String): String? {
        if (!isNetflixHost(host)) return null
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }
        val first = segments.firstOrNull()?.lowercase()
        if (first == "watch" || first == "title") {
            return segments.getOrNull(1)?.takeIf { it.length in 4..16 && it.all(Char::isDigit) }
        }
        return null
    }

    fun extractFirstHttpUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val regex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
        return regex.find(text)?.value?.trimEnd('.', ',', ')', ']', '!')
    }

    private fun extractYouTubeVideoId(uri: URI, host: String): String? {
        if (!isYouTubeHost(host)) return null
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }

        if (host == "youtu.be") {
            return segments.firstOrNull()?.takeIf { isValidVideoId(it) }
        }

        val first = segments.firstOrNull()?.lowercase()
        return when (first) {
            "watch" -> extractQueryParam(uri.rawQuery, "v")?.takeIf { isValidVideoId(it) }
            "shorts", "live", "embed", "v" -> segments.getOrNull(1)?.takeIf { isValidVideoId(it) }
            else -> extractQueryParam(uri.rawQuery, "v")?.takeIf { isValidVideoId(it) }
        }
    }

    private fun isValidVideoId(candidate: String): Boolean {
        return candidate.length in 6..20 && candidate.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    private fun extractQueryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        rawQuery.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            if (k == key && idx >= 0) {
                return runCatching {
                    URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                }.getOrNull()
            }
        }
        return null
    }
}
