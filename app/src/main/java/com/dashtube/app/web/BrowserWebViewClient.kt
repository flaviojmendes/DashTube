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

package com.dashtube.app.web

import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewFeature
import com.dashtube.app.R
import com.dashtube.app.car.CarPlaybackBridge
import com.dashtube.app.car.NetflixCarEnhancer
import com.dashtube.app.car.YouTubeCarEnhancer
import com.dashtube.app.data.BrowserPreferences
import com.dashtube.app.util.DisplayContextHelper

class BrowserWebViewClient(
    private val callbacks: BrowserCallbacks
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        val urlStr = uri?.toString().orEmpty()
        val deepLinkWatch = CarPlaybackBridge.extractNetflixWatchUrlFromDeepLink(urlStr)
        if (deepLinkWatch != null) {
            UserAgentManager.applyNetflixIdentity(view, desktop = true)
            view.loadUrl(deepLinkWatch)
            return true
        }
        if (CarPlaybackBridge.isNetflixHost(uri?.host)) {
            val needDesktop = !CarPlaybackBridge.isNetflixAuthUrl(urlStr)
            if (!UserAgentManager.isNetflixIdentityApplied(view, desktop = needDesktop)) {
                UserAgentManager.applyNetflixIdentity(view, desktop = needDesktop)
                view.loadUrl(urlStr)
                return true
            }
        }
        if (CleartextNavigationHandler.handleCleartextIfNeeded(view, uri, callbacks, onPageStart = false)) {
            return true
        }
        return handleUri(uri)
    }

    private fun handleUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase()
        if (scheme == null || scheme in setOf("http", "https", "about", "file", "data", "javascript")) {
            return false
        }
        return true
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        val stringUrl = url ?: return
        val uri = Uri.parse(stringUrl)
        val scheme = uri.scheme?.lowercase()

        if (scheme == "http") {
            val allowedOnce = view.getTag(R.id.webview_allow_once_uri_tag) as? String
            if (allowedOnce == stringUrl) {
                view.setTag(R.id.webview_allow_once_uri_tag, null)
            } else if (CleartextNavigationHandler.handleCleartextIfNeeded(view, uri, callbacks, onPageStart = true)) {
                return
            }
        }
    }

    override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        view.evaluateJavascript(SpeechRecognitionBridge.POLYFILL_JS, null)
        val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
        if (CarPlaybackBridge.isIptvActive()) {
            view.evaluateJavascript(YouTubeCarEnhancer.PAUSE_ALL_MEDIA_SCRIPT, null)
            view.onPause()
        } else if (CarPlaybackBridge.isNetflixHost(host)) {
            val cm = android.webkit.CookieManager.getInstance()
            cm.flush()
            val currentUrl = url.orEmpty()
            val isAuth = CarPlaybackBridge.isNetflixAuthUrl(currentUrl)
            val cookies = runCatching { cm.getCookie("https://www.netflix.com").orEmpty() }.getOrDefault("")
            val hasSession = cookies.contains("NetflixId=", ignoreCase = true) ||
                cookies.contains("SecureNetflixId=", ignoreCase = true)
            if (!isAuth && hasSession && !UserAgentManager.isNetflixIdentityApplied(view, desktop = true)) {
                UserAgentManager.applyNetflixIdentity(view, desktop = true)
                view.loadUrl(if (CarPlaybackBridge.isNetflixWatchUrl(currentUrl)) currentUrl else CarPlaybackBridge.NETFLIX_HOME_URL)
                return
            }
            if (!isAuth) {
                view.evaluateJavascript(NetflixCarEnhancer.CAR_NETFLIX_SCRIPT, null)
            }
        } else if (CarPlaybackBridge.isYouTubeHost(host)) {
            view.evaluateJavascript(YouTubeCarEnhancer.CAR_YOUTUBE_SCRIPT, null)
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            if (BrowserPreferences.isDrmL3EnforcerEnabled(view.context)) {
                view.evaluateJavascript(WebScripts.DRM_L3_ENFORCER_JS, null)
            }
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.NAVIGATION_LISTENER)) {
            url?.let(callbacks.onUrlChange)
        }
    }

    private var lastRetriedLocalNetworkUrl: String? = null
    private var lastRetriedLocalNetworkAtMs: Long = 0L

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        val message = error.description?.toString().orEmpty()
        if (com.dashtube.app.util.LocalNetworkHelper.isLocalNetworkPermissionMissingError(message)) {
            val code = error.errorCode
            val failed = request.url?.toString().orEmpty()
            val reloadUrl = if (request.isForMainFrame) failed else view.url.orEmpty()
            val now = System.currentTimeMillis()
            val onDenied: (Boolean) -> Unit = { permanentlyDenied ->
                if (request.isForMainFrame) {
                    val noticeParam = if (permanentlyDenied) {
                        val hint = view.context.getString(com.dashtube.app.R.string.local_network_permission_permanently_denied_hint)
                        "&notice=${Uri.encode(hint)}"
                    } else {
                        ""
                    }
                    val assetUrl = "file:///android_asset/error.html?failedUrl=${Uri.encode(failed)}&code=$code&message=${Uri.encode(message)}$noticeParam"
                    try {
                        view.loadUrl(assetUrl)
                    } catch (_: Exception) {
                        callbacks.onError(code, error.description?.toString())
                    }
                }
            }
            val isRecentRetry = reloadUrl == lastRetriedLocalNetworkUrl && (now - lastRetriedLocalNetworkAtMs) < 1_500L
            if (reloadUrl.isNotEmpty() && !isRecentRetry) {
                lastRetriedLocalNetworkUrl = reloadUrl
                lastRetriedLocalNetworkAtMs = now
                callbacks.onLocalNetworkPermissionMissing(reloadUrl, onDenied)
                return
            }
            if (request.isForMainFrame) {
                onDenied(callbacks.isLocalNetworkPermanentlyDenied())
                return
            }
        }

        if (request.isForMainFrame) {
            val code = error.errorCode
            val failed = request.url?.toString().orEmpty()
            val shouldShowErrorPage = when (code) {
                ERROR_HOST_LOOKUP,
                ERROR_CONNECT,
                ERROR_TIMEOUT,
                ERROR_UNKNOWN,
                ERROR_PROXY_AUTHENTICATION -> true
                else -> false
            }

            if (shouldShowErrorPage) {
                val assetUrl = "file:///android_asset/error.html?failedUrl=${Uri.encode(failed)}&code=$code&message=${Uri.encode(message)}"
                try {
                    view.loadUrl(assetUrl)
                } catch (_: Exception) {
                    callbacks.onError(code, error.description?.toString())
                }
                return
            }
        }
        callbacks.onError(error.errorCode, error.description?.toString())
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame) {
            val code = errorResponse.statusCode
            if (code in 400..599 && code != 429) {
                val failed = request.url?.toString().orEmpty()
                val message = errorResponse.reasonPhrase.orEmpty()
                val assetUrl = "file:///android_asset/error.html?failedUrl=${Uri.encode(failed)}&code=$code&message=${Uri.encode(message)}"
                try {
                    view.loadUrl(assetUrl)
                } catch (_: Exception) {
                    callbacks.onError(code, message)
                }
                return
            }
        }
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        val activity = DisplayContextHelper.findActivity(view.context)
        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
            SslErrorHandlerHelper.handleSslError(activity, handler, error)
        } else {
            handler.cancel()
        }
    }

    override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
        val activity = DisplayContextHelper.findActivity(view.context)
        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
            ClientCertHandler.handleClientCertRequest(activity, request)
        } else {
            request.cancel()
        }
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        val parent = view.parent as? ViewGroup
        parent?.removeView(view)
        view.destroy()
        callbacks.onRenderProcessGone(detail.didCrash())
        return true
    }
}
