/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.car

/**
 * Lightweight CSS/JS enhancements for Netflix web playback (`netflix.com`) on both
 * the Android Auto car display (full-viewport dark player + playback controls bridge)
 * and the phone remote (1-tap casting of titles/episodes to the car screen).
 */
object NetflixCarEnhancer {

    val CAR_NETFLIX_SCRIPT: String = """
        (function() {
            if (!/(^|\.)netflix\.com$/i.test(location.hostname)) return;

            const STYLE_ID = 'aab-car-netflix-style';
            if (!document.getElementById(STYLE_ID)) {
                const style = document.createElement('style');
                style.id = STYLE_ID;
                style.textContent = `
                    html, body {
                        background-color: #000000 !important;
                        color-scheme: dark !important;
                    }
                    .mobile-app-banner,
                    [data-uia="mobile-app-banner"],
                    [data-uia="get-the-app-banner"] {
                        display: none !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(style);
            }

            if (window.__aabCarNetflixInstalled) {
                if (!window.__aabCarSuspended && window.__aabSyncCarMode) {
                    window.__aabSyncCarMode();
                }
                return;
            }
            window.__aabCarNetflixInstalled = true;
            if (typeof window.__aabCarSuspended === 'undefined') {
                window.__aabCarSuspended = false;
            }
            window.__aabUserMuted = false;

            function isWatchPage() {
                return location.pathname.startsWith('/watch');
            }

            function getVideo() {
                return document.querySelector('video');
            }

            function extractMeta() {
                const titleEl = document.querySelector('[data-uia="video-title"] h4') ||
                    document.querySelector('[data-uia="video-title"]') ||
                    document.querySelector('.ellipsize-text h4');
                const rawTitle = (titleEl?.textContent || document.title || 'Netflix')
                    .replace(/\s*-\s*Netflix\s*$/i, '')
                    .trim();
                const subEl = document.querySelector('[data-uia="video-title"] span');
                const subtitle = (subEl?.textContent || 'Netflix').trim();
                return { title: rawTitle || 'Netflix', channel: subtitle || 'Netflix' };
            }

            function reportState() {
                try {
                    if (window.__aabCarSuspended) return;
                    const bridge = window.${YouTubeCarEnhancer.CAR_STATE_BRIDGE_NAME};
                    if (!bridge || !bridge.onStateChanged) return;
                    const video = getVideo();
                    const meta = extractMeta();
                    const payload = {
                        title: meta.title,
                        channel: meta.channel,
                        videoUrl: location.href,
                        isPlaying: !!(video && !video.paused && !video.ended),
                        isMuted: !!(video && video.muted),
                        isWatchPage: isWatchPage(),
                        isTheaterMode: isWatchPage(),
                        isNetflixMode: true,
                        currentTimeSeconds: video && isFinite(video.currentTime) ? Math.floor(video.currentTime) : 0,
                        durationSeconds: video && isFinite(video.duration) ? Math.floor(video.duration) : 0
                    };
                    bridge.onStateChanged(JSON.stringify(payload));
                } catch (_) {}
            }

            function syncCarMode() {
                if (window.__aabCarSuspended) {
                    document.querySelectorAll('video, audio').forEach(function(m) {
                        try { if (!m.paused) m.pause(); } catch (_) {}
                    });
                    return;
                }
                reportState();
            }

            window.__aabSyncCarMode = syncCarMode;
            window.__aabTogglePlay = function() {
                if (window.__aabCarSuspended) return;
                const btn = document.querySelector('[data-uia="control-play-pause-play"], [data-uia="control-play-pause-pause"]');
                if (btn) {
                    btn.click();
                } else {
                    const v = getVideo();
                    if (v) {
                        if (v.paused || v.ended) {
                            const p = v.play();
                            if (p && typeof p.catch === 'function') p.catch(function(){});
                        } else {
                            v.pause();
                        }
                    }
                }
                setTimeout(reportState, 120);
            };
            window.__aabSeekBy = function(seconds) {
                if (window.__aabCarSuspended) return;
                const sec = Number(seconds || 0);
                if (sec < 0) {
                    const backBtn = document.querySelector('[data-uia="control-back10"]');
                    if (backBtn) { backBtn.click(); setTimeout(reportState, 120); return; }
                } else if (sec > 0) {
                    const fwdBtn = document.querySelector('[data-uia="control-forward10"]');
                    if (fwdBtn) { fwdBtn.click(); setTimeout(reportState, 120); return; }
                }
                const v = getVideo();
                if (!v || !isFinite(v.currentTime)) return;
                const dur = isFinite(v.duration) ? v.duration : Number.MAX_SAFE_INTEGER;
                v.currentTime = Math.max(0, Math.min(dur, v.currentTime + sec));
                setTimeout(reportState, 120);
            };
            window.__aabToggleMute = function() {
                if (window.__aabCarSuspended) return;
                const v = getVideo();
                if (!v) return;
                v.muted = !v.muted;
                window.__aabUserMuted = v.muted;
                setTimeout(reportState, 120);
            };
            window.__aabToggleTheater = function() {
                if (window.__aabCarSuspended) return;
                const fsBtn = document.querySelector('[data-uia="control-fullscreen-enter"], [data-uia="control-fullscreen-exit"]');
                if (fsBtn) fsBtn.click();
            };
            window.__aabNextVideo = function() {
                if (window.__aabCarSuspended) return;
                const btn = document.querySelector(
                    '[data-uia="player-skip-intro"], [data-uia="next-episode-seamless-button"], [data-uia="control-next"]'
                );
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
            document.addEventListener('loadedmetadata', reportState, true);
            window.addEventListener('popstate', reportState, true);
            setInterval(syncCarMode, 1500);
            syncCarMode();
        })();
    """.trimIndent()

    val PHONE_NETFLIX_REMOTE_SCRIPT: String = """
        (function() {
            if (!/(^|\.)netflix\.com$/i.test(location.hostname)) return;

            const STYLE_ID = 'aab-phone-netflix-style';
            if (!document.getElementById(STYLE_ID)) {
                const style = document.createElement('style');
                style.id = STYLE_ID;
                style.textContent = `
                    html, body {
                        background-color: #000000 !important;
                        color-scheme: dark !important;
                    }
                    .mobile-app-banner,
                    [data-uia="mobile-app-banner"],
                    [data-uia="get-the-app-banner"] {
                        display: none !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(style);
            }

            if (window.__aabPhoneNetflixInstalled) return;
            window.__aabPhoneNetflixInstalled = true;
            if (typeof window.__aabAutoCastEnabled === 'undefined') {
                window.__aabAutoCastEnabled = false;
            }
            if (typeof window.__aabPhoneSuspended === 'undefined') {
                window.__aabPhoneSuspended = false;
            }

            function isNetflixWatchHref(href) {
                if (!href) return false;
                try {
                    const u = new URL(href, location.origin);
                    return u.pathname.startsWith('/watch/');
                } catch (_) {
                    return false;
                }
            }

            function notifyCar(url) {
                try {
                    if (window.__aabPhoneSuspended) return;
                    const bridge = window.${YouTubeCarEnhancer.PHONE_REMOTE_BRIDGE_NAME};
                    if (bridge && bridge.onVideoSelected) {
                        bridge.onVideoSelected(url);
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

            // Intercept explicit trusted clicks on Netflix watch links when Cast to Car is enabled.
            document.addEventListener('click', function(e) {
                if (!e.isTrusted || window.__aabPhoneSuspended || !window.__aabAutoCastEnabled) return;
                const anchor = e.target && e.target.closest ? e.target.closest('a[href]') : null;
                if (!anchor) return;
                const href = anchor.href || anchor.getAttribute('href');
                if (isNetflixWatchHref(href)) {
                    e.preventDefault();
                    e.stopPropagation();
                    e.stopImmediatePropagation();
                    pauseLocalVideo();
                    notifyCar(new URL(href, location.origin).href);
                }
            }, true);
        })();
    """.trimIndent()
}
