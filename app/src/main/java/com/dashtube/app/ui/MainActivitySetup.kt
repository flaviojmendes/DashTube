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

package com.dashtube.app.ui

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.dashtube.app.AppConstants
import com.dashtube.app.R
import com.dashtube.app.bookmarks.BookmarkManager
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.data.BrowserPreferences
import com.dashtube.app.databinding.ActivityMainBinding
import com.dashtube.app.navigation.NavigationManager
import com.dashtube.app.startpage.StartPageManager
import com.dashtube.app.tabs.TabManager

class MainActivitySetup(
    private val activity: Activity,
    private val binding: ActivityMainBinding,
    private val managers: Managers,
    private val actions: Actions
) {
    constructor(
        activity: Activity,
        binding: ActivityMainBinding,
        browserManagers: com.dashtube.app.main.BrowserManagers,
        actions: Actions
    ) : this(
        activity = activity,
        binding = binding,
        managers = Managers(
            bookmarkManager = browserManagers.bookmarkManager,
            startPageManager = browserManagers.startPageManager,
            tabManager = browserManagers.tabManager,
            uiManager = browserManagers.uiManager,
            navigationManager = browserManagers.navigationManager,
            overlayManager = browserManagers.overlayManager,
            overlayCoordinator = browserManagers.overlayCoordinator
        ),
        actions = actions
    )

    data class Managers(
        val bookmarkManager: BookmarkManager,
        val startPageManager: StartPageManager,
        val tabManager: TabManager,
        val uiManager: BrowserUIManager,
        val navigationManager: NavigationManager,
        val overlayManager: OverlayManager,
        val overlayCoordinator: OverlayNavigationCoordinator
    )

    data class Actions(
        val getWebView: () -> WebView?,
        val getCurrentUrl: () -> String,
        val getLatestReleaseUrl: () -> String,
        val updateNavigationButtons: () -> Unit,
        val handleQuickActionButtonPressed: () -> Unit,
        val showStartPage: () -> Unit,
        val onDesktopModeChanged: (Boolean) -> Unit,
        val onOpenIptvChannels: () -> Unit = {},
        val onExitIptvToYouTube: () -> Unit = {},
        val onPrevIptvChannel: () -> Unit = {},
        val onPlayPauseIptv: () -> Unit = {},
        val onNextIptvChannel: () -> Unit = {}
    )

    fun initializeUi(
        intentUrl: String?,
        shouldForceSessionRestore: Boolean
    ) {
        ViewCompat.setOnApplyWindowInsetsListener(binding.webViewContainer) { _, _ ->
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.progressComposeView) { _, _ ->
            WindowInsetsCompat.CONSUMED
        }
        val effectiveIntentUrl = intentUrl ?: CarPlaybackBridge.consumePendingVideoUrl()
        managers.tabManager.initializeTabs(
            effectiveIntentUrl,
            BrowserPreferences.getHomePageUrl(activity),
            BrowserPreferences.getLastVisitedUrl(activity),
            BrowserPreferences.shouldRestoreTabsOnLaunch(activity),
            BrowserPreferences.shouldResumeLastPageOnLaunch(activity),
            shouldForceSessionRestore
        )

        setupClickListeners()
        setupComposeMenu()
    }

    private fun setupComposeMenu() {
        val menuActions = com.dashtube.app.ui.compose.screens.menu.MenuActions(
            onBack = {
                actions.getWebView()?.let { if (it.canGoBack()) it.goBack() }
                actions.updateNavigationButtons()
            },
            onForward = {
                actions.getWebView()?.let { if (it.canGoForward()) it.goForward() }
                actions.updateNavigationButtons()
            },
            onReload = {
                actions.getWebView()?.reload()
                managers.uiManager.hideMenuOverlay()
            },
            onHome = {
                actions.showStartPage()
                managers.uiManager.hideMenuOverlay()
            },
            onDesktopToggle = { isChecked ->
                BrowserPreferences.setDesktopMode(activity, isChecked)
                actions.onDesktopModeChanged(isChecked)
                managers.uiManager.menuHelper.stateHolder.isDesktopMode = isChecked
            },
            onFullscreenToggle = { isChecked ->
                BrowserPreferences.setFullscreenMode(activity, isChecked)
                managers.uiManager.setImmersiveMode(isChecked)
                managers.uiManager.menuHelper.stateHolder.isFullscreenMode = isChecked
            },
            onNewTab = {
                managers.tabManager.createNewTab(true)
                managers.uiManager.hideMenuOverlay()
            },
            onTabs = {
                managers.overlayCoordinator.openTabs(fromMenu = true)
            },
            onBookmarks = {
                managers.overlayCoordinator.openBookmarks(fromMenu = true)
            },
            onQrCode = {
                managers.overlayCoordinator.openQrCode(actions.getCurrentUrl(), fromMenu = true)
            },
            onCheckUpdate = {
                managers.overlayCoordinator.openVersion(fromMenu = true)
            },
            onSettings = {
                managers.overlayCoordinator.openSettings(fromMenu = true)
            },
            onNavigate = { url ->
                managers.navigationManager.navigateToAddress(url, true)
            },
            onClose = { managers.uiManager.hideMenuOverlay() },
            onGitHub = {
                val uri = Uri.parse(AppConstants.GITHUB_REPO_URL)
                managers.uiManager.openUriExternally(uri)
            },
            onDragDelta = { deltaY ->
                com.dashtube.app.ui.controllers.MenuDragGestureHelper.handleDragDelta(binding, deltaY)
            },
            onDragEnd = { totalDeltaY ->
                com.dashtube.app.ui.controllers.MenuDragGestureHelper.handleDragEnd(binding, totalDeltaY) {
                    managers.uiManager.hideMenuOverlay()
                }
            },
            onProgress = { progress ->
                managers.overlayCoordinator.onScreenProgress(OverlayNavigationCoordinator.OverlayScreen.MENU, progress)
            },
            onDismissFinished = {
                managers.uiManager.onMenuDismissFinished()
            }
        )
        managers.uiManager.menuHelper.setup(binding.menuComposeView, menuActions)
        managers.uiManager.menuHelper.setupMinimalCarControls(
            composeView = binding.fabComposeView,
            onBack = {
                actions.getWebView()?.let { wv ->
                    if (wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        managers.navigationManager.loadUrlFromIntent(CarPlaybackBridge.YOUTUBE_HOME_URL)
                    }
                }
                actions.updateNavigationButtons()
            },
            onYouTubeHome = {
                actions.onExitIptvToYouTube()
                managers.navigationManager.loadUrlFromIntent(CarPlaybackBridge.YOUTUBE_HOME_URL)
            },
            onNetflixHome = {
                actions.onExitIptvToYouTube()
                managers.navigationManager.loadUrlFromIntent(CarPlaybackBridge.NETFLIX_HOME_URL)
            },
            onToggleTheater = {
                actions.getWebView()?.evaluateJavascript(
                    "window.__aabToggleTheater && window.__aabToggleTheater()",
                    null
                )
            },
            onOpenIptvChannels = actions.onOpenIptvChannels,
            onPrevChannel = actions.onPrevIptvChannel,
            onPlayPauseIptv = actions.onPlayPauseIptv,
            onNextChannel = actions.onNextIptvChannel,
            onOpenMenu = {
                actions.handleQuickActionButtonPressed()
            }
        )
        managers.uiManager.menuHelper.updateVersion("v${com.dashtube.app.BuildConfig.VERSION_NAME}")
        val isFullscreen = BrowserPreferences.shouldUseFullscreenMode(activity)
        managers.uiManager.menuHelper.stateHolder.isFullscreenMode = isFullscreen
        if (isFullscreen) {
            managers.uiManager.setImmersiveMode(true)
        }
    }

    private fun setupClickListeners() {
        binding.commonScrimView.setOnClickListener {
            managers.overlayCoordinator.hideAll()
        }

        binding.startPageRoot.setOnClickListener {
            if (managers.startPageManager.isStartPagePhotoOnlyMode) {
                managers.startPageManager.isStartPagePhotoOnlyMode = false
                managers.startPageManager.applyStartPagePhotoOnlyMode()
            }
        }
    }
}
