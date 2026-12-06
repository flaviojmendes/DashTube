/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.iptv

import java.io.BufferedReader
import java.io.Reader
import java.io.StringReader

/**
 * Streaming, forgiving parser for standard and extended IPTV M3U/M3U8 playlists.
 *
 * Supports `#EXTINF` attributes (`tvg-name`, `tvg-logo`, `group-title`, `http-user-agent`,
 * `http-referrer`), `#EXTGRP`, `#EXTVLCOPT:http-user-agent=...`, `#EXTVLCOPT:http-referrer=...`,
 * inline pipe headers (`url|User-Agent=...&Referer=...`), UTF-8 BOM, and large multi-thousand
 * channel playlists without excessive allocations.
 */
object M3uParser {

    private val ATTRIBUTE_REGEX = Regex("""([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s,]+))""")

    fun parse(content: String, playlistId: String): List<IptvChannel> {
        return parse(StringReader(content), playlistId)
    }

    fun parse(reader: Reader, playlistId: String): List<IptvChannel> {
        val channels = ArrayList<IptvChannel>(256)
        val seenUrlHashes = HashSet<Long>(256)
        val groupPool = HashMap<String, String>(64)
        val headerPool = HashMap<String, String>(16)

        fun internGroup(value: String): String {
            if (value.isEmpty()) return ""
            return groupPool.getOrPut(value) { value }
        }

        fun internHeader(value: String?): String? {
            if (value.isNullOrEmpty()) return null
            return headerPool.getOrPut(value) { value }
        }

        var pendingName: String? = null
        var pendingGroup = ""
        var pendingLogo: String? = null
        var pendingUserAgent: String? = null
        var pendingReferrer: String? = null
        var index = 0

        BufferedReader(reader, 32 * 1024).useLines { lines ->
            for (rawLine in lines) {
                val line = rawLine.trim().removePrefix("\uFEFF")
                if (line.isEmpty()) continue

                when {
                    line.startsWith("#EXTM3U", ignoreCase = true) -> {
                        continue
                    }

                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        val commaIndex = findMetadataTitleSeparator(line)
                        val headerPart = if (commaIndex >= 0) line.substring(0, commaIndex) else line
                        val titlePart = if (commaIndex >= 0) line.substring(commaIndex + 1).trim() else ""

                        val attrs = parseAttributes(headerPart)
                        pendingName = titlePart.ifBlank { attrs["tvg-name"].orEmpty() }
                        val attrGroup = (
                            attrs["group-title"]
                                ?: attrs["tvg-group"]
                                ?: attrs["group"]
                                ?: attrs["category"]
                            ).orEmpty().trim()
                        if (attrGroup.isNotEmpty()) {
                            pendingGroup = internGroup(attrGroup)
                        }
                        pendingLogo = attrs["tvg-logo"]?.trim()?.takeIf { it.isNotEmpty() }
                        pendingUserAgent = internHeader(attrs["http-user-agent"]?.trim()?.takeIf { it.isNotEmpty() })
                        pendingReferrer = internHeader(attrs["http-referrer"]?.trim()?.takeIf { it.isNotEmpty() })
                    }

                    line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                        val grp = line.substringAfter(':').trim()
                        if (grp.isNotEmpty()) {
                            pendingGroup = internGroup(grp)
                        }
                    }

                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val opt = line.substringAfter(':').trim()
                        when {
                            opt.startsWith("http-user-agent=", ignoreCase = true) -> {
                                pendingUserAgent = internHeader(opt.substringAfter('=').trim().takeIf { it.isNotEmpty() })
                            }
                            opt.startsWith("http-referrer=", ignoreCase = true) -> {
                                pendingReferrer = internHeader(opt.substringAfter('=').trim().takeIf { it.isNotEmpty() })
                            }
                        }
                    }

                    line.startsWith("#") -> {
                        continue
                    }

                    else -> {
                        val (cleanUrl, inlineUa, inlineRef) = splitInlineHeaders(line)
                        if (isSupportedStreamUrl(cleanUrl) && seenUrlHashes.add(urlFingerprint(cleanUrl))) {
                            val resolvedName = pendingName?.trim()?.takeIf { it.isNotEmpty() }
                                ?: fallbackNameFromUrl(cleanUrl, index + 1)
                            val resolvedGroup = if (pendingGroup.isNotEmpty()) {
                                pendingGroup
                            } else {
                                internGroup(inferFallbackGroup(cleanUrl))
                            }
                            val id = "${playlistId}_$index"
                            channels.add(
                                IptvChannel(
                                    id = id,
                                    playlistId = playlistId,
                                    name = resolvedName,
                                    streamUrl = cleanUrl,
                                    group = resolvedGroup,
                                    logoUrl = pendingLogo,
                                    userAgent = internHeader(inlineUa) ?: pendingUserAgent,
                                    referrer = internHeader(inlineRef) ?: pendingReferrer
                                )
                            )
                            index++
                        }
                        pendingName = null
                        pendingGroup = ""
                        pendingLogo = null
                        pendingUserAgent = null
                        pendingReferrer = null
                    }
                }
            }
        }
        return channels
    }

    private fun urlFingerprint(url: String): Long {
        // 64-bit FNV-1a hash to deduplicate massive playlists without retaining a duplicate String set.
        var hash = -3750763034362895579L
        for (i in url.indices) {
            hash = hash xor url[i].code.toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    private fun findMetadataTitleSeparator(line: String): Int {
        var inQuotes = false
        var quoteChar = '"'
        for (i in line.indices) {
            val ch = line[i]
            if (inQuotes) {
                if (ch == quoteChar) inQuotes = false
            } else {
                when (ch) {
                    '"', '\'' -> {
                        inQuotes = true
                        quoteChar = ch
                    }
                    ',' -> return i
                }
            }
        }
        return -1
    }

    private fun parseAttributes(header: String): Map<String, String> {
        val result = HashMap<String, String>()
        ATTRIBUTE_REGEX.findAll(header).forEach { match ->
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2].ifEmpty {
                match.groupValues[3].ifEmpty { match.groupValues[4] }
            }
            result[key] = value
        }
        return result
    }

    private fun splitInlineHeaders(raw: String): Triple<String, String?, String?> {
        val pipeIdx = raw.indexOf('|')
        if (pipeIdx < 0) return Triple(raw, null, null)

        val url = raw.substring(0, pipeIdx).trim()
        val headerStr = raw.substring(pipeIdx + 1)
        var ua: String? = null
        var ref: String? = null
        headerStr.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val key = pair.substring(0, eq).trim().lowercase()
                val value = pair.substring(eq + 1).trim()
                if (value.isNotEmpty()) {
                    when (key) {
                        "user-agent", "http-user-agent" -> ua = value
                        "referer", "referrer", "http-referrer" -> ref = value
                    }
                }
            }
        }
        return Triple(url, ua, ref)
    }

    private fun isSupportedStreamUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("rtsp://") ||
            lower.startsWith("rtmp://")
    }

    private fun inferFallbackGroup(url: String): String {
        val lower = url.lowercase()
        return when {
            "/movie/" in lower -> "Movies"
            "/series/" in lower -> "Series"
            "/live/" in lower -> "Live TV"
            else -> ""
        }
    }

    private fun fallbackNameFromUrl(url: String, ordinal: Int): String {
        val lastSegment = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
        return lastSegment.takeIf { it.isNotBlank() } ?: "Channel $ordinal"
    }
}
