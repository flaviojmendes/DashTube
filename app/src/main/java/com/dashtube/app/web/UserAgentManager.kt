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

import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.dashtube.app.R
import com.dashtube.app.data.BrowserPreferences
import com.dashtube.app.model.UserAgentProfile

object UserAgentManager {
    private const val DESKTOP_INITIAL_SCALE_PERCENT = 100
    private const val DESKTOP_BITNESS = 64
    private const val FALLBACK_CHROME_VERSION = "135.0.0.0"
    private const val FIREFOX_VERSION = "136.0"
    private const val SAMSUNG_VERSION = "28.0"
    private const val SAMSUNG_CHROMIUM_VERSION = "130.0.0.0"
    private const val ANDROID_PLATFORM_VERSION = "10.0.0"
    private const val WINDOWS_PLATFORM_VERSION = "10.0.0"
    private const val LINUX_PLATFORM_VERSION = "6.0.0"
    private const val MACOS_PLATFORM_VERSION = "14.0.0"
    private const val IOS_PLATFORM_VERSION = "17.0.0"
    private const val NETFLIX_DESKTOP_TAG = "netflix_desktop_linux"
    private const val NETFLIX_MOBILE_TAG = "netflix_mobile_android"

    private val CHROME_VERSION_REGEX = Regex("""Chrome/(\d+\.\d+\.\d+\.\d+)""")
    @Volatile
    private var cachedChromeVersion: String? = null

    private fun resolveChromeVersion(context: Context): String {
        cachedChromeVersion?.let { return it }
        val detected = runCatching {
            val defaultUa = WebSettings.getDefaultUserAgent(context)
            CHROME_VERSION_REGEX.find(defaultUa)?.groupValues?.getOrNull(1)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: FALLBACK_CHROME_VERSION
        cachedChromeVersion = detected
        return detected
    }

    private fun mobileChromeUa(version: String): String =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Mobile Safari/537.36"

    private fun windowsChromeUa(version: String): String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36"

    private fun linuxDesktopChromeUa(version: String): String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36"

    private const val SAFARI_MAC_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0_0) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
    private const val SAFARI_IOS_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    private const val MOBILE_FIREFOX_UA = "Mozilla/5.0 (Android 10; Mobile; rv:${FIREFOX_VERSION}) Gecko/${FIREFOX_VERSION} Firefox/${FIREFOX_VERSION}"
    private const val WINDOWS_FIREFOX_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:${FIREFOX_VERSION}) Gecko/20100101 Firefox/${FIREFOX_VERSION}"
    private fun mobileEdgeUa(version: String): String =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Mobile Safari/537.36 EdgA/$version"
    private fun windowsEdgeUa(version: String): String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36 Edg/$version"
    private const val MOBILE_SAMSUNG_UA = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/${SAMSUNG_VERSION} Chrome/${SAMSUNG_CHROMIUM_VERSION} Mobile Safari/537.36"

    fun isNetflixIdentityApplied(webView: WebView, desktop: Boolean): Boolean {
        val expectedTag = if (desktop) NETFLIX_DESKTOP_TAG else NETFLIX_MOBILE_TAG
        val chromeVersion = resolveChromeVersion(webView.context)
        val expectedUa = if (desktop) linuxDesktopChromeUa(chromeVersion) else mobileChromeUa(chromeVersion)
        return webView.getTag(R.id.webview_user_agent_profile_tag) == expectedTag &&
            webView.settings.userAgentString == expectedUa
    }

    /**
     * Applies a genuine Chromium identity matching the device's real Android System WebView version:
     * - `desktop = false`: clean Mobile Android Chrome (strips `; wv` and `Version/4.0`), ideal for
     *   Netflix sign-in and phone-sized browsing without tripping anti-bot platform checks.
     * - `desktop = true`: Chrome-for-Android's native Desktop Linux identity (`X11; Linux x86_64`),
     *   consistent with Android's Linux kernel while unlocking Netflix's HTML5 web player.
     */
    fun applyNetflixIdentity(webView: WebView, desktop: Boolean) {
        val chromeVersion = resolveChromeVersion(webView.context)
        webView.setTag(
            R.id.webview_user_agent_profile_tag,
            if (desktop) NETFLIX_DESKTOP_TAG else NETFLIX_MOBILE_TAG
        )
        webView.settings.userAgentString = if (desktop) {
            linuxDesktopChromeUa(chromeVersion)
        } else {
            mobileChromeUa(chromeVersion)
        }
        webView.settings.useWideViewPort = desktop
        webView.settings.loadWithOverviewMode = desktop
        webView.setInitialScale(if (desktop) 0 else mobileInitialScalePercent(webView))
        webView.settings.textZoom = 100

        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            val metadata = UserAgentMetadata.Builder()
                .setBrandVersionList(chromiumBrandVersions("Google Chrome", chromeVersion, chromeVersion))
                .setFullVersion(chromeVersion)
                .setPlatform(if (desktop) "Linux" else "Android")
                .setPlatformVersion(if (desktop) LINUX_PLATFORM_VERSION else ANDROID_PLATFORM_VERSION)
                .setArchitecture(if (desktop) "x86" else "")
                .setModel("")
                .setMobile(!desktop)
                .setBitness(if (desktop) DESKTOP_BITNESS else UserAgentMetadata.BITNESS_DEFAULT)
                .setWow64(false)
                .build()
            WebSettingsCompat.setUserAgentMetadata(webView.settings, metadata)
        }
    }

    fun isBrowserIdentityApplied(webView: WebView, profile: UserAgentProfile, desktop: Boolean): Boolean {
        return webView.getTag(R.id.webview_user_agent_profile_tag) == profile.storageKey &&
            webView.settings.userAgentString == buildUserAgent(webView.context, profile, desktop)
    }

    fun applyBrowserIdentity(webView: WebView, profile: UserAgentProfile, desktop: Boolean) {
        webView.setTag(R.id.webview_user_agent_profile_tag, profile.storageKey)
        webView.settings.userAgentString = buildUserAgent(webView.context, profile, desktop)
        webView.settings.useWideViewPort = desktop
        webView.settings.loadWithOverviewMode = desktop

        val scalePercent = BrowserPreferences.getGlobalScalePercent(webView.context)
        if (desktop) {
            webView.setInitialScale(0)
            webView.settings.textZoom = scalePercent
        } else {
            webView.setInitialScale(mobileInitialScalePercent(webView))
            webView.settings.textZoom = 100
        }

        applyUserAgentMetadata(webView, profile, desktop)
    }

    fun applyUserAgentMetadata(webView: WebView, profile: UserAgentProfile, desktop: Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            return
        }

        val chromeVersion = resolveChromeVersion(webView.context)
        val metadata = when (profile) {
            UserAgentProfile.ANDROID_CHROME -> buildChromeUserAgentMetadata(desktop, chromeVersion)
            UserAgentProfile.SAFARI -> buildSafariLikeUserAgentMetadata(desktop)
            UserAgentProfile.FIREFOX -> buildFirefoxUserAgentMetadata(desktop)
            UserAgentProfile.EDGE -> buildChromiumUserAgentMetadata(desktop, "Microsoft Edge", chromeVersion, chromeVersion)
            UserAgentProfile.SAMSUNG_INTERNET -> if (desktop) {
                buildChromeUserAgentMetadata(desktop = true, chromeVersion = chromeVersion)
            } else {
                buildChromiumUserAgentMetadata(desktop = false, "Samsung Internet", SAMSUNG_VERSION, SAMSUNG_CHROMIUM_VERSION)
            }
            UserAgentProfile.CUSTOM -> UserAgentMetadata.Builder()
                .setMobile(buildUserAgent(webView.context, profile, desktop).contains("Mobile"))
                .build()
        }
        WebSettingsCompat.setUserAgentMetadata(webView.settings, metadata)
    }

    fun buildUserAgent(context: Context, profile: UserAgentProfile, desktop: Boolean): String {
        val chromeVersion = resolveChromeVersion(context)
        return when (profile) {
            UserAgentProfile.ANDROID_CHROME -> if (desktop) windowsChromeUa(chromeVersion) else mobileChromeUa(chromeVersion)
            UserAgentProfile.SAFARI -> if (desktop) SAFARI_MAC_UA else SAFARI_IOS_UA
            UserAgentProfile.FIREFOX -> if (desktop) WINDOWS_FIREFOX_UA else MOBILE_FIREFOX_UA
            UserAgentProfile.EDGE -> if (desktop) windowsEdgeUa(chromeVersion) else mobileEdgeUa(chromeVersion)
            UserAgentProfile.SAMSUNG_INTERNET -> if (desktop) windowsChromeUa(chromeVersion) else MOBILE_SAMSUNG_UA
            UserAgentProfile.CUSTOM -> {
                val customUa = BrowserPreferences.getCustomUserAgent(context)
                if (customUa.isBlank()) {
                    if (desktop) windowsChromeUa(chromeVersion) else mobileChromeUa(chromeVersion)
                } else {
                    customUa
                }
            }
        }
    }

    fun buildChromeUserAgentMetadata(desktop: Boolean, chromeVersion: String = FALLBACK_CHROME_VERSION): UserAgentMetadata {
        return buildChromiumUserAgentMetadata(desktop, "Google Chrome", chromeVersion, chromeVersion)
    }

    fun buildChromiumUserAgentMetadata(
        desktop: Boolean,
        brand: String,
        brandVersion: String,
        chromiumVersion: String
    ): UserAgentMetadata {
        return UserAgentMetadata.Builder()
            .setBrandVersionList(chromiumBrandVersions(brand, brandVersion, chromiumVersion))
            .setFullVersion(brandVersion)
            .setPlatform(if (desktop) "Windows" else "Android")
            .setPlatformVersion(if (desktop) WINDOWS_PLATFORM_VERSION else ANDROID_PLATFORM_VERSION)
            .setArchitecture(if (desktop) "x86" else "")
            .setModel("")
            .setMobile(!desktop)
            .setBitness(if (desktop) DESKTOP_BITNESS else UserAgentMetadata.BITNESS_DEFAULT)
            .setWow64(false)
            .build()
    }

    fun buildFirefoxUserAgentMetadata(desktop: Boolean): UserAgentMetadata {
        return UserAgentMetadata.Builder()
            .setPlatform(if (desktop) "Windows" else "Android")
            .setPlatformVersion(if (desktop) WINDOWS_PLATFORM_VERSION else ANDROID_PLATFORM_VERSION)
            .setArchitecture(if (desktop) "x86" else "")
            .setModel("")
            .setMobile(!desktop)
            .setBitness(if (desktop) DESKTOP_BITNESS else UserAgentMetadata.BITNESS_DEFAULT)
            .setWow64(false)
            .build()
    }

    fun buildSafariLikeUserAgentMetadata(desktop: Boolean): UserAgentMetadata {
        return UserAgentMetadata.Builder()
            .setPlatform(if (desktop) "macOS" else "iOS")
            .setPlatformVersion(if (desktop) MACOS_PLATFORM_VERSION else IOS_PLATFORM_VERSION)
            .setArchitecture(if (desktop) "arm" else "")
            .setModel("")
            .setMobile(!desktop)
            .setBitness(if (desktop) DESKTOP_BITNESS else UserAgentMetadata.BITNESS_DEFAULT)
            .setWow64(false)
            .build()
    }

    fun chromiumBrandVersions(
        brand: String,
        brandVersion: String,
        chromiumVersion: String
    ): List<UserAgentMetadata.BrandVersion> {
        return listOf(
            UserAgentMetadata.BrandVersion.Builder()
                .setBrand("Not;A=Brand")
                .setMajorVersion("99")
                .setFullVersion("99.0.0.0")
                .build(),
            UserAgentMetadata.BrandVersion.Builder()
                .setBrand(brand)
                .setMajorVersion(brandVersion.substringBefore('.'))
                .setFullVersion(brandVersion)
                .build(),
            UserAgentMetadata.BrandVersion.Builder()
                .setBrand("Chromium")
                .setMajorVersion(chromiumVersion.substringBefore('.'))
                .setFullVersion(chromiumVersion)
                .build()
        )
    }

    private fun mobileInitialScalePercent(webView: WebView): Int {
        return (webView.context.resources.displayMetrics.density * 100).toInt()
    }
}
