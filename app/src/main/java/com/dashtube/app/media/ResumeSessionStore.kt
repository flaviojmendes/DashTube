/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.media

import android.content.Context
import com.dashtube.app.car.CarPlaybackBridge

/**
 * Persists the last active IPTV channel or YouTube watch position so DashTube can
 * automatically resume right where you left off when returning to parked video mode.
 */
object ResumeSessionStore {

    private const val PREFS_NAME = "dashtube_resume_session"
    private const val KEY_TYPE = "type"
    private const val KEY_URL = "url"
    private const val KEY_TITLE = "title"
    private const val KEY_POSITION_SEC = "position_sec"
    private const val KEY_SAVED_AT_MS = "saved_at_ms"

    private const val TYPE_IPTV = "IPTV"
    private const val TYPE_YOUTUBE = "YOUTUBE"
    private const val MAX_RESUME_AGE_MS = 12L * 60L * 60L * 1000L // 12 hours

    sealed class ResumeTarget {
        data class Iptv(val streamUrl: String, val channelName: String) : ResumeTarget()
        data class YouTube(val watchUrlWithTime: String, val title: String) : ResumeTarget()
    }

    fun saveIptv(context: Context, streamUrl: String, channelName: String) {
        if (streamUrl.isBlank()) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TYPE, TYPE_IPTV)
            .putString(KEY_URL, streamUrl)
            .putString(KEY_TITLE, channelName)
            .putInt(KEY_POSITION_SEC, 0)
            .putLong(KEY_SAVED_AT_MS, System.currentTimeMillis())
            .apply()
    }

    fun saveYouTube(context: Context, videoUrl: String, title: String, positionSeconds: Int) {
        val isYouTube = CarPlaybackBridge.isYouTubeVideoUrl(videoUrl)
        val isNetflix = CarPlaybackBridge.isNetflixWatchUrl(videoUrl)
        if (!isYouTube && !isNetflix) return
        val normalizedBase = CarPlaybackBridge.normalizeCastUrl(videoUrl) ?: return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TYPE, TYPE_YOUTUBE)
            .putString(KEY_URL, normalizedBase)
            .putString(KEY_TITLE, title)
            .putInt(KEY_POSITION_SEC, if (isYouTube) positionSeconds.coerceAtLeast(0) else 0)
            .putLong(KEY_SAVED_AT_MS, System.currentTimeMillis())
            .apply()
    }

    fun loadRecent(context: Context, nowMs: Long = System.currentTimeMillis()): ResumeTarget? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedAt = prefs.getLong(KEY_SAVED_AT_MS, 0L)
        if (savedAt <= 0L || (nowMs - savedAt) > MAX_RESUME_AGE_MS) return null
        val type = prefs.getString(KEY_TYPE, null) ?: return null
        val url = prefs.getString(KEY_URL, null)?.takeIf { it.isNotBlank() } ?: return null
        val title = prefs.getString(KEY_TITLE, "").orEmpty()
        val positionSec = prefs.getInt(KEY_POSITION_SEC, 0)

        return when (type) {
            TYPE_IPTV -> ResumeTarget.Iptv(streamUrl = url, channelName = title)
            TYPE_YOUTUBE -> ResumeTarget.YouTube(
                watchUrlWithTime = buildResumeYouTubeUrl(url, positionSec),
                title = title
            )
            else -> null
        }
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    internal fun buildResumeYouTubeUrl(baseWatchUrl: String, positionSeconds: Int): String {
        val cleanWithoutTime = baseWatchUrl
            .replace(Regex("""([?&])t=[^&]*&?""")) { match ->
                if (match.groupValues[1] == "?") "?" else "&"
            }
            .trimEnd('?', '&')
        if (positionSeconds < 5) return cleanWithoutTime
        val separator = if ('?' in cleanWithoutTime) '&' else '?'
        return "${cleanWithoutTime}${separator}t=${positionSeconds}s"
    }
}
