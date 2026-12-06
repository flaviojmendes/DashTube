/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.iptv

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Process-wide IPTV playlist and channel store backed by a streaming line-delimited cache (TSV)
 * so massive provider M3U playlists (100,000+ channels) save and load with minimal heap overhead
 * and zero OutOfMemoryError crashes.
 */
object IptvRepository {

    private const val PREFS_NAME = "iptv_prefs"
    private const val KEY_PLAYLISTS = "playlists_json"
    private const val KEY_FAVORITES = "favorite_channel_urls"
    private const val IPTV_CACHE_DIR = "iptv_playlists"
    private const val IO_BUFFER_BYTES = 32 * 1024

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val _playlists = MutableStateFlow<List<IptvPlaylist>>(emptyList())
    val playlists: StateFlow<List<IptvPlaylist>> = _playlists.asStateFlow()

    private val _channels = MutableStateFlow<List<IptvChannel>>(emptyList())
    val channels: StateFlow<List<IptvChannel>> = _channels.asStateFlow()

    private val _groups = MutableStateFlow<List<String>>(emptyList())
    val groups: StateFlow<List<String>> = _groups.asStateFlow()

    private val _categories = MutableStateFlow<List<IptvCategory>>(emptyList())
    val categories: StateFlow<List<IptvCategory>> = _categories.asStateFlow()

    private val _isRefreshingCategories = MutableStateFlow(false)
    val isRefreshingCategories: StateFlow<Boolean> = _isRefreshingCategories.asStateFlow()

    private val _favoriteUrls = MutableStateFlow<Set<String>>(emptySet())
    val favoriteUrls: StateFlow<Set<String>> = _favoriteUrls.asStateFlow()

    @Volatile
    private var isInitialized = false

    suspend fun ensureLoaded(context: Context) {
        if (isInitialized) return
        val appContext = context.applicationContext
        var playlistsNeedingUpgrade: List<IptvPlaylist> = emptyList()
        withContext(Dispatchers.IO) {
            if (isInitialized) return@withContext
            val storedPlaylists = loadPlaylistsMeta(appContext)
            val storedFavs = loadFavorites(appContext)
            val allChannels = ArrayList<IptvChannel>()
            storedPlaylists.forEach { playlist ->
                allChannels.addAll(loadChannelsCache(appContext, playlist.id))
            }
            _playlists.value = storedPlaylists
            _channels.value = allChannels
            publishGroupsAndCategories(allChannels)
            _favoriteUrls.value = storedFavs
            isInitialized = true

            // If an existing playlist used bare `type=m3u` and has no categories, auto-upgrade
            // to `type=m3u_plus` so the provider returns full group-title categories automatically.
            if (_categories.value.isEmpty()) {
                playlistsNeedingUpgrade = storedPlaylists.filter { pl ->
                    val src = pl.sourceUrl ?: return@filter false
                    upgradeToM3uPlusIfApplicable(src) != src
                }
            }
        }
        if (playlistsNeedingUpgrade.isNotEmpty()) {
            _isRefreshingCategories.value = true
            try {
                playlistsNeedingUpgrade.forEach { pl ->
                    refreshPlaylist(appContext, pl.id)
                }
            } finally {
                _isRefreshingCategories.value = false
            }
        }
    }

    suspend fun addPlaylistFromUrl(
        context: Context,
        name: String,
        url: String
    ): Result<IptvPlaylist> = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext
            ensureLoaded(appContext)

            val cleanUrl = url.trim()
            if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
                !cleanUrl.startsWith("https://", ignoreCase = true)
            ) {
                return@withContext Result.failure(IllegalArgumentException("Enter a valid http:// or https:// M3U URL"))
            }

            val playlistId = UUID.randomUUID().toString()
            val displayName = name.trim().ifBlank { deriveNameFromUrl(cleanUrl) }

            val (effectiveUrl, parsedChannels) = fetchWithM3uPlusUpgrade(cleanUrl, playlistId)
                .getOrElse { return@withContext Result.failure(it) }
            if (parsedChannels.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("No playable channels found in this M3U playlist"))
            }

            val compactChannels = stripUnusedLogosForMemory(parsedChannels)
            val playlist = IptvPlaylist(
                id = playlistId,
                name = displayName,
                sourceUrl = effectiveUrl,
                lastUpdatedMs = System.currentTimeMillis(),
                channelCount = compactChannels.size
            )

            saveChannelsCacheStreaming(appContext, playlistId, compactChannels)
            val updatedPlaylists = _playlists.value + playlist
            savePlaylistsMeta(appContext, updatedPlaylists)
            val combinedChannels = _channels.value + compactChannels
            _playlists.value = updatedPlaylists
            _channels.value = combinedChannels
            publishGroupsAndCategories(combinedChannels)
            Result.success(playlist)
        } catch (oom: OutOfMemoryError) {
            System.gc()
            Result.failure(IllegalStateException("Playlist is too large for available device memory"))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun addPlaylistFromUri(
        context: Context,
        name: String,
        uri: Uri
    ): Result<IptvPlaylist> = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext
            ensureLoaded(appContext)

            val playlistId = UUID.randomUUID().toString()
            val displayName = name.trim().ifBlank { "Local Playlist" }

            val parsedChannels = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    M3uParser.parse(InputStreamReader(stream, StandardCharsets.UTF_8), playlistId)
                } ?: throw IllegalStateException("Unable to read selected file")
            }.getOrElse { return@withContext Result.failure(it) }

            if (parsedChannels.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("No playable channels found in this M3U file"))
            }

            val compactChannels = stripUnusedLogosForMemory(parsedChannels)
            val playlist = IptvPlaylist(
                id = playlistId,
                name = displayName,
                sourceUrl = null,
                lastUpdatedMs = System.currentTimeMillis(),
                channelCount = compactChannels.size
            )

            saveChannelsCacheStreaming(appContext, playlistId, compactChannels)
            val updatedPlaylists = _playlists.value + playlist
            savePlaylistsMeta(appContext, updatedPlaylists)
            val combinedChannels = _channels.value + compactChannels
            _playlists.value = updatedPlaylists
            _channels.value = combinedChannels
            publishGroupsAndCategories(combinedChannels)
            Result.success(playlist)
        } catch (oom: OutOfMemoryError) {
            System.gc()
            Result.failure(IllegalStateException("Playlist file is too large for available memory"))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun refreshPlaylist(context: Context, playlistId: String): Result<IptvPlaylist> =
        withContext(Dispatchers.IO) {
            try {
                val appContext = context.applicationContext
                ensureLoaded(appContext)
                val existing = _playlists.value.firstOrNull { it.id == playlistId }
                    ?: return@withContext Result.failure(IllegalArgumentException("Playlist not found"))
                val sourceUrl = existing.sourceUrl
                    ?: return@withContext Result.failure(IllegalStateException("Local file playlists cannot be auto-refreshed"))

                val (effectiveUrl, parsedChannels) = fetchWithM3uPlusUpgrade(sourceUrl, playlistId)
                    .getOrElse { return@withContext Result.failure(it) }
                if (parsedChannels.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("Refreshed playlist contained no channels"))
                }

                val compactChannels = stripUnusedLogosForMemory(parsedChannels)
                val updated = existing.copy(
                    sourceUrl = effectiveUrl,
                    lastUpdatedMs = System.currentTimeMillis(),
                    channelCount = compactChannels.size
                )
                saveChannelsCacheStreaming(appContext, playlistId, compactChannels)

                val updatedPlaylists = _playlists.value.map { if (it.id == playlistId) updated else it }
                savePlaylistsMeta(appContext, updatedPlaylists)
                val combinedChannels = _channels.value.filterNot { it.playlistId == playlistId } + compactChannels
                _playlists.value = updatedPlaylists
                _channels.value = combinedChannels
                publishGroupsAndCategories(combinedChannels)
                Result.success(updated)
            } catch (oom: OutOfMemoryError) {
                System.gc()
                Result.failure(IllegalStateException("Playlist is too large for available memory"))
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun deletePlaylist(context: Context, playlistId: String) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        ensureLoaded(appContext)
        val updatedPlaylists = _playlists.value.filterNot { it.id == playlistId }
        savePlaylistsMeta(appContext, updatedPlaylists)
        tsvCacheFileFor(appContext, playlistId).delete()
        legacyJsonCacheFileFor(appContext, playlistId).delete()
        val remainingChannels = _channels.value.filterNot { it.playlistId == playlistId }
        _playlists.value = updatedPlaylists
        _channels.value = remainingChannels
        publishGroupsAndCategories(remainingChannels)
    }

    fun toggleFavorite(context: Context, streamUrl: String) {
        val updated = _favoriteUrls.value.toMutableSet()
        if (!updated.add(streamUrl)) {
            updated.remove(streamUrl)
        }
        _favoriteUrls.value = updated
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_FAVORITES, updated)
            .apply()
    }

    fun findAdjacentChannel(currentStreamUrl: String?, delta: Int): IptvChannel? {
        val list = _channels.value
        if (list.isEmpty()) return null
        if (currentStreamUrl.isNullOrBlank()) return list.first()
        val idx = list.indexOfFirst { it.streamUrl == currentStreamUrl }
        if (idx < 0) return list.first()
        val nextIdx = (idx + delta + list.size) % list.size
        return list[nextIdx]
    }

    private fun stripUnusedLogosForMemory(channels: List<IptvChannel>): List<IptvChannel> {
        // Large IPTV lists (>10k channels) often embed long logo URLs per channel (~15–30 MB heap).
        // DashTube renders lightweight monogram badges, so clearing unused logoUrl preserves RAM.
        if (channels.size < 2000) return channels
        return channels.map { ch ->
            if (ch.logoUrl != null) ch.copy(logoUrl = null) else ch
        }
    }

    private fun publishGroupsAndCategories(channels: List<IptvChannel>) {
        val counts = LinkedHashMap<String, Int>(128)
        for (ch in channels) {
            if (ch.group.isNotEmpty()) {
                counts[ch.group] = (counts[ch.group] ?: 0) + 1
            }
        }
        val categoriesList = counts.entries
            .map { IptvCategory(name = it.key, channelCount = it.value) }
        _categories.value = categoriesList
        _groups.value = categoriesList.map { it.name }
    }

    /**
     * Xtream Codes IPTV servers omit `group-title` categories when `type=m3u` is passed,
     * and include full categories when `type=m3u_plus` is requested.
     */
    internal fun upgradeToM3uPlusIfApplicable(url: String): String {
        val regex = Regex("""([?&]type=)m3u(?=(&|$))""", RegexOption.IGNORE_CASE)
        return regex.replace(url, "$1m3u_plus")
    }

    private fun fetchWithM3uPlusUpgrade(
        originalUrl: String,
        playlistId: String
    ): Result<Pair<String, List<IptvChannel>>> {
        val upgradedUrl = upgradeToM3uPlusIfApplicable(originalUrl)
        if (upgradedUrl != originalUrl) {
            val upgradedResult = fetchAndParseUrl(upgradedUrl, playlistId)
            val upgradedChannels = upgradedResult.getOrNull()
            if (!upgradedChannels.isNullOrEmpty()) {
                return Result.success(upgradedUrl to upgradedChannels)
            }
        }
        return fetchAndParseUrl(originalUrl, playlistId).map { originalUrl to it }
    }

    private fun fetchAndParseUrl(url: String, playlistId: String): Result<List<IptvChannel>> {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "DashTube/1.0 (Android)")
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} fetching playlist")
                }
                response.body.charStream().use { reader ->
                    M3uParser.parse(reader, playlistId)
                }
            }
        }
    }

    private fun deriveNameFromUrl(url: String): String {
        val fileName = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
        return fileName.takeIf { it.isNotBlank() && it.length <= 32 } ?: "IPTV Playlist"
    }

    private fun cacheDir(context: Context): File =
        File(context.filesDir, IPTV_CACHE_DIR).apply { if (!exists()) mkdirs() }

    private fun tsvCacheFileFor(context: Context, playlistId: String): File =
        File(cacheDir(context), "$playlistId.tsv")

    private fun legacyJsonCacheFileFor(context: Context, playlistId: String): File =
        File(cacheDir(context), "$playlistId.json")

    private fun loadPlaylistsMeta(context: Context): List<IptvPlaylist> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PLAYLISTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isNotBlank()) {
                        add(
                            IptvPlaylist(
                                id = id,
                                name = o.optString("name", "IPTV Playlist"),
                                sourceUrl = o.optString("sourceUrl").takeIf { it.isNotBlank() },
                                lastUpdatedMs = o.optLong("lastUpdatedMs"),
                                channelCount = o.optInt("channelCount")
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun savePlaylistsMeta(context: Context, playlists: List<IptvPlaylist>) {
        val arr = JSONArray()
        playlists.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("sourceUrl", p.sourceUrl.orEmpty())
                    put("lastUpdatedMs", p.lastUpdatedMs)
                    put("channelCount", p.channelCount)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLAYLISTS, arr.toString())
            .apply()
    }

    private fun loadFavorites(context: Context): Set<String> {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_FAVORITES, emptySet())
            ?.toSet()
            .orEmpty()
    }

    private fun sanitizeField(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
    }

    /**
     * Streams channels line-by-line to disk using a fixed 32 KB buffer (O(1) heap usage).
     */
    private fun saveChannelsCacheStreaming(context: Context, playlistId: String, channels: List<IptvChannel>) {
        val target = tsvCacheFileFor(context, playlistId)
        val tmp = File(target.parentFile, "${playlistId}.tsv.tmp")
        BufferedWriter(
            OutputStreamWriter(FileOutputStream(tmp), StandardCharsets.UTF_8),
            IO_BUFFER_BYTES
        ).use { writer ->
            for (ch in channels) {
                writer.write(sanitizeField(ch.id))
                writer.write('\t'.code)
                writer.write(sanitizeField(ch.name))
                writer.write('\t'.code)
                writer.write(sanitizeField(ch.streamUrl))
                writer.write('\t'.code)
                writer.write(sanitizeField(ch.group))
                writer.write('\t'.code)
                writer.write(sanitizeField(ch.userAgent))
                writer.write('\t'.code)
                writer.write(sanitizeField(ch.referrer))
                writer.newLine()
            }
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        legacyJsonCacheFileFor(context, playlistId).delete()
    }

    private fun loadChannelsCache(context: Context, playlistId: String): List<IptvChannel> {
        val tsvFile = tsvCacheFileFor(context, playlistId)
        if (tsvFile.exists()) {
            val result = ArrayList<IptvChannel>(256)
            val groupPool = HashMap<String, String>(64)
            val headerPool = HashMap<String, String>(16)

            runCatching {
                BufferedReader(
                    InputStreamReader(FileInputStream(tsvFile), StandardCharsets.UTF_8),
                    IO_BUFFER_BYTES
                ).useLines { lines ->
                    var idx = 0
                    for (line in lines) {
                        if (line.isEmpty()) continue
                        val parts = line.split('\t')
                        if (parts.size < 3) continue
                        val streamUrl = parts[2]
                        if (streamUrl.isEmpty()) continue
                        val rawGroup = parts.getOrNull(3).orEmpty()
                        val group = if (rawGroup.isEmpty()) "" else groupPool.getOrPut(rawGroup) { rawGroup }
                        val rawUa = parts.getOrNull(4)?.takeIf { it.isNotEmpty() }
                        val ua = rawUa?.let { headerPool.getOrPut(it) { it } }
                        val rawRef = parts.getOrNull(5)?.takeIf { it.isNotEmpty() }
                        val ref = rawRef?.let { headerPool.getOrPut(it) { it } }

                        result.add(
                            IptvChannel(
                                id = parts[0].ifEmpty { "${playlistId}_$idx" },
                                playlistId = playlistId,
                                name = parts[1].ifEmpty { "Channel ${idx + 1}" },
                                streamUrl = streamUrl,
                                group = group,
                                logoUrl = null,
                                userAgent = ua,
                                referrer = ref
                            )
                        )
                        idx++
                    }
                }
            }
            return result
        }

        // Fallback for any small legacy JSON cache file
        val jsonFile = legacyJsonCacheFileFor(context, playlistId)
        if (!jsonFile.exists() || jsonFile.length() > 8 * 1024 * 1024L) return emptyList()
        return runCatching {
            val arr = JSONArray(jsonFile.readText(StandardCharsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val streamUrl = o.optString("streamUrl")
                    if (streamUrl.isNotBlank()) {
                        add(
                            IptvChannel(
                                id = o.optString("id", "${playlistId}_$i"),
                                playlistId = playlistId,
                                name = o.optString("name", "Channel ${i + 1}"),
                                streamUrl = streamUrl,
                                group = o.optString("group"),
                                logoUrl = null,
                                userAgent = o.optString("userAgent").takeIf { it.isNotBlank() },
                                referrer = o.optString("referrer").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}
