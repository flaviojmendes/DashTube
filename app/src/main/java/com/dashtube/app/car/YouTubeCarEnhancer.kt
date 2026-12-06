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

package com.dashtube.app.car

/**
 * Lightweight, self-contained CSS/JS enhancements that turn mobile YouTube (`m.youtube.com`) into:
 * 1. A clean, dark, theater-first native car player on the Android Auto display.
 * 2. A fast, distraction-free YouTube video picker & remote on the phone display.
 */
object YouTubeCarEnhancer {

    const val CAR_STATE_BRIDGE_NAME = "CarPlayerState"
    const val PHONE_REMOTE_BRIDGE_NAME = "PhoneRemoteBridge"

    /**
     * Immediately suspends YouTube autoplay timers, pauses and mutes all HTML5 `<video>` / `<audio>`
     * elements, and clears MediaSession playback state so a hidden WebView can never steal AudioFocus
     * from IPTV or resume playback in the background.
     */
    const val PAUSE_ALL_MEDIA_SCRIPT: String = """
        (function() {
            window.__aabCarSuspended = true;
            window.__aabPhoneSuspended = true;
            if (Array.isArray(window.__aabAutoPlayTimers)) {
                window.__aabAutoPlayTimers.forEach(function(id) { clearTimeout(id); });
                window.__aabAutoPlayTimers = [];
            }
            document.querySelectorAll('video, audio').forEach(function(m) {
                try {
                    m.autoplay = false;
                    m.pause();
                    m.muted = true;
                } catch (_) {}
            });
            try {
                if (navigator.mediaSession) {
                    navigator.mediaSession.playbackState = 'none';
                }
            } catch (_) {}
        })();
    """

    /**
     * Re-enables the YouTube car script after explicitly returning from IPTV to YouTube.
     */
    const val RESUME_CAR_SCRIPT: String = """
        (function() {
            window.__aabCarSuspended = false;
            document.querySelectorAll('video').forEach(function(v) {
                try {
                    if (!window.__aabUserMuted) {
                        v.muted = false;
                    }
                } catch (_) {}
            });
            if (window.__aabSyncCarMode) {
                window.__aabSyncCarMode();
            }
        })();
    """

    /**
     * Re-enables the phone YouTube browser after switching back to the YouTube tab.
     */
    const val RESUME_PHONE_SCRIPT: String = """
        (function() {
            window.__aabPhoneSuspended = false;
        })();
    """

    val CAR_YOUTUBE_SCRIPT: String = """
        (function() {
            if (!/(^|\.)youtube\.com$/i.test(location.hostname)) return;

            const STYLE_ID = 'aab-car-yt-style';
            if (!document.getElementById(STYLE_ID)) {
                const style = document.createElement('style');
                style.id = STYLE_ID;
                style.textContent = `
                    html, body, ytm-app {
                        background-color: #000000 !important;
                        color-scheme: dark !important;
                    }
                    ytm-app-banner,
                    ytm-promo-renderer,
                    ytm-mealbar-promo-renderer,
                    .open-app-button,
                    .mobile-topbar-header-sign-in-button,
                    ytm-pivot-bar-renderer[aria-label*="Open"] {
                        display: none !important;
                    }
                    html.aab-car-theater,
                    html.aab-car-theater body {
                        overflow: hidden !important;
                        background: #000000 !important;
                    }
                    html.aab-car-theater ytm-mobile-topbar-renderer,
                    html.aab-car-theater ytm-pivot-bar-renderer,
                    html.aab-car-theater ytm-watch > ytm-single-column-watch-next-results-renderer,
                    html.aab-car-theater .watch-below-the-player {
                        display: none !important;
                    }
                    html.aab-car-theater #player-container-id,
                    html.aab-car-theater .player-container {
                        position: fixed !important;
                        inset: 0 !important;
                        width: 100vw !important;
                        height: 100vh !important;
                        max-height: 100vh !important;
                        margin: 0 !important;
                        padding: 0 !important;
                        z-index: 9998 !important;
                        background: #000000 !important;
                    }
                    html.aab-car-theater #player,
                    html.aab-car-theater .html5-video-player,
                    html.aab-car-theater .html5-video-container {
                        width: 100vw !important;
                        height: 100vh !important;
                        max-height: 100vh !important;
                    }
                    html.aab-car-theater video.html5-main-video {
                        width: 100vw !important;
                        height: 100vh !important;
                        left: 0 !important;
                        top: 0 !important;
                        object-fit: contain !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(style);
            }

            if (window.__aabCarYouTubeInstalled) {
                if (!window.__aabCarSuspended && window.__aabSyncCarMode) {
                    window.__aabSyncCarMode();
                }
                return;
            }
            window.__aabCarYouTubeInstalled = true;
            if (typeof window.__aabCarSuspended === 'undefined') {
                window.__aabCarSuspended = false;
            }
            window.__aabAutoPlayTimers = [];
            window.__aabUserMuted = false;

            let lastWatchKey = '';
            let userExitedTheaterForKey = '';

            function isWatchPage() {
                return location.pathname === '/watch' ||
                    location.pathname.startsWith('/shorts/') ||
                    location.pathname.startsWith('/live/');
            }

            function getWatchKey() {
                try {
                    const u = new URL(location.href);
                    if (u.pathname === '/watch') {
                        return 'w:' + (u.searchParams.get('v') || '');
                    }
                    if (u.pathname.startsWith('/shorts/') || u.pathname.startsWith('/live/')) {
                        return u.pathname;
                    }
                } catch (_) {}
                return '';
            }

            function getVideo() {
                return document.querySelector('video.html5-main-video') || document.querySelector('video');
            }

            function setTheater(enabled) {
                const key = getWatchKey();
                if (enabled && isWatchPage()) {
                    document.documentElement.classList.add('aab-car-theater');
                    userExitedTheaterForKey = '';
                } else {
                    document.documentElement.classList.remove('aab-car-theater');
                    if (isWatchPage()) {
                        userExitedTheaterForKey = key;
                    }
                }
                reportState();
            }

            function extractMeta() {
                const rawTitle = (
                    document.querySelector('h2.slim-video-information-title')?.textContent ||
                    document.querySelector('ytm-slim-video-metadata-section-renderer h2')?.textContent ||
                    document.title || ''
                ).replace(/\s*-\s*YouTube\s*$/i, '').trim();
                const channel = (
                    document.querySelector('.slim-owner-channel-name')?.textContent ||
                    document.querySelector('ytm-slim-owner-renderer .yt-core-attributed-string')?.textContent ||
                    ''
                ).trim();
                return { title: rawTitle, channel: channel };
            }

            function reportState() {
                try {
                    if (window.__aabCarSuspended) return;
                    if (!window.$CAR_STATE_BRIDGE_NAME || !window.$CAR_STATE_BRIDGE_NAME.onStateChanged) return;
                    const video = getVideo();
                    const meta = extractMeta();
                    const payload = {
                        title: meta.title,
                        channel: meta.channel,
                        videoUrl: location.href,
                        isPlaying: !!(video && !video.paused && !video.ended),
                        isMuted: !!(video && video.muted),
                        isWatchPage: isWatchPage(),
                        isTheaterMode: document.documentElement.classList.contains('aab-car-theater'),
                        currentTimeSeconds: video && isFinite(video.currentTime) ? Math.floor(video.currentTime) : 0,
                        durationSeconds: video && isFinite(video.duration) ? Math.floor(video.duration) : 0
                    };
                    window.$CAR_STATE_BRIDGE_NAME.onStateChanged(JSON.stringify(payload));
                } catch (_) {}
            }

            function tryAutoPlay() {
                if (window.__aabCarSuspended || document.visibilityState !== 'visible') return;
                const video = getVideo();
                if (!video) return;
                if (video.paused && !video.ended) {
                    const p = video.play();
                    if (p && typeof p.catch === 'function') p.catch(function(){});
                }
            }

            function syncCarMode() {
                if (window.__aabCarSuspended) {
                    document.querySelectorAll('video, audio').forEach(function(m) {
                        try { if (!m.paused) m.pause(); } catch (_) {}
                    });
                    return;
                }
                if (isWatchPage()) {
                    const key = getWatchKey();
                    if (key && key !== lastWatchKey) {
                        lastWatchKey = key;
                        if (userExitedTheaterForKey !== key) {
                            document.documentElement.classList.add('aab-car-theater');
                        }
                        if (document.visibilityState === 'visible') {
                            window.__aabAutoPlayTimers.push(setTimeout(tryAutoPlay, 250));
                            window.__aabAutoPlayTimers.push(setTimeout(tryAutoPlay, 900));
                        }
                    }
                } else {
                    lastWatchKey = '';
                    document.documentElement.classList.remove('aab-car-theater');
                }
                reportState();
            }

            window.__aabSyncCarMode = syncCarMode;
            window.__aabTogglePlay = function() {
                if (window.__aabCarSuspended) return;
                const v = getVideo();
                if (!v) return;
                if (v.paused || v.ended) {
                    const p = v.play();
                    if (p && typeof p.catch === 'function') p.catch(function(){});
                } else {
                    v.pause();
                }
                setTimeout(reportState, 80);
            };
            window.__aabSeekBy = function(seconds) {
                if (window.__aabCarSuspended) return;
                const v = getVideo();
                if (!v || !isFinite(v.currentTime)) return;
                const dur = isFinite(v.duration) ? v.duration : Number.MAX_SAFE_INTEGER;
                v.currentTime = Math.max(0, Math.min(dur, v.currentTime + Number(seconds || 0)));
                setTimeout(reportState, 80);
            };
            window.__aabToggleMute = function() {
                if (window.__aabCarSuspended) return;
                const v = getVideo();
                if (!v) return;
                v.muted = !v.muted;
                window.__aabUserMuted = v.muted;
                setTimeout(reportState, 80);
            };
            window.__aabToggleTheater = function() {
                if (window.__aabCarSuspended) return;
                const active = document.documentElement.classList.contains('aab-car-theater');
                setTheater(!active);
            };
            window.__aabNextVideo = function() {
                if (window.__aabCarSuspended) return;
                const btn = document.querySelector('.ytp-next-button, button[aria-label*="Next" i]');
                if (btn) btn.click();
            };

            document.addEventListener('play', function(e) {
                if (window.__aabCarSuspended) {
                    try { e.target && e.target.pause && e.target.pause(); } catch (_) {}
                    return;
                }
                reportState();
            }, true);
            document.addEventListener('pause', reportState, true);
            document.addEventListener('volumechange', reportState, true);
            document.addEventListener('loadedmetadata', syncCarMode, true);
            window.addEventListener('yt-navigate-finish', syncCarMode, true);
            window.addEventListener('popstate', syncCarMode, true);
            setInterval(syncCarMode, 1200);
            syncCarMode();
        })();
    """.trimIndent()

    val PHONE_YOUTUBE_REMOTE_SCRIPT: String = """
        (function() {
            if (!/(^|\.)youtube\.com$/i.test(location.hostname)) return;

            const STYLE_ID = 'aab-phone-remote-style';
            if (!document.getElementById(STYLE_ID)) {
                const style = document.createElement('style');
                style.id = STYLE_ID;
                style.textContent = `
                    html, body, ytm-app {
                        background-color: #000000 !important;
                        color-scheme: dark !important;
                    }
                    ytm-app-banner,
                    ytm-promo-renderer,
                    ytm-mealbar-promo-renderer,
                    .open-app-button {
                        display: none !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(style);
            }

            if (window.__aabPhoneRemoteInstalled) return;
            window.__aabPhoneRemoteInstalled = true;
            if (typeof window.__aabAutoCastEnabled === 'undefined') {
                window.__aabAutoCastEnabled = true;
            }
            if (typeof window.__aabPhoneSuspended === 'undefined') {
                window.__aabPhoneSuspended = false;
            }

            function isVideoLink(href) {
                if (!href) return false;
                try {
                    const u = new URL(href, location.origin);
                    return u.pathname === '/watch' ||
                        u.pathname.startsWith('/shorts/') ||
                        u.pathname.startsWith('/live/');
                } catch (_) {
                    return false;
                }
            }

            function notifyCar(url) {
                try {
                    if (window.__aabPhoneSuspended) return;
                    if (window.$PHONE_REMOTE_BRIDGE_NAME && window.$PHONE_REMOTE_BRIDGE_NAME.onVideoSelected) {
                        window.$PHONE_REMOTE_BRIDGE_NAME.onVideoSelected(url);
                    }
                } catch (_) {}
            }

            function pauseLocalVideo() {
                document.querySelectorAll('video, audio').forEach(function(v) {
                    try { v.pause(); v.muted = true; } catch (_) {}
                });
            }

            document.addEventListener('play', function(e) {
                if (window.__aabPhoneSuspended || window.__aabAutoCastEnabled) {
                    try { e.target && e.target.pause && e.target.pause(); } catch (_) {}
                }
            }, true);

            // Only intercept explicit, trusted user taps on video links so background YouTube SPA
            // refreshes or history transitions can never hijack an active IPTV session on the car.
            document.addEventListener('click', function(e) {
                if (!e.isTrusted || window.__aabPhoneSuspended || !window.__aabAutoCastEnabled) return;
                const anchor = e.target && e.target.closest ? e.target.closest('a[href]') : null;
                if (!anchor) return;
                const href = anchor.href || anchor.getAttribute('href');
                if (isVideoLink(href)) {
                    e.preventDefault();
                    e.stopPropagation();
                    e.stopImmediatePropagation();
                    pauseLocalVideo();
                    notifyCar(new URL(href, location.origin).href);
                }
            }, true);
        })();
    """.trimIndent()

    fun setPhoneAutoCastScript(enabled: Boolean): String =
        "window.__aabAutoCastEnabled = ${if (enabled) "true" else "false"};"
}
