/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.remote

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.car.CarPlaybackBridge.CarRemoteCommand
import com.dashtube.app.car.NetflixCarEnhancer
import com.dashtube.app.car.YouTubeCarEnhancer
import com.dashtube.app.iptv.IptvChannel
import com.dashtube.app.iptv.IptvRepository
import com.dashtube.app.onboarding.OnboardingPreferences
import com.dashtube.app.onboarding.OnboardingScreen
import com.dashtube.app.onboarding.OnboardingStatus
import com.dashtube.app.ui.compose.screens.version.VersionFetcher
import com.dashtube.app.update.InAppUpdater
import com.dashtube.app.web.UserAgentManager
import com.dashtube.app.web.WebScripts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Phone-side YouTube & Live TV hub (`DashTube` on phone / `DashTube Remote` while connected to Android Auto).
 *
 * - Runs in an independent task (`taskAffinity="com.dashtube.app.remote"`) on the phone display so
 *   controlling videos or Live TV never interrupts the Android Auto head unit.
 * - When connected to Android Auto, tapping any YouTube video or TV channel casts it instantly to the car.
 * - When not connected to Android Auto, plays YouTube and IPTV channels right on your phone so you can
 *   manage playlists and test streams anytime.
 */
class PhoneRemoteActivity : AppCompatActivity() {

    private enum class RemoteTab { YOUTUBE, NETFLIX, TV }

    private var remoteWebView: WebView? = null
    private var netflixWebView: WebView? = null
    private var hasInitializedNetflix by mutableStateOf(false)
    private var selectedTab by mutableStateOf(RemoteTab.YOUTUBE)
    private var autoCastEnabled by mutableStateOf(true)
    private var localPreviewChannel by mutableStateOf<IptvChannel?>(null)
    private var openAddM3uSignal by mutableIntStateOf(0)
    private var feedbackBannerText by mutableStateOf<String?>(null)
    private var feedbackCounter by mutableIntStateOf(0)
    private var availableUpdate by mutableStateOf<VersionFetcher.ReleaseInfo?>(null)
    private var isDownloadingUpdate by mutableStateOf(false)
    private var updateDownloadPercent by mutableIntStateOf(0)
    private var resumeUpdateAfterPermissionGrant: Boolean = false
    private var showOnboarding by mutableStateOf(false)
    private var onboardingStatus by mutableStateOf(
        OnboardingStatus(
            notificationsGranted = false,
            otaInstallGranted = false,
            batteryUnrestricted = false
        )
    )

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshOnboardingStatus()
    }

    private val importM3uFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val fileName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.').orEmpty()
            val result = IptvRepository.addPlaylistFromUri(this@PhoneRemoteActivity, fileName, uri)
            result.onSuccess { pl ->
                showFeedback("Imported ${pl.name} (${pl.channelCount} channels)")
            }.onFailure { err ->
                showFeedback(err.message ?: "Failed to import M3U file")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        showOnboarding = !OnboardingPreferences.isCompleted(this)
        refreshOnboardingStatus()

        lifecycleScope.launch {
            IptvRepository.ensureLoaded(this@PhoneRemoteActivity)
        }
        lifecycleScope.launch {
            availableUpdate = InAppUpdater.checkForUpdate()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (showOnboarding) {
                    if (OnboardingPreferences.isCompleted(this@PhoneRemoteActivity)) {
                        showOnboarding = false
                    } else {
                        finish()
                    }
                    return
                }
                if (selectedTab == RemoteTab.TV) {
                    if (localPreviewChannel != null) {
                        localPreviewChannel = null
                    } else {
                        selectedTab = RemoteTab.YOUTUBE
                    }
                    return
                }
                if (selectedTab == RemoteTab.NETFLIX) {
                    val nwv = netflixWebView
                    if (nwv != null && nwv.canGoBack()) {
                        nwv.goBack()
                    } else {
                        selectedTab = RemoteTab.YOUTUBE
                    }
                    return
                }
                val wv = remoteWebView
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    finish()
                }
            }
        })

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color.Black, surface = Color.Black)) {
                if (showOnboarding) {
                    OnboardingScreen(
                        context = this@PhoneRemoteActivity,
                        status = onboardingStatus,
                        onRequestNotifications = {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onOpenOtaInstallPermission = {
                            runCatching {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:$packageName")
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        onOpenBatterySettings = {
                            runCatching {
                                startActivity(
                                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }.onFailure {
                                runCatching {
                                    startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:$packageName")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        },
                        onImportM3uFile = {
                            importM3uFileLauncher.launch(arrayOf("*/*"))
                        },
                        onFinish = { openLiveTv ->
                            OnboardingPreferences.setCompleted(this@PhoneRemoteActivity, true)
                            selectedTab = if (openLiveTv) RemoteTab.TV else RemoteTab.YOUTUBE
                            showOnboarding = false
                        }
                    )
                } else {
                    PhoneRemoteScreen()
                }
            }
        }
    }

    private fun refreshOnboardingStatus() {
        val notifGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        val otaGranted = packageManager.canRequestPackageInstalls()
        val pm = getSystemService(PowerManager::class.java)
        val batteryOk = pm?.isIgnoringBatteryOptimizations(packageName) == true
        onboardingStatus = OnboardingStatus(
            notificationsGranted = notifGranted,
            otaInstallGranted = otaGranted,
            batteryUnrestricted = batteryOk
        )
    }

    override fun onResume() {
        super.onResume()
        refreshOnboardingStatus()
        if (resumeUpdateAfterPermissionGrant && packageManager.canRequestPackageInstalls()) {
            resumeUpdateAfterPermissionGrant = false
            availableUpdate?.let { startInAppUpdate(it) }
        }
        if (!showOnboarding && localPreviewChannel == null) {
            when (selectedTab) {
                RemoteTab.YOUTUBE -> {
                    suspendNetflixWebView()
                    resumePhoneWebView()
                }
                RemoteTab.NETFLIX -> {
                    suspendPhoneWebView()
                    resumeNetflixWebView()
                }
                RemoteTab.TV -> {
                    suspendPhoneWebView()
                    suspendNetflixWebView()
                }
            }
        } else {
            suspendPhoneWebView()
            suspendNetflixWebView()
        }
    }

    override fun onPause() {
        suspendPhoneWebView()
        suspendNetflixWebView()
        super.onPause()
    }

    override fun onStop() {
        suspendPhoneWebView()
        suspendNetflixWebView()
        super.onStop()
    }

    override fun onDestroy() {
        remoteWebView?.apply {
            evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        remoteWebView = null
        netflixWebView?.apply {
            evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        netflixWebView = null
        super.onDestroy()
    }

    private fun showFeedback(message: String) {
        feedbackBannerText = message
        feedbackCounter++
    }

    private fun startInAppUpdate(release: VersionFetcher.ReleaseInfo) {
        if (isDownloadingUpdate) return
        lifecycleScope.launch {
            isDownloadingUpdate = true
            updateDownloadPercent = 0
            val outcome = InAppUpdater.downloadAndInstall(
                context = this@PhoneRemoteActivity,
                release = release,
                onProgress = { pct -> updateDownloadPercent = pct }
            )
            isDownloadingUpdate = false
            when (outcome) {
                InAppUpdater.InstallOutcome.InstallerLaunched -> {
                    showFeedback("Installing DashTube ${release.tagName}...")
                }
                InAppUpdater.InstallOutcome.PermissionRequested -> {
                    resumeUpdateAfterPermissionGrant = true
                    showFeedback("Allow 'Install unknown apps' to finish update")
                }
                is InAppUpdater.InstallOutcome.Failed -> {
                    showFeedback(outcome.message)
                }
            }
        }
    }

    private fun shouldCastToCarNow(): Boolean =
        autoCastEnabled && CarPlaybackBridge.isCarSessionActive.value

    private fun shouldCastYouTubeToCarNow(): Boolean =
        !showOnboarding &&
            shouldCastToCarNow() &&
            selectedTab == RemoteTab.YOUTUBE &&
            localPreviewChannel == null &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private fun shouldCastNetflixToCarNow(): Boolean =
        !showOnboarding &&
            shouldCastToCarNow() &&
            selectedTab == RemoteTab.NETFLIX &&
            localPreviewChannel == null &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private fun suspendPhoneWebView() {
        remoteWebView?.apply {
            evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
            onPause()
            visibility = View.GONE
        }
    }

    private fun suspendNetflixWebView() {
        netflixWebView?.apply {
            evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
            onPause()
            visibility = View.GONE
        }
    }

    private fun resumePhoneWebView() {
        remoteWebView?.apply {
            visibility = View.VISIBLE
            onResume()
            evaluateJavascript(YouTubeCarEnhancer.RESUME_PHONE_SCRIPT, null)
            evaluateJavascript(
                YouTubeCarEnhancer.setPhoneAutoCastScript(shouldCastYouTubeToCarNow()),
                null
            )
        }
    }

    private fun resumeNetflixWebView() {
        netflixWebView?.apply {
            visibility = View.VISIBLE
            onResume()
            evaluateJavascript(YouTubeCarEnhancer.RESUME_PHONE_SCRIPT, null)
            evaluateJavascript(
                YouTubeCarEnhancer.setPhoneAutoCastScript(shouldCastNetflixToCarNow()),
                null
            )
        }
    }

    private fun syncWebViewCastFlag() {
        remoteWebView?.evaluateJavascript(
            YouTubeCarEnhancer.setPhoneAutoCastScript(shouldCastYouTubeToCarNow()),
            null
        )
        netflixWebView?.evaluateJavascript(
            YouTubeCarEnhancer.setPhoneAutoCastScript(shouldCastNetflixToCarNow()),
            null
        )
    }

    private fun castUrlToCar(rawUrl: String) {
        CarPlaybackBridge.playVideoOnCar(rawUrl) ?: return
        showFeedback("Playing on car screen")
    }

    private fun handleSelectChannel(channel: IptvChannel) {
        suspendPhoneWebView()
        suspendNetflixWebView()
        if (shouldCastToCarNow()) {
            localPreviewChannel = null
            CarPlaybackBridge.playIptvChannelOnCar(channel)
            showFeedback("Playing ${channel.name} on car")
        } else {
            localPreviewChannel = channel
        }
    }

    private fun toggleAutoCast() {
        autoCastEnabled = !autoCastEnabled
        syncWebViewCastFlag()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createRemoteWebView(): WebView {
        return WebView(this).apply {
            setBackgroundColor(AndroidColor.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                cacheMode = WebSettings.LOAD_DEFAULT
                allowFileAccess = false
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
            }
            CookieManager.getInstance().also { cm ->
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
            }
            addJavascriptInterface(object {
                @JavascriptInterface
                fun onVideoSelected(url: String) {
                    runOnUiThread {
                        if (shouldCastYouTubeToCarNow()) {
                            castUrlToCar(url)
                        }
                    }
                }
            }, YouTubeCarEnhancer.PHONE_REMOTE_BRIDGE_NAME)

            webChromeClient = object : WebChromeClient() {
                override fun getDefaultVideoPoster(): Bitmap {
                    return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(AndroidColor.BLACK)
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url?.toString().orEmpty()
                    if (shouldCastYouTubeToCarNow() && CarPlaybackBridge.isYouTubeVideoUrl(url)) {
                        castUrlToCar(url)
                        return true
                    }
                    val scheme = request.url?.scheme?.lowercase()
                    return scheme != "http" && scheme != "https"
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    view.evaluateJavascript(YouTubeCarEnhancer.PHONE_YOUTUBE_REMOTE_SCRIPT, null)
                    view.evaluateJavascript(
                        YouTubeCarEnhancer.setPhoneAutoCastScript(shouldCastYouTubeToCarNow()),
                        null
                    )
                    if (selectedTab != RemoteTab.YOUTUBE ||
                        localPreviewChannel != null ||
                        !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) {
                        suspendPhoneWebView()
                    }
                }
            }
            loadUrl(CarPlaybackBridge.YOUTUBE_HOME_URL)
        }.also {
            remoteWebView = it
        }
    }

    private fun hasNetflixSessionCookie(): Boolean {
        val cookies = runCatching {
            CookieManager.getInstance().getCookie("https://www.netflix.com").orEmpty()
        }.getOrDefault("")
        return cookies.contains("NetflixId=", ignoreCase = true) ||
            cookies.contains("SecureNetflixId=", ignoreCase = true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createNetflixWebView(): WebView {
        return WebView(this).apply {
            setBackgroundColor(AndroidColor.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(this, WebScripts.DRM_L3_ENFORCER_JS, setOf("*"))
            }
            @Suppress("DEPRECATION")
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowContentAccess = true
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(true)
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                allowFileAccess = false
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }
            CookieManager.getInstance().also { cm ->
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
            }
            // Use genuine Mobile Android Chrome on Netflix sign-in so login succeeds cleanly;
            // once signed in (NetflixId cookie present), switch to Desktop Linux Chrome so
            // Netflix serves the full web catalog & player instead of the "Open App" wall.
            val alreadySignedIn = hasNetflixSessionCookie()
            UserAgentManager.applyNetflixIdentity(this, desktop = alreadySignedIn)
            addJavascriptInterface(object {
                @JavascriptInterface
                fun onVideoSelected(url: String) {
                    runOnUiThread {
                        if (shouldCastNetflixToCarNow()) {
                            castUrlToCar(url)
                        }
                    }
                }
            }, YouTubeCarEnhancer.PHONE_REMOTE_BRIDGE_NAME)

            webChromeClient = object : WebChromeClient() {
                override fun getDefaultVideoPoster(): Bitmap {
                    return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(AndroidColor.BLACK)
                    }
                }

                override fun onPermissionRequest(request: PermissionRequest?) {
                    if (request == null) return
                    val grantable = request.resources
                        .filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                        .toTypedArray()
                    if (grantable.isNotEmpty()) {
                        post { request.grant(grantable) }
                    } else {
                        request.deny()
                    }
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val hostView = view ?: return false
                    val popupUrl = hostView.hitTestResult.extra
                    if (!popupUrl.isNullOrBlank()) {
                        hostView.loadUrl(popupUrl)
                        return true
                    }
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val tempWebView = WebView(hostView.context).apply {
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                popupView: WebView,
                                request: WebResourceRequest
                            ): Boolean {
                                val target = request.url?.toString().orEmpty()
                                if (target.startsWith("http://") || target.startsWith("https://")) {
                                    hostView.loadUrl(target)
                                }
                                popupView.destroy()
                                return true
                            }
                        }
                    }
                    transport.webView = tempWebView
                    resultMsg.sendToTarget()
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url?.toString().orEmpty()
                    val deepLinkWatchUrl = CarPlaybackBridge.extractNetflixWatchUrlFromDeepLink(url)
                    if (deepLinkWatchUrl != null) {
                        if (shouldCastNetflixToCarNow()) {
                            castUrlToCar(deepLinkWatchUrl)
                        } else {
                            UserAgentManager.applyNetflixIdentity(view, desktop = true)
                            view.loadUrl(deepLinkWatchUrl)
                        }
                        return true
                    }
                    if (CarPlaybackBridge.isNetflixWatchUrl(url) && shouldCastNetflixToCarNow()) {
                        castUrlToCar(url)
                        return true
                    }
                    val host = request.url?.host
                    if (CarPlaybackBridge.isNetflixHost(host)) {
                        val isAuth = CarPlaybackBridge.isNetflixAuthUrl(url)
                        val needDesktop = !isAuth && (hasNetflixSessionCookie() || CarPlaybackBridge.isNetflixWatchUrl(url))
                        if (!UserAgentManager.isNetflixIdentityApplied(view, desktop = needDesktop)) {
                            UserAgentManager.applyNetflixIdentity(view, desktop = needDesktop)
                            view.loadUrl(url)
                            return true
                        }
                    }
                    val scheme = request.url?.scheme?.lowercase()
                    return scheme != "http" && scheme != "https"
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    CookieManager.getInstance().flush()
                    val currentUrl = url.orEmpty()
                    val host = runCatching { Uri.parse(currentUrl).host }.getOrNull()
                    if (CarPlaybackBridge.isNetflixHost(host)) {
                        val isAuth = CarPlaybackBridge.isNetflixAuthUrl(currentUrl)
                        if (!isAuth && hasNetflixSessionCookie() &&
                            !UserAgentManager.isNetflixIdentityApplied(view, desktop = true)
                        ) {
                            UserAgentManager.applyNetflixIdentity(view, desktop = true)
                            val target = if (CarPlaybackBridge.isNetflixWatchUrl(currentUrl)) {
                                currentUrl
                            } else {
                                CarPlaybackBridge.NETFLIX_HOME_URL
                            }
                            view.loadUrl(target)
                            return
                        }
                        if (isAuth && !UserAgentManager.isNetflixIdentityApplied(view, desktop = false)) {
                            UserAgentManager.applyNetflixIdentity(view, desktop = false)
                            view.loadUrl(currentUrl)
                            return
                        }
                    }
                    if (!CarPlaybackBridge.isNetflixAuthUrl(url)) {
                        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                            view.evaluateJavascript(WebScripts.DRM_L3_ENFORCER_JS, null)
                        }
                        view.evaluateJavascript(NetflixCarEnhancer.PHONE_NETFLIX_REMOTE_SCRIPT, null)
                        view.evaluateJavascript(
                            YouTubeCarEnhancer.setPhoneAutoCastScript(shouldCastNetflixToCarNow()),
                            null
                        )
                    }
                    if (selectedTab != RemoteTab.NETFLIX ||
                        localPreviewChannel != null ||
                        !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) {
                        suspendNetflixWebView()
                    }
                }
            }
            loadUrl(if (alreadySignedIn) CarPlaybackBridge.NETFLIX_HOME_URL else CarPlaybackBridge.NETFLIX_LOGIN_URL)
        }.also {
            netflixWebView = it
        }
    }

    private fun resetNetflixSession() {
        val wv = netflixWebView ?: return
        wv.clearCache(true)
        UserAgentManager.applyNetflixIdentity(wv, desktop = false)
        wv.loadUrl(CarPlaybackBridge.NETFLIX_CLEAR_COOKIES_URL)
        showFeedback("Resetting Netflix session...")
    }

    @Composable
    private fun PhoneRemoteScreen() {
        val isCarConnected by CarPlaybackBridge.isCarSessionActive.collectAsState()
        val playback by CarPlaybackBridge.playbackState.collectAsState()

        LaunchedEffect(isCarConnected, autoCastEnabled) {
            syncWebViewCastFlag()
        }

        LaunchedEffect(feedbackCounter) {
            if (feedbackBannerText != null) {
                delay(2400L)
                feedbackBannerText = null
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            MinimalTopBar(
                isCarConnected = isCarConnected,
                selectedTab = selectedTab,
                autoCastEnabled = autoCastEnabled,
                onSelectTab = { nextTab ->
                    selectedTab = nextTab
                    when (nextTab) {
                        RemoteTab.YOUTUBE -> {
                            localPreviewChannel = null
                            suspendNetflixWebView()
                            resumePhoneWebView()
                        }
                        RemoteTab.NETFLIX -> {
                            localPreviewChannel = null
                            hasInitializedNetflix = true
                            suspendPhoneWebView()
                            resumeNetflixWebView()
                        }
                        RemoteTab.TV -> {
                            suspendPhoneWebView()
                            suspendNetflixWebView()
                        }
                    }
                },
                onBack = {
                    val wv = if (selectedTab == RemoteTab.NETFLIX) netflixWebView else remoteWebView
                    if (wv != null && wv.canGoBack()) wv.goBack()
                },
                onHome = {
                    if (selectedTab == RemoteTab.NETFLIX) {
                        netflixWebView?.let { wv ->
                            val signedIn = hasNetflixSessionCookie()
                            UserAgentManager.applyNetflixIdentity(wv, desktop = signedIn)
                            wv.loadUrl(
                                if (signedIn) CarPlaybackBridge.NETFLIX_HOME_URL
                                else CarPlaybackBridge.NETFLIX_LOGIN_URL
                            )
                        }
                    } else {
                        remoteWebView?.loadUrl(CarPlaybackBridge.YOUTUBE_HOME_URL)
                    }
                },
                onResetNetflixSession = ::resetNetflixSession,
                onToggleAutoCast = ::toggleAutoCast,
                onAddM3u = { openAddM3uSignal++ },
                onOpenSetupGuide = {
                    suspendPhoneWebView()
                    suspendNetflixWebView()
                    refreshOnboardingStatus()
                    showOnboarding = true
                }
            )

            val pendingUpdate = availableUpdate
            if (pendingUpdate != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF151922))
                        .clickable(enabled = !isDownloadingUpdate) {
                            startInAppUpdate(pendingUpdate)
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (isDownloadingUpdate) {
                            if (updateDownloadPercent > 0) {
                                "Downloading ${pendingUpdate.tagName}... $updateDownloadPercent%"
                            } else {
                                "Downloading ${pendingUpdate.tagName}..."
                            }
                        } else {
                            "Update available (${pendingUpdate.tagName}) — Tap to install"
                        },
                        color = Color(0xFF8AB4F8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isDownloadingUpdate) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss update",
                            tint = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { availableUpdate = null }
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    factory = { createRemoteWebView() },
                    modifier = Modifier.fillMaxSize()
                )

                if (hasInitializedNetflix || selectedTab == RemoteTab.NETFLIX) {
                    AndroidView(
                        factory = { createNetflixWebView() },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if (selectedTab == RemoteTab.TV) {
                    PhoneIptvScreen(
                        context = this@PhoneRemoteActivity,
                        openAddDialogSignal = openAddM3uSignal,
                        localPreviewChannel = localPreviewChannel,
                        onCloseLocalPreview = { localPreviewChannel = null },
                        onSelectChannel = ::handleSelectChannel,
                        onImportLocalFile = {
                            importM3uFileLauncher.launch(arrayOf("*/*"))
                        },
                        onStatusMessage = ::showFeedback,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = feedbackBannerText != null,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                ) {
                    Surface(
                        color = Color(0xE6181818),
                        shape = CircleShape,
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CastConnected,
                                contentDescription = null,
                                tint = Color(0xFFE52D27),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = feedbackBannerText.orEmpty(),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = isCarConnected) {
                MinimalNowPlayingBar(
                    playback = playback,
                    onSeekBack = { CarPlaybackBridge.sendCommand(CarRemoteCommand.SeekBy(-10)) },
                    onPrevChannel = { CarPlaybackBridge.sendCommand(CarRemoteCommand.PreviousChannel) },
                    onPlayPause = { CarPlaybackBridge.sendCommand(CarRemoteCommand.PlayPause) },
                    onSeekForward = { CarPlaybackBridge.sendCommand(CarRemoteCommand.SeekBy(10)) },
                    onNextChannel = { CarPlaybackBridge.sendCommand(CarRemoteCommand.NextChannel) },
                    onToggleTheater = { CarPlaybackBridge.sendCommand(CarRemoteCommand.ToggleTheater) },
                    onStopIptv = { CarPlaybackBridge.sendCommand(CarRemoteCommand.StopIptv) },
                    onToggleMute = { CarPlaybackBridge.sendCommand(CarRemoteCommand.ToggleMute) },
                    onNext = { CarPlaybackBridge.sendCommand(CarRemoteCommand.NextVideo) }
                )
            }
        }
    }

    @Composable
    private fun MinimalTopBar(
        isCarConnected: Boolean,
        selectedTab: RemoteTab,
        autoCastEnabled: Boolean,
        onSelectTab: (RemoteTab) -> Unit,
        onBack: () -> Unit,
        onHome: () -> Unit,
        onResetNetflixSession: () -> Unit,
        onToggleAutoCast: () -> Unit,
        onAddM3u: () -> Unit,
        onOpenSetupGuide: () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(Color.Black)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCarConnected) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF3DDC84))
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xFF151519))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape)
                        .padding(3.dp)
                ) {
                    TabPill(
                        label = "YT",
                        icon = Icons.Rounded.PlayArrow,
                        selected = selectedTab == RemoteTab.YOUTUBE,
                        onClick = { onSelectTab(RemoteTab.YOUTUBE) }
                    )
                    TabPill(
                        label = "Netflix",
                        icon = Icons.Rounded.Movie,
                        selected = selectedTab == RemoteTab.NETFLIX,
                        onClick = { onSelectTab(RemoteTab.NETFLIX) }
                    )
                    TabPill(
                        label = "TV",
                        icon = Icons.Rounded.LiveTv,
                        selected = selectedTab == RemoteTab.TV,
                        onClick = { onSelectTab(RemoteTab.TV) }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectedTab == RemoteTab.YOUTUBE || selectedTab == RemoteTab.NETFLIX) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(onClick = onHome, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = if (selectedTab == RemoteTab.NETFLIX) "Netflix Home" else "YouTube Home",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    if (selectedTab == RemoteTab.NETFLIX) {
                        IconButton(onClick = onResetNetflixSession, modifier = Modifier.size(34.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Reset Netflix session",
                                tint = Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (isCarConnected) {
                        Spacer(Modifier.width(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (autoCastEnabled) Color(0xFFE52D27).copy(alpha = 0.24f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (autoCastEnabled) Color(0xFFE52D27).copy(alpha = 0.65f)
                                    else Color.White.copy(alpha = 0.14f),
                                    shape = CircleShape
                                )
                                .clickable(onClick = onToggleAutoCast)
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = if (autoCastEnabled) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                                contentDescription = null,
                                tint = if (autoCastEnabled) Color(0xFFFF4E45) else Color.White.copy(alpha = 0.65f),
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (autoCastEnabled) "Car" else "Phone",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else {
                    if (isCarConnected) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (autoCastEnabled) Color(0xFFE52D27).copy(alpha = 0.24f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (autoCastEnabled) Color(0xFFE52D27).copy(alpha = 0.65f)
                                    else Color.White.copy(alpha = 0.14f),
                                    shape = CircleShape
                                )
                                .clickable(onClick = onToggleAutoCast)
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = if (autoCastEnabled) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                                contentDescription = null,
                                tint = if (autoCastEnabled) Color(0xFFFF4E45) else Color.White.copy(alpha = 0.65f),
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (autoCastEnabled) "Car" else "Passenger",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFFE52D27))
                            .clickable(onClick = onAddM3u)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Add M3U",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                IconButton(onClick = onOpenSetupGuide, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = "Setup guide",
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun TabPill(
        label: String,
        icon: ImageVector,
        selected: Boolean,
        onClick: () -> Unit
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(CircleShape)
                .background(if (selected) Color.White else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) Color.Black else Color.White.copy(alpha = 0.65f),
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                color = if (selected) Color.Black else Color.White.copy(alpha = 0.78f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    @Composable
    private fun MinimalNowPlayingBar(
        playback: CarPlaybackBridge.CarPlaybackState,
        onSeekBack: () -> Unit,
        onPrevChannel: () -> Unit,
        onPlayPause: () -> Unit,
        onSeekForward: () -> Unit,
        onNextChannel: () -> Unit,
        onToggleTheater: () -> Unit,
        onStopIptv: () -> Unit,
        onToggleMute: () -> Unit,
        onNext: () -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E0E0E))
                .border(0.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(0.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (playback.title.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (playback.isIptvMode) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFFE52D27))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "LIVE",
                                        color = Color.White,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = playback.title,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val sub = playback.errorMessage
                            ?: if (playback.isBuffering) "Buffering..." else playback.channel
                        if (sub.isNotBlank()) {
                            Text(
                                text = sub,
                                color = if (playback.errorMessage != null) Color(0xFFFF6B6B)
                                else Color.White.copy(alpha = 0.55f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (!playback.isIptvMode && playback.durationSeconds > 0) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "${formatTime(playback.currentTimeSeconds)} / ${formatTime(playback.durationSeconds)}",
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 11.sp
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleMute, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (playback.isMuted) Icons.AutoMirrored.Rounded.VolumeOff
                        else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = "Mute",
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                if (playback.isIptvMode) {
                    IconButton(onClick = onPrevChannel, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous channel",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                } else {
                    IconButton(onClick = onSeekBack, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Replay10,
                            contentDescription = "Rewind 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable(onClick = onPlayPause)
                ) {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playback.isPlaying) "Pause" else "Play",
                        tint = Color.Black,
                        modifier = Modifier.size(24.dp)
                    )
                }

                if (playback.isIptvMode) {
                    IconButton(onClick = onNextChannel, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next channel",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(onClick = onStopIptv, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Exit Live TV",
                            tint = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    IconButton(onClick = onSeekForward, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Forward10,
                            contentDescription = "Forward 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next video",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(onClick = onToggleTheater, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = if (playback.isTheaterMode) Icons.Rounded.FullscreenExit
                            else Icons.Rounded.Fullscreen,
                            contentDescription = "Toggle full screen",
                            tint = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    private fun formatTime(totalSeconds: Int): String {
        val clamped = totalSeconds.coerceAtLeast(0)
        val hours = clamped / 3600
        val minutes = (clamped % 3600) / 60
        val seconds = clamped % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }
}
