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

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.color.DynamicColors
import com.dashtube.app.AppConstants.REQUEST_CODE_POST_NOTIFICATIONS
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.car.CarPlaybackBridge.CarRemoteCommand
import com.dashtube.app.car.YouTubeCarEnhancer
import com.dashtube.app.data.BrowserPreferences
import com.dashtube.app.databinding.ActivityMainBinding
import com.dashtube.app.iptv.IptvChannel
import com.dashtube.app.iptv.IptvPlayerController
import com.dashtube.app.iptv.IptvRepository
import com.dashtube.app.iptv.SharedIptvEngine
import com.dashtube.app.main.BrowserManagers
import com.dashtube.app.main.FreeDroidWarnHelper
import com.dashtube.app.main.MainActivityBackPressHandler
import com.dashtube.app.main.MainActivityCallbackFactory
import com.dashtube.app.main.MenuFabController
import com.dashtube.app.main.WebViewWarmupHelper
import com.dashtube.app.media.DashTubeMediaService
import com.dashtube.app.media.ResumeSessionStore
import com.dashtube.app.model.QuickActionButtonMode
import com.dashtube.app.remote.PhoneRemoteActivity
import com.dashtube.app.service.CarProjectionForegroundService
import com.dashtube.app.tabs.BrowserTab
import com.dashtube.app.ui.MainActivitySetup
import com.dashtube.app.ui.compose.components.CarIptvChannelSheet
import com.dashtube.app.ui.controllers.NavigationButtonUpdater
import com.dashtube.app.ui.controllers.ProgressIndicatorController
import com.dashtube.app.util.DisplayContextHelper
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), MainActivityCallbackFactory.CallbackHost {

    private lateinit var binding: ActivityMainBinding

    private val isDebugBuild: Boolean by lazy {
        (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    private val managers: BrowserManagers by lazy {
        BrowserManagers(
            activity = this,
            binding = binding,
            host = this,
            isDebugBuild = isDebugBuild,
            onUrlChanged = ::onUrlChanged,
            onTitleChanged = ::onTitleChanged,
            onProgressChanged = ::updateProgress,
            onNavigationButtonsUpdateNeeded = ::updateNavigationButtons
        )
    }

    private val menuFabController: MenuFabController by lazy {
        MenuFabController(
            context = this,
            binding = binding,
            menuHelper = managers.uiManager.menuHelper,
            isShowingStartPage = { managers.startPageManager.isShowingStartPage },
            isInFullscreen = { managers.uiManager.isInFullscreen() },
            shouldAutoHideNow = {
                iptvPlayerController.isActive || CarPlaybackBridge.playbackState.value.isWatchPage
            }
        )
    }

    private val progressController: ProgressIndicatorController by lazy {
        ProgressIndicatorController(binding.progressComposeView)
    }

    private val iptvPlayerController: IptvPlayerController by lazy {
        IptvPlayerController(
            context = this,
            container = binding.iptvContainer,
            onUserTouch = { menuFabController.showMenuButtonTemporarily() }
        )
    }

    var webView: WebView? = null
        private set

    override var currentUrl: String = ""
        private set

    override var currentPageTitle: String = ""
        private set

    private var shouldForceSessionRestore: Boolean = false
    private var activeDisplayId: Int = Display.DEFAULT_DISPLAY
    private var isDisplayListenerRegistered: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) {
            if (displayId == activeDisplayId && DisplayContextHelper.isSecondaryDisplayId(displayId)) {
                CarProjectionForegroundService.stop(this@MainActivity)
            }
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == activeDisplayId && ::binding.isInitialized) {
                webView?.requestLayout()
                restoreWebViewFocusIfVisible()
            }
        }
    }

    var latestReleaseUrl: String = ""
        private set

    private val pickStartPageBackgroundLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        managers.startPageManager.handleStartPageBackgroundPicked(uri)
        onRebuildSettingsContent()
    }

    private val importM3uFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val fileName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.').orEmpty()
            val result = IptvRepository.addPlaylistFromUri(this@MainActivity, fileName, uri)
            result.onSuccess { pl ->
                Toast.makeText(
                    this@MainActivity,
                    "Imported ${pl.name} (${pl.channelCount} channels)",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    this@MainActivity,
                    err.message ?: "Failed to import M3U file",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private var redirectedToPhoneHub: Boolean = false
    private var hasAttemptedResumeOnPark: Boolean = false

    override fun attachBaseContext(newBase: Context?) {
        val scaled = newBase?.let { BrowserPreferences.createScaledContext(it) }
        super.attachBaseContext(scaled ?: newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // When launched directly on the phone display (not Android Auto), open the clean
        // Phone Hub/Remote UI with obvious [YouTube | Live TV] tabs and + Add M3U controls.
        if (!DisplayContextHelper.isCarOrSecondaryDisplay(this) &&
            intent?.action != Intent.ACTION_VIEW
        ) {
            redirectedToPhoneHub = true
            super.onCreate(savedInstanceState)
            startActivity(Intent(this, PhoneRemoteActivity::class.java))
            finish()
            return
        }

        WebViewWarmupHelper.warmup(this)
        DynamicColors.applyToActivityIfAvailable(this)
        AppCompatDelegate.setDefaultNightMode(BrowserPreferences.getThemeMode(this).nightMode)
        BrowserPreferences.ensureGameBookmarkMigrated(this)
        BrowserPreferences.runUpgradeTasksIfNeeded(this)
        super.onCreate(savedInstanceState)

        shouldForceSessionRestore = (savedInstanceState != null)
        activeDisplayId = DisplayContextHelper.getDisplayId(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        managers.umamiTracker.trackEvent("app_open")
        setupUi()
        setupIptvOverlay()
        setupBackPressHandling()
        observeCarRemoteCommands()
        observeSharedIptvState()
        lifecycleScope.launch {
            IptvRepository.ensureLoaded(this@MainActivity)
            attemptResumeOnParkIfNeeded()
        }

        managers.permissionManager.ensureNotificationPermissionIfNeeded(REQUEST_CODE_POST_NOTIFICATIONS)
        FreeDroidWarnHelper.checkAndShow(this, managers.themeManager.resolveThemeColor(androidx.appcompat.R.attr.colorError)) { url ->
            managers.navigationManager.loadUrlFromIntent(url)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        managers.navigationManager.extractBrowsableUrl(intent)?.let {
            managers.navigationManager.loadUrlFromIntent(it)
        }
    }

    override fun onStart() {
        super.onStart()
        if (redirectedToPhoneHub) return
        activeDisplayId = DisplayContextHelper.getDisplayId(this)
        registerDisplayListenerIfNeeded()
        CarPlaybackBridge.setCarSessionActive(true)
        if (DisplayContextHelper.isCarOrSecondaryDisplay(this)) {
            CarProjectionForegroundService.startIfAllowed(this)
        }
        val pendingIptv = CarPlaybackBridge.consumePendingIptvChannel()
        val pendingVideo = CarPlaybackBridge.consumePendingVideoUrl()
        when {
            pendingIptv != null -> {
                hasAttemptedResumeOnPark = true
                playIptvChannel(pendingIptv)
            }
            pendingVideo != null -> {
                hasAttemptedResumeOnPark = true
                exitIptvToYouTube()
                managers.navigationManager.loadUrlFromIntent(pendingVideo)
            }
            SharedIptvEngine.isActive -> {
                // Re-attach video surface seamlessly after driving audio-only continuation.
                hasAttemptedResumeOnPark = true
                suspendYouTubeWebViews(hideViews = true)
                iptvPlayerController.attachActiveSessionIfRunning()
            }
            else -> {
                webView?.onResume()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (redirectedToPhoneHub) return
        activeDisplayId = DisplayContextHelper.getDisplayId(this)
        if (SharedIptvEngine.isActive) {
            iptvPlayerController.attachActiveSessionIfRunning()
        } else {
            webView?.onResume()
        }
        managers.themeManager.applyMenuHeaderColors()
        managers.bookmarkManager.refreshBookmarks()
        managers.tabManager.refreshTabs()
        managers.startPageManager.refreshStartPage()
        syncUserAgentProfile()
        managers.uiManager.applyQuickActionButtonPreferences()
        restoreWebViewFocusIfVisible()
    }

    override fun onPause() {
        if (redirectedToPhoneHub) {
            super.onPause()
            return
        }
        managers.tabManager.persistTabSession()
        persistResumeSessionSnapshot()
        // On secondary/car displays (Android Auto), locking or interacting with the phone screen
        // can trigger onPause() while this Activity remains visible on the car head unit.
        // Defer surface detach / pause to onStop() when running on a car display.
        if (!DisplayContextHelper.isCarOrSecondaryDisplay(this)) {
            managers.uiManager.exitFullscreen()
            suspendYouTubeWebViews(hideViews = false)
            iptvPlayerController.onPause()
        }
        super.onPause()
    }

    override fun onStop() {
        if (redirectedToPhoneHub) {
            super.onStop()
            return
        }
        managers.tabManager.persistTabSession()
        persistResumeSessionSnapshot()
        managers.uiManager.exitFullscreen()

        val onCarDisplay = DisplayContextHelper.isCarOrSecondaryDisplay(this)
        if (onCarDisplay && !isFinishing) {
            when {
                SharedIptvEngine.isActive -> {
                    // Vehicle started moving or switched to another car screen: detach video
                    // surface while keeping IPTV audio streaming via DashTubeMediaService.
                    iptvPlayerController.detachSurfaceForBackgroundAudio()
                    DashTubeMediaService.startForPlayback(this)
                }
                shouldContinueYouTubeAudioInBackground() -> {
                    // Keep active YouTube watch tab audio running with MediaSession controls
                    // while pausing any inactive background tabs.
                    suspendInactiveYouTubeTabsOnly()
                    DashTubeMediaService.startForPlayback(this)
                }
                else -> {
                    suspendYouTubeWebViews(hideViews = false)
                    DashTubeMediaService.stopIfIdle(this)
                }
            }
        } else {
            suspendYouTubeWebViews(hideViews = false)
            if (isFinishing) {
                iptvPlayerController.stopAndHide()
                DashTubeMediaService.stopIfIdle(this)
            } else {
                iptvPlayerController.onPause()
            }
            CarPlaybackBridge.setCarSessionActive(false)
            CarProjectionForegroundService.stop(this)
        }
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            restoreWebViewFocusIfVisible()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        activeDisplayId = DisplayContextHelper.getDisplayId(this)
        if (::binding.isInitialized) {
            webView?.requestLayout()
            restoreWebViewFocusIfVisible()
        }
    }

    override fun onDestroy() {
        if (redirectedToPhoneHub) {
            super.onDestroy()
            return
        }
        CarPlaybackBridge.setCarSessionActive(false)
        unregisterDisplayListenerIfNeeded()
        CarProjectionForegroundService.stop(this)
        iptvPlayerController.detachAndCleanupViews()
        if (isFinishing && !SharedIptvEngine.isActive) {
            DashTubeMediaService.stopIfIdle(this)
        }
        menuFabController.cleanup()
        managers.uiManager.exitFullscreen()
        managers.startPageManager.onDestroy()
        managers.tabManager.destroy()
        webView = null
        super.onDestroy()
    }

    private fun registerDisplayListenerIfNeeded() {
        if (isDisplayListenerRegistered) return
        val displayManager = getSystemService(DisplayManager::class.java) ?: return
        displayManager.registerDisplayListener(displayListener, mainHandler)
        isDisplayListenerRegistered = true
    }

    private fun unregisterDisplayListenerIfNeeded() {
        if (!isDisplayListenerRegistered) return
        val displayManager = getSystemService(DisplayManager::class.java)
        displayManager?.unregisterDisplayListener(displayListener)
        isDisplayListenerRegistered = false
    }

    private fun restoreWebViewFocusIfVisible() {
        if (!::binding.isInitialized) return
        if (iptvPlayerController.isActive) return
        val activeWebView = webView ?: return
        if (managers.startPageManager.isShowingStartPage ||
            binding.menuOverlay.isVisible ||
            managers.uiManager.isInFullscreen()
        ) {
            return
        }
        activeWebView.isFocusable = true
        activeWebView.isFocusableInTouchMode = true
        if (!activeWebView.hasFocus()) {
            activeWebView.requestFocus()
        }
    }

    private fun setupIptvOverlay() {
        binding.iptvSheetComposeView.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                CarIptvChannelSheet(
                    context = this@MainActivity,
                    onSelectChannel = { channel -> playIptvChannel(channel) },
                    onSwitchToYouTube = { exitIptvToYouTube() },
                    onImportLocalFile = { importM3uFileLauncher.launch(arrayOf("*/*")) },
                    onDismiss = { binding.iptvSheetComposeView.visibility = View.GONE }
                )
            }
        }
    }

    private fun showIptvChannelSheet() {
        binding.iptvSheetComposeView.visibility = View.VISIBLE
        binding.iptvSheetComposeView.bringToFront()
    }

    private fun shouldContinueYouTubeAudioInBackground(): Boolean {
        val state = CarPlaybackBridge.playbackState.value
        return !state.isIptvMode && state.isWatchPage && state.isPlaying
    }

    private fun suspendInactiveYouTubeTabsOnly() {
        if (!::binding.isInitialized) return
        val active = webView
        managers.tabManager.browserTabs.forEach { tab ->
            if (tab.webView !== active) {
                tab.webView.evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
                tab.webView.onPause()
            }
        }
    }

    private fun persistResumeSessionSnapshot() {
        if (SharedIptvEngine.isActive) {
            SharedIptvEngine.currentChannel?.let { ch ->
                ResumeSessionStore.saveIptv(this, ch.streamUrl, ch.name)
            }
            return
        }
        val state = CarPlaybackBridge.playbackState.value
        if (!state.isIptvMode && state.isWatchPage && state.videoUrl.isNotBlank()) {
            ResumeSessionStore.saveYouTube(this, state.videoUrl, state.title, state.currentTimeSeconds)
        }
    }

    private fun attemptResumeOnParkIfNeeded() {
        if (hasAttemptedResumeOnPark || redirectedToPhoneHub) return
        hasAttemptedResumeOnPark = true
        if (SharedIptvEngine.isActive) return
        if (managers.navigationManager.extractBrowsableUrl(intent) != null) return

        when (val resume = ResumeSessionStore.loadRecent(this)) {
            is ResumeSessionStore.ResumeTarget.Iptv -> {
                val ch = IptvRepository.channels.value.firstOrNull { it.streamUrl == resume.streamUrl }
                    ?: return
                playIptvChannel(ch)
            }
            is ResumeSessionStore.ResumeTarget.YouTube -> {
                if (!CarPlaybackBridge.isYouTubeVideoUrl(currentUrl)) {
                    managers.navigationManager.loadUrlFromIntent(resume.watchUrlWithTime)
                }
            }
            null -> Unit
        }
    }

    private fun observeSharedIptvState() {
        lifecycleScope.launch {
            SharedIptvEngine.uiState.collect { state ->
                if (!::binding.isInitialized) return@collect
                if (state.isActive) {
                    iptvPlayerController.renderState(state)
                }
            }
        }
    }

    private fun suspendYouTubeWebViews(hideViews: Boolean) {
        if (!::binding.isInitialized) return
        managers.tabManager.browserTabs.forEach { tab ->
            tab.webView.evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
            tab.webView.onPause()
            if (hideViews) {
                tab.webView.visibility = View.GONE
            }
        }
        webView?.let { active ->
            active.evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
            active.onPause()
            if (hideViews) {
                active.visibility = View.GONE
            }
        }
    }

    private fun playIptvChannel(channel: IptvChannel) {
        if (binding.menuOverlay.isVisible) {
            managers.overlayCoordinator.hideAll()
        }
        binding.iptvSheetComposeView.visibility = View.GONE
        managers.uiManager.exitFullscreen()
        CarPlaybackBridge.setIptvActive(true)
        suspendYouTubeWebViews(hideViews = true)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            iptvPlayerController.playChannel(channel)
            menuFabController.showMenuButtonTemporarily()
        } else {
            SharedIptvEngine.playChannel(this, channel)
        }
    }

    private fun exitIptvToYouTube() {
        if (iptvPlayerController.isActive) {
            iptvPlayerController.stopAndHide()
            webView?.let { active ->
                if (!managers.startPageManager.isShowingStartPage) {
                    active.visibility = View.VISIBLE
                }
                active.onResume()
                active.evaluateJavascript(YouTubeCarEnhancer.RESUME_CAR_SCRIPT, null)
            }
            restoreWebViewFocusIfVisible()
        }
    }

    private fun switchIptvChannelBy(delta: Int) {
        val target = IptvRepository.findAdjacentChannel(
            currentStreamUrl = iptvPlayerController.currentChannel?.streamUrl,
            delta = delta
        ) ?: return
        playIptvChannel(target)
    }

    private fun observeCarRemoteCommands() {
        lifecycleScope.launch {
            CarPlaybackBridge.commands.collect { command ->
                when (command) {
                    is CarRemoteCommand.LoadUrl -> {
                        exitIptvToYouTube()
                        if (binding.menuOverlay.isVisible) {
                            managers.overlayCoordinator.hideAll()
                        }
                        managers.navigationManager.loadUrlFromIntent(command.url)
                        restoreWebViewFocusIfVisible()
                    }
                    is CarRemoteCommand.PlayIptvChannel -> {
                        playIptvChannel(command.channel)
                    }
                    CarRemoteCommand.StopIptv -> {
                        exitIptvToYouTube()
                    }
                    CarRemoteCommand.PreviousChannel -> {
                        switchIptvChannelBy(-1)
                    }
                    CarRemoteCommand.NextChannel -> {
                        switchIptvChannelBy(1)
                    }
                    CarRemoteCommand.PlayPause -> {
                        if (iptvPlayerController.isActive) {
                            iptvPlayerController.togglePlayPause()
                        } else {
                            webView?.evaluateJavascript(
                                "window.__aabTogglePlay && window.__aabTogglePlay()",
                                null
                            )
                        }
                    }
                    is CarRemoteCommand.SeekBy -> {
                        if (!iptvPlayerController.isActive) {
                            webView?.evaluateJavascript(
                                "window.__aabSeekBy && window.__aabSeekBy(${command.seconds})",
                                null
                            )
                        }
                    }
                    CarRemoteCommand.ToggleMute -> {
                        if (iptvPlayerController.isActive) {
                            iptvPlayerController.toggleMute()
                        } else {
                            webView?.evaluateJavascript(
                                "window.__aabToggleMute && window.__aabToggleMute()",
                                null
                            )
                        }
                    }
                    CarRemoteCommand.ToggleTheater -> {
                        if (!iptvPlayerController.isActive) {
                            webView?.evaluateJavascript(
                                "window.__aabToggleTheater && window.__aabToggleTheater()",
                                null
                            )
                        }
                    }
                    CarRemoteCommand.GoHome -> {
                        exitIptvToYouTube()
                        managers.navigationManager.loadUrlFromIntent(CarPlaybackBridge.YOUTUBE_HOME_URL)
                    }
                    CarRemoteCommand.GoBack -> {
                        if (iptvPlayerController.isActive) {
                            exitIptvToYouTube()
                        } else {
                            webView?.let { if (it.canGoBack()) it.goBack() }
                        }
                    }
                    CarRemoteCommand.NextVideo -> {
                        if (iptvPlayerController.isActive) {
                            switchIptvChannelBy(1)
                        } else {
                            webView?.evaluateJavascript(
                                "window.__aabNextVideo && window.__aabNextVideo()",
                                null
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        managers.permissionManager.handleRequestPermissionsResult(requestCode, grantResults) { granted ->
            val speechTab = managers.tabManager.browserTabs.firstOrNull { it.id == managers.permissionManager.pendingSpeechBridgeTabId }
            speechTab?.speechBridge?.onPermissionResult(granted)
        }
    }

    private fun setupUi() {
        val setup = MainActivitySetup(
            activity = this,
            binding = binding,
            browserManagers = managers,
            actions = MainActivitySetup.Actions(
                getWebView = { webView },
                getCurrentUrl = { currentUrl },
                getLatestReleaseUrl = { latestReleaseUrl },
                updateNavigationButtons = ::updateNavigationButtons,
                handleQuickActionButtonPressed = ::onQuickActionButtonPressed,
                showStartPage = ::showStartPage,
                onDesktopModeChanged = { isChecked ->
                    managers.tabManager.updateDesktopMode(isChecked, BrowserPreferences.getUserAgentProfile(this))
                },
                onOpenIptvChannels = ::showIptvChannelSheet,
                onExitIptvToYouTube = ::exitIptvToYouTube,
                onPrevIptvChannel = { switchIptvChannelBy(-1) },
                onPlayPauseIptv = { iptvPlayerController.togglePlayPause() },
                onNextIptvChannel = { switchIptvChannelBy(1) }
            )
        )
        setup.initializeUi(
            intentUrl = managers.navigationManager.extractBrowsableUrl(intent),
            shouldForceSessionRestore = shouldForceSessionRestore
        )

        updateNavigationButtons()
        managers.tabManager.refreshTabs()
        managers.startPageManager.refreshStartPage()
        menuFabController.showMenuButtonTemporarily()
        managers.bookmarkManager.refreshBookmarks()
        managers.uiManager.applyQuickActionButtonPreferences()
    }

    private fun setupBackPressHandling() {
        MainActivityBackPressHandler.register(
            activity = this,
            overlayCoordinator = managers.overlayCoordinator,
            uiManager = managers.uiManager,
            tabManager = managers.tabManager,
            startPageManager = managers.startPageManager,
            getCurrentUrl = { currentUrl },
            onHideStartPage = ::hideStartPage,
            onNavigationButtonsUpdateNeeded = ::updateNavigationButtons
        )
    }

    private fun showStartPage() {
        managers.startPageManager.showStartPage()
        webView?.visibility = View.INVISIBLE
    }

    private fun hideStartPage() {
        managers.startPageManager.hideStartPage(currentPageTitle, currentUrl)
        webView?.visibility = View.VISIBLE
        restoreWebViewFocusIfVisible()
    }

    private fun updateNavigationButtons() {
        NavigationButtonUpdater.update(
            binding = binding,
            isShowingStartPage = managers.startPageManager.isShowingStartPage,
            currentUrl = currentUrl,
            webView = webView,
            menuHelper = managers.uiManager.menuHelper
        )
    }

    private fun updateProgress(p: Int) = progressController.updateProgress(p)

    override fun onShowMenuButtonTemporarily() = menuFabController.showMenuButtonTemporarily()

    override fun onHomePagePreferenceChanged() {
        managers.bookmarkManager.refreshBookmarks()
        managers.startPageManager.refreshStartPage()
        onRebuildSettingsContent()
        val url = BrowserPreferences.getHomePageUrl(this)
        if (!url.isNullOrBlank() && managers.startPageManager.isShowingStartPage) {
            managers.navigationManager.loadUrlFromIntent(url)
        } else {
            updateNavigationButtons()
        }
    }

    override fun onRebuildSettingsContent() {
        if (::binding.isInitialized && binding.settingsComposeView.isVisible) {
            managers.overlayManager.showSettingsView()
        }
    }

    override fun onQuickActionButtonPressed() {
        val mode = BrowserPreferences.getQuickActionButtonMode(this)
        managers.uiManager.showMenuOverlay(focusAddressBar = (mode != QuickActionButtonMode.MENU))
    }

    private fun syncUserAgentProfile() {
        val currentHost = runCatching { android.net.Uri.parse(currentUrl).host }.getOrNull()
        if (CarPlaybackBridge.isNetflixHost(currentHost)) return
        managers.tabManager.updateUserAgentProfile(
            BrowserPreferences.getUserAgentProfile(this),
            BrowserPreferences.shouldUseDesktopMode(this)
        )
    }
    override fun onUrlChanged(url: String) { currentUrl = url }
    override fun onTitleChanged(title: String) {
        currentPageTitle = title
        managers.bookmarkManager.updateBookmarkTitleIfBetter(currentUrl, title)
    }
    override fun onTabChanged(tab: BrowserTab) {
        webView = tab.webView
        currentUrl = tab.currentUrl
        currentPageTitle = tab.currentTitle
        managers.bookmarkManager.updateBookmarkTitleIfBetter(tab.currentUrl, tab.currentTitle)
        managers.uiManager.menuHelper.updatePage(tab.currentUrl, tab.currentTitle)
    }
    override fun onShowStartPage() { showStartPage() }
    override fun onHideStartPage() { hideStartPage() }
    override fun onUpdateNavigationButtons() { updateNavigationButtons() }
    override fun onPickBackgroundRequested() { pickStartPageBackgroundLauncher.launch(arrayOf("image/*")) }
    override fun onVersionInfoReceived(latestUrl: String, tagName: String) { latestReleaseUrl = latestUrl }
    override fun onRecreateRequested() { recreate() }
}
