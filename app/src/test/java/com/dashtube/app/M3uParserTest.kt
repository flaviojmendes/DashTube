/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app

import com.dashtube.app.iptv.IptvRepository
import com.dashtube.app.iptv.M3uParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uParserTest {

    @Test
    fun parsesStandardExtendedM3uWithGroupsAndHeaders() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="CNN.us" tvg-logo="https://img.example/cnn.png" group-title="News",CNN HD
            https://stream.example.com/live/cnn.m3u8
            #EXTINF:-1 group-title="Sports",ESPN, Live
            #EXTVLCOPT:http-user-agent=CustomPlayer/2.0
            #EXTVLCOPT:http-referrer=https://ref.example.com/
            https://stream.example.com/live/espn.ts
            #EXTINF:-1,Inline Headers Channel
            https://stream.example.com/live/inline.m3u8|User-Agent=PipeUA/1.0&Referer=https://pipe.example/
        """.trimIndent()

        val channels = M3uParser.parse(m3u, "pl1")
        assertEquals(3, channels.size)

        assertEquals("CNN HD", channels[0].name)
        assertEquals("News", channels[0].group)
        assertEquals("https://img.example/cnn.png", channels[0].logoUrl)
        assertEquals("https://stream.example.com/live/cnn.m3u8", channels[0].streamUrl)
        assertNull(channels[0].userAgent)

        assertEquals("ESPN, Live", channels[1].name)
        assertEquals("Sports", channels[1].group)
        assertEquals("CustomPlayer/2.0", channels[1].userAgent)
        assertEquals("https://ref.example.com/", channels[1].referrer)

        assertEquals("Inline Headers Channel", channels[2].name)
        assertEquals("https://stream.example.com/live/inline.m3u8", channels[2].streamUrl)
        assertEquals("PipeUA/1.0", channels[2].userAgent)
        assertEquals("https://pipe.example/", channels[2].referrer)
    }

    @Test
    fun ignoresUnsupportedSchemesAndDeduplicatesUrls() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1,Valid Channel
            https://stream.example.com/ch1.m3u8
            #EXTINF:-1,Duplicate Channel
            https://stream.example.com/ch1.m3u8
            #EXTINF:-1,Invalid Local Path
            /local/file/video.mp4
        """.trimIndent()

        val channels = M3uParser.parse(m3u, "pl2")
        assertEquals(1, channels.size)
        assertEquals("Valid Channel", channels[0].name)
    }

    @Test
    fun upgradesXtreamM3uTypeToM3uPlusForCategories() {
        assertEquals(
            "http://example.com/get.php?username=u&password=p&type=m3u_plus&output=ts",
            IptvRepository.upgradeToM3uPlusIfApplicable("http://example.com/get.php?username=u&password=p&type=m3u&output=ts")
        )
        assertEquals(
            "http://example.com/get.php?type=m3u_plus",
            IptvRepository.upgradeToM3uPlusIfApplicable("http://example.com/get.php?type=m3u_plus")
        )
    }

    @Test
    fun preservesPrecedingExtGrpWhenExtInfHasNoGroupTitle() {
        val m3u = """
            #EXTM3U
            #EXTGRP:Sports
            #EXTINF:-1,Match 1
            https://stream.example.com/live/m1.m3u8
        """.trimIndent()
        val channels = M3uParser.parse(m3u, "pl3")
        assertEquals(1, channels.size)
        assertEquals("Sports", channels[0].group)
    }
}
