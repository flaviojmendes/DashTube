/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dashtube.app.BuildConfig
import com.dashtube.app.ui.compose.screens.version.VersionFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Lightweight in-app OTA updater backed by GitHub Releases.
 * Checks for a newer signed APK release, downloads it into app cache, and launches
 * Android's system package installer via [FileProvider].
 */
object InAppUpdater {

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkForUpdate(): VersionFetcher.ReleaseInfo? = withContext(Dispatchers.IO) {
        val latest = VersionFetcher.fetchLatestReleaseSync() ?: return@withContext null
        if (VersionFetcher.isNewerVersion(latest.tagName, BuildConfig.VERSION_NAME)) {
            latest
        } else {
            null
        }
    }

    suspend fun downloadAndInstall(
        context: Context,
        release: VersionFetcher.ReleaseInfo
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val downloadUrl = release.apkDownloadUrl
        if (downloadUrl.isNullOrBlank()) {
            withContext(Dispatchers.Main) {
                openFallbackUrl(context, release.htmlUrl)
            }
            return@withContext Result.success(Unit)
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            withContext(Dispatchers.Main) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(settingsIntent) }
            }
            return@withContext Result.failure(
                IllegalStateException("Allow 'Install unknown apps' for DashTube, then tap Update again.")
            )
        }

        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(updatesDir, "DashTube-${release.tagName}.apk")
            val request = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "DashTube-Updater")
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${response.code})")
                }
                val body = response.body ?: throw IllegalStateException("Empty APK response")
                apkFile.outputStream().use { out ->
                    body.byteStream().copyTo(out)
                }
            }

            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            withContext(Dispatchers.Main) {
                context.startActivity(installIntent)
            }
        }
    }

    private fun openFallbackUrl(context: Context, url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
