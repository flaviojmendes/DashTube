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

package com.dashtube.app.ui.controllers

import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.dashtube.app.ui.compose.components.CarMinimalControlPill
import com.dashtube.app.ui.compose.screens.menu.BrowserMenuFab
import com.dashtube.app.ui.compose.screens.menu.BrowserMenuSheet
import com.dashtube.app.ui.compose.screens.menu.MenuActions
import com.dashtube.app.ui.compose.screens.menu.MenuStateHolder

/**
 * Helper to manage Compose browser menu lifecycle and reactive state bridge.
 */
class MenuSetupHelper {
    val stateHolder = MenuStateHolder()

    fun setup(composeView: ComposeView, actions: MenuActions) {
        composeView.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                BrowserMenuSheet(
                    stateHolder = stateHolder,
                    actions = actions
                )
            }
        }
    }

    fun setupFab(composeView: ComposeView, onClick: () -> Unit) {
        composeView.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                BrowserMenuFab(
                    stateHolder = stateHolder,
                    onClick = onClick
                )
            }
        }
    }

    fun setupMinimalCarControls(
        composeView: ComposeView,
        onBack: () -> Unit,
        onYouTubeHome: () -> Unit,
        onNetflixHome: () -> Unit,
        onToggleTheater: () -> Unit,
        onOpenIptvChannels: () -> Unit,
        onPrevChannel: () -> Unit,
        onPlayPauseIptv: () -> Unit,
        onNextChannel: () -> Unit,
        onOpenMenu: () -> Unit
    ) {
        composeView.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                CarMinimalControlPill(
                    stateHolder = stateHolder,
                    onBack = onBack,
                    onYouTubeHome = onYouTubeHome,
                    onNetflixHome = onNetflixHome,
                    onToggleTheater = onToggleTheater,
                    onOpenIptvChannels = onOpenIptvChannels,
                    onPrevChannel = onPrevChannel,
                    onPlayPauseIptv = onPlayPauseIptv,
                    onNextChannel = onNextChannel,
                    onOpenMenu = onOpenMenu
                )
            }
        }
    }

    fun showFab() { stateHolder.isFabVisible = true }
    fun hideFab() { stateHolder.isFabVisible = false }
    fun setFabMode(addressBarMode: Boolean) { stateHolder.fabIsAddressBarMode = addressBarMode }

    fun updateNavigation(
        canBack: Boolean,
        canForward: Boolean,
        canRel: Boolean,
        desktop: Boolean,
        canQr: Boolean = false
    ) {
        stateHolder.updateNavigationState(canBack, canForward, canRel, desktop, canQr)
    }

    fun updatePage(url: String, title: String? = null) {
        stateHolder.updatePageInfo(url, title)
    }

    fun updateVersion(version: String) {
        stateHolder.versionName = version
    }

    fun showMenu() {
        stateHolder.isMenuVisible = true
    }

    fun hideMenu() {
        stateHolder.isMenuVisible = false
    }
}
