/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.ui.compose.screens.version

import android.app.Activity
import com.dashtube.app.AppConstants
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object VersionFetcher {

    data class ReleaseInfo(
        val tagName: String,
        val htmlUrl: String,
        val apkDownloadUrl: String?
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun fetchLatestReleaseSync(): ReleaseInfo? {
        val request = Request.Builder()
            .url(AppConstants.GITHUB_RELEASES_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "DashTube-Updater")
            .build()

        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim()
                if (tag.isEmpty()) return@use null
                val htmlUrl = json.optString("html_url").trim()
                    .ifEmpty { AppConstants.GITHUB_RELEASES_PAGE_URL }

                var apkUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name")
                        val downloadUrl = asset.optString("browser_download_url")
                        if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                            if (!name.contains("debug", ignoreCase = true) || apkUrl == null) {
                                apkUrl = downloadUrl
                            }
                        }
                    }
                }
                ReleaseInfo(tagName = tag, htmlUrl = htmlUrl, apkDownloadUrl = apkUrl)
            }
        }.getOrNull()
    }

    fun isNewerVersion(latestTag: String, installedVersion: String): Boolean {
        val latestParts = parseVersionParts(latestTag)
        val installedParts = parseVersionParts(installedVersion)
        if (latestParts.isEmpty() || installedParts.isEmpty()) {
            return latestTag.trim().removePrefix("v") != installedVersion.trim().removePrefix("v")
        }
        val maxLen = maxOf(latestParts.size, installedParts.size)
        for (i in 0 until maxLen) {
            val l = latestParts.getOrElse(i) { 0 }
            val c = installedParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split('.').mapNotNull { it.toIntOrNull() }
    }

    fun fetchLatestVersion(
        activity: Activity,
        onSuccess: (latestUrl: String, tagName: String) -> Unit,
        onError: () -> Unit
    ) {
        Thread {
            val info = fetchLatestReleaseSync()
            activity.runOnUiThread {
                if (info != null) {
                    onSuccess(info.apkDownloadUrl ?: info.htmlUrl, info.tagName)
                } else {
                    onError()
                }
            }
        }.start()
    }
}
