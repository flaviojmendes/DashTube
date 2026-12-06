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
 * Self-contained built-in OTA updater backed directly by GitHub Releases.
 * Requires zero third-party updater apps: checks for a newer signed APK release,
 * streams it to app cache with progress reporting, and invokes Android's system
 * package installer via [FileProvider].
 */
object InAppUpdater {

    sealed class InstallOutcome {
        data object InstallerLaunched : InstallOutcome()
        data object PermissionRequested : InstallOutcome()
        data class Failed(val message: String) : InstallOutcome()
    }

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
        release: VersionFetcher.ReleaseInfo,
        onProgress: (Int) -> Unit = {}
    ): InstallOutcome = withContext(Dispatchers.IO) {
        val downloadUrl = release.apkDownloadUrl
        if (downloadUrl.isNullOrBlank()) {
            withContext(Dispatchers.Main) {
                openFallbackUrl(context, release.htmlUrl)
            }
            return@withContext InstallOutcome.InstallerLaunched
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            withContext(Dispatchers.Main) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(settingsIntent) }
            }
            return@withContext InstallOutcome.PermissionRequested
        }

        try {
            val updatesDir = File(context.cacheDir, "updates").apply {
                mkdirs()
                listFiles()?.forEach { it.delete() }
            }
            val safeTag = release.tagName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val apkFile = File(updatesDir, "DashTube-$safeTag.apk")
            val request = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "DashTube-Updater")
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext InstallOutcome.Failed("Download failed (HTTP ${response.code})")
                }
                val body = response.body
                val totalBytes = body.contentLength()
                var downloadedBytes = 0L
                var lastReportedPercent = -1

                apkFile.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0L) {
                                val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastReportedPercent) {
                                    lastReportedPercent = pct
                                    withContext(Dispatchers.Main) { onProgress(pct) }
                                }
                            }
                        }
                    }
                }
            }

            if (!apkFile.exists() || apkFile.length() <= 0L) {
                return@withContext InstallOutcome.Failed("Downloaded APK is empty")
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
            InstallOutcome.InstallerLaunched
        } catch (e: Exception) {
            InstallOutcome.Failed(e.message ?: "Update download failed")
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
