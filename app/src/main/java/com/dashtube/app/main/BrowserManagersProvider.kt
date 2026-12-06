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

package com.dashtube.app.main

import com.dashtube.app.analytics.UmamiTracker
import com.dashtube.app.bookmarks.BookmarkManager
import com.dashtube.app.navigation.NavigationManager
import com.dashtube.app.permissions.PermissionManager
import com.dashtube.app.startpage.StartPageManager
import com.dashtube.app.tabs.TabManager
import com.dashtube.app.ui.BrowserUIManager
import com.dashtube.app.ui.OverlayManager
import com.dashtube.app.ui.ThemeManager

/**
 * Provider interface to resolve managers lazily on demand, breaking circular dependency cycles during initialization.
 */
interface BrowserManagersProvider {
    val umamiTracker: UmamiTracker
    val themeManager: ThemeManager
    val permissionManager: PermissionManager
    val bookmarkManager: BookmarkManager
    val startPageManager: StartPageManager
    val tabManager: TabManager
    val uiManager: BrowserUIManager
    val navigationManager: NavigationManager
    val overlayManager: OverlayManager
    val overlayCoordinator: com.dashtube.app.ui.OverlayNavigationCoordinator
    val webBrowserCallbackFactory: WebBrowserCallbackFactory
}
