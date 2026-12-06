/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app

import com.dashtube.app.media.ResumeSessionStore
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeSessionStoreTest {

    @Test
    fun appendsTimestampWhenPositionIsMeaningful() {
        val result = ResumeSessionStore.buildResumeYouTubeUrl(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            125
        )
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=125s", result)
    }

    @Test
    fun replacesExistingTimestampCleanly() {
        val result = ResumeSessionStore.buildResumeYouTubeUrl(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=10s",
            240
        )
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=240s", result)
    }

    @Test
    fun omitsTimestampNearBeginningOfVideo() {
        val result = ResumeSessionStore.buildResumeYouTubeUrl(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=2s",
            2
        )
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", result)
    }
}
