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

package com.dashtube.app.tabs

import android.content.Context
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.car.YouTubeCarEnhancer
import com.dashtube.app.data.BrowserPreferences
import com.dashtube.app.util.DisplayContextHelper
import com.dashtube.app.web.BrowserCallbacks
import com.dashtube.app.web.SpeechRecognitionBridge
import com.dashtube.app.web.configureWebView
import org.json.JSONObject

/**
 * Factory for instantiating and configuring WebView instances and their associated BrowserTab wrappers.
 */
object BrowserTabFactory {

    fun createTab(
        context: Context,
        tabId: Long,
        initialUrl: String?,
        initialTitle: String,
        activate: Boolean,
        createBrowserCallbacks: (BrowserTab) -> BrowserCallbacks,
        onRequestSpeechMicrophone: (tabId: Long, pageUrl: String?) -> Unit,
        onSanitizeJsExternalUrl: (sourceWebView: android.webkit.WebView, rawUrl: String?) -> Uri?,
        onOpenUriExternally: (Uri) -> Unit,
        onShowMenuButtonTemporarily: () -> Unit
    ): BrowserTab {
        val webViewContext = DisplayContextHelper.resolveWebViewContext(context)
        val tabView = android.webkit.WebView(webViewContext).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true
            visibility = View.GONE
        }

        lateinit var tab: BrowserTab
        val speechBridge = SpeechRecognitionBridge(tabView) { pageUrl ->
            onRequestSpeechMicrophone(tab.id, pageUrl)
        }

        tab = BrowserTab(
            id = tabId,
            webView = tabView,
            speechBridge = speechBridge,
            currentUrl = initialUrl.orEmpty(),
            currentTitle = initialTitle,
            isActive = activate
        )

        configureWebView(
            tabView,
            createBrowserCallbacks(tab),
            BrowserPreferences.shouldUseDesktopMode(context),
            BrowserPreferences.getUserAgentProfile(context),
            BrowserPreferences.isDrmL3EnforcerEnabled(context)
        )
        setupWebMessageListener(tabView, speechBridge)
        setupJavascriptInterface(context, tabView, onSanitizeJsExternalUrl, onOpenUriExternally)
        setupCarPlayerStateInterface(tabView)

        tabView.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !view.hasFocus()) {
                view.requestFocus()
            }
            onShowMenuButtonTemporarily()
            false
        }
        tabView.onPause()

        return tab
    }

    private fun setupWebMessageListener(webView: android.webkit.WebView, speechBridge: SpeechRecognitionBridge) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView,
                SpeechRecognitionBridge.BRIDGE_OBJECT_NAME,
                setOf("*")
            ) { webViewInstance, message, sourceOrigin, isMainFrame, _ ->
                speechBridge.handleWebMessage(message, sourceOrigin, isMainFrame, webViewInstance.url)
            }
        }
    }

    private fun setupJavascriptInterface(
        context: Context,
        webView: android.webkit.WebView,
        onSanitizeJsExternalUrl: (android.webkit.WebView, String?) -> Uri?,
        onOpenUriExternally: (Uri) -> Unit
    ) {
        webView.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun openExternal(url: String) {
                DisplayContextHelper.findActivity(context)?.runOnUiThread {
                    val safeUri = onSanitizeJsExternalUrl(webView, url)
                    if (safeUri != null) {
                        onOpenUriExternally(safeUri)
                    }
                }
            }
        }, "Android")
    }

    private fun setupCarPlayerStateInterface(webView: android.webkit.WebView) {
        webView.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun onStateChanged(jsonPayload: String) {
                if (CarPlaybackBridge.isIptvActive()) return
                runCatching {
                    val obj = JSONObject(jsonPayload)
                    CarPlaybackBridge.updateYouTubePlaybackState(
                        CarPlaybackBridge.CarPlaybackState(
                            title = obj.optString("title"),
                            channel = obj.optString("channel"),
                            videoUrl = obj.optString("videoUrl"),
                            isPlaying = obj.optBoolean("isPlaying"),
                            isMuted = obj.optBoolean("isMuted"),
                            isWatchPage = obj.optBoolean("isWatchPage"),
                            isTheaterMode = obj.optBoolean("isTheaterMode"),
                            isNetflixMode = obj.optBoolean("isNetflixMode"),
                            currentTimeSeconds = obj.optInt("currentTimeSeconds"),
                            durationSeconds = obj.optInt("durationSeconds")
                        )
                    )
                }
            }
        }, YouTubeCarEnhancer.CAR_STATE_BRIDGE_NAME)
    }
}
