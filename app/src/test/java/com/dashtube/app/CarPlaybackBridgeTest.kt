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

package com.dashtube.app

import com.dashtube.app.car.CarPlaybackBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlaybackBridgeTest {

    @Test
    fun normalizesShortYouTubeLinksWithTimestamp() {
        val result = CarPlaybackBridge.normalizeCastUrl("https://youtu.be/dQw4w9WgXcQ?t=42")
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42", result)
    }

    @Test
    fun normalizesDesktopWatchAndShortsUrls() {
        assertEquals(
            "https://m.youtube.com/watch?v=abc123XYZ_9",
            CarPlaybackBridge.normalizeCastUrl("https://www.youtube.com/watch?v=abc123XYZ_9&feature=share")
        )
        assertEquals(
            "https://m.youtube.com/watch?v=abc123XYZ_9",
            CarPlaybackBridge.normalizeCastUrl("https://youtube.com/shorts/abc123XYZ_9?si=test")
        )
    }

    @Test
    fun detectsYouTubeVideoUrlsAccurately() {
        assertTrue(CarPlaybackBridge.isYouTubeVideoUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(CarPlaybackBridge.isYouTubeVideoUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertFalse(CarPlaybackBridge.isYouTubeVideoUrl("https://m.youtube.com/"))
        assertFalse(CarPlaybackBridge.isYouTubeVideoUrl("https://m.youtube.com/results?search_query=lofi"))
    }

    @Test
    fun extractsFirstUrlFromSharedText() {
        val shared = "Check out this video! https://youtu.be/dQw4w9WgXcQ?si=12345"
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=12345", CarPlaybackBridge.extractFirstHttpUrl(shared))
        assertNull(CarPlaybackBridge.extractFirstHttpUrl("no links here"))
    }

    @Test
    fun queuesPendingVideoWhenCarSessionInactive() {
        CarPlaybackBridge.setCarSessionActive(false)
        CarPlaybackBridge.consumePendingVideoUrl()
        val cast = CarPlaybackBridge.playVideoOnCar("https://youtu.be/dQw4w9WgXcQ")
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", cast)
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", CarPlaybackBridge.consumePendingVideoUrl())
        assertNull(CarPlaybackBridge.consumePendingVideoUrl())
    }

    @Test
    fun ignoresYouTubeStateUpdatesWhileIptvIsActive() {
        CarPlaybackBridge.setCarSessionActive(true)
        CarPlaybackBridge.updateIptvPlaybackState(
            CarPlaybackBridge.CarPlaybackState(
                title = "ESPN HD",
                channel = "Sports",
                videoUrl = "https://example.com/live.m3u8",
                isPlaying = true,
                isIptvMode = true
            )
        )
        CarPlaybackBridge.updateYouTubePlaybackState(
            CarPlaybackBridge.CarPlaybackState(
                title = "Stale YouTube Video",
                videoUrl = "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
                isPlaying = true,
                isIptvMode = false
            )
        )
        val current = CarPlaybackBridge.playbackState.value
        assertTrue(current.isIptvMode)
        assertEquals("ESPN HD", current.title)
        CarPlaybackBridge.setIptvActive(false)
        CarPlaybackBridge.setCarSessionActive(false)
    }

    @Test
    fun expiresStalePendingVideoUrlAfterTimeout() {
        CarPlaybackBridge.setCarSessionActive(false)
        CarPlaybackBridge.consumePendingVideoUrl()
        CarPlaybackBridge.playVideoOnCar("https://youtu.be/dQw4w9WgXcQ")
        val expired = CarPlaybackBridge.consumePendingVideoUrl(System.currentTimeMillis() + 60_000L)
        assertNull(expired)
    }

    @Test
    fun normalizesAndDetectsNetflixUrls() {
        assertEquals(
            "https://www.netflix.com/watch/80192098",
            CarPlaybackBridge.normalizeCastUrl("https://www.netflix.com/title/80192098?s=a&trkid=123")
        )
        assertEquals(
            "https://www.netflix.com/watch/80192098",
            CarPlaybackBridge.normalizeCastUrl("https://www.netflix.com/watch/80192098?trackId=200257859")
        )
        assertTrue(CarPlaybackBridge.isNetflixHost("www.netflix.com"))
        assertTrue(CarPlaybackBridge.isNetflixWatchUrl("https://www.netflix.com/watch/80192098"))
        assertFalse(CarPlaybackBridge.isNetflixWatchUrl("https://www.netflix.com/browse"))
        assertTrue(CarPlaybackBridge.isNetflixAuthUrl("https://www.netflix.com/br/login?nextpage=%2Fbrowse"))
        assertTrue(CarPlaybackBridge.isNetflixAuthUrl("https://www.netflix.com/clearcookies"))
        assertFalse(CarPlaybackBridge.isNetflixAuthUrl("https://www.netflix.com/browse"))
        assertEquals(
            "https://www.netflix.com/watch/80192098",
            CarPlaybackBridge.extractNetflixWatchUrlFromDeepLink("nflx://www.netflix.com/watch/80192098?trkid=1")
        )
        assertEquals(
            "https://www.netflix.com/watch/80192098",
            CarPlaybackBridge.extractNetflixWatchUrlFromDeepLink("intent://www.netflix.com/title/80192098#Intent;scheme=https;end")
        )
        assertNull(CarPlaybackBridge.extractNetflixWatchUrlFromDeepLink("https://www.netflix.com/watch/80192098"))
    }
}
