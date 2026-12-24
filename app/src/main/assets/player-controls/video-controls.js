// Ultra-lean all-frames video player controls (~3.5 KB, 0% idle CPU: zero observers, zero timers)
(() => {
    let unmuteRetryTimer = null;
    let autoUnmuteEnabled = true;
    let currentVideoFit = "normal";
    const autoUnmutedVideos = new WeakSet();

    function applyVideoFit(mode, targetVideo) {
        currentVideoFit = (mode === "fill" || mode === "zoom") ? mode : "normal";
        const videos = targetVideo ? [targetVideo] : Array.from(document.querySelectorAll("video")).filter(isVisibleVideo);
        for (const v of videos) {
            try {
                if (currentVideoFit === "fill") {
                    v.style.setProperty("object-fit", "cover", "important");
                    v.style.setProperty("width", "100%", "important");
                    v.style.setProperty("height", "100%", "important");
                    v.style.removeProperty("transform");
                    v.style.removeProperty("transform-origin");
                } else if (currentVideoFit === "zoom") {
                    v.style.setProperty("object-fit", "cover", "important");
                    v.style.setProperty("width", "100%", "important");
                    v.style.setProperty("height", "100%", "important");
                    v.style.setProperty("transform", "scale(1.12)", "important");
                    v.style.setProperty("transform-origin", "center center", "important");
                } else {
                    v.style.removeProperty("object-fit");
                    v.style.removeProperty("transform");
                    v.style.removeProperty("transform-origin");
                }
            } catch (_) {}
        }
    }

    function isVisibleElement(el) {
        if (!el || !el.getBoundingClientRect) return false;
        try {
            if (el.hidden || el.getAttribute("aria-hidden") === "true") return false;
            const st = window.getComputedStyle(el);
            if (st.display === "none" || st.visibility === "hidden" || parseFloat(st.opacity || "1") < 0.05) {
                return false;
            }
            const r = el.getBoundingClientRect();
            return r.width >= 4 && r.height >= 4;
        } catch (_) {
            return false;
        }
    }

    function isVisibleVideo(v) {
        try {
            const st = window.getComputedStyle(v);
            if (st.display === "none" || st.visibility === "hidden" || parseFloat(st.opacity || "1") < 0.05) {
                return false;
            }
            const r = v.getBoundingClientRect();
            return r.width >= 120 && r.height >= 80;
        } catch (_) {
            return false;
        }
    }

    function findBestVideo() {
        const videos = Array.from(document.querySelectorAll("video")).filter(isVisibleVideo);
        if (videos.length === 0) return null;
        let best = null;
        let bestScore = -1;
        for (const v of videos) {
            const r = v.getBoundingClientRect();
            let score = r.width * r.height;
            if (!v.paused && v.readyState >= 2) score += 10_000_000;
            else if (v.readyState >= 1) score += 1_000_000;
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }

    function findPlayerContainer(video) {
        const container = video.closest(
            ".jwplayer, .clappr-player, .video-js, .plyr, .shaka-video-container, .flowplayer, #player, .video-player, [data-player]"
        );
        if (container && container !== document.body && container !== document.documentElement) {
            return container;
        }
        return video;
    }

    function tryRequestFullscreen(el) {
        const fn = el.requestFullscreen || el.mozRequestFullScreen || el.webkitRequestFullscreen;
        if (typeof fn !== "function") return Promise.reject();
        return Promise.resolve(fn.call(el));
    }

    function enterFullscreen(allowRetry) {
        // Ensure nested iframes at every depth (e.g. DaddyLive stream wrapper -> inner player iframe) allow fullscreen
        try {
            for (const frame of document.querySelectorAll("iframe")) {
                if (!frame.hasAttribute("allowfullscreen")) {
                    frame.setAttribute("allowfullscreen", "true");
                }
                const allow = frame.getAttribute("allow") || "";
                if (!allow.includes("fullscreen")) {
                    frame.setAttribute("allow", allow ? `${allow}; fullscreen` : "fullscreen");
                }
            }
        } catch (_) {}

        const video = findBestVideo();
        if (!video) return;
        if (currentVideoFit !== "normal") {
            applyVideoFit(currentVideoFit, video);
        }

        const target = findPlayerContainer(video);
        tryRequestFullscreen(target).catch(() => {
            if (target !== video) {
                tryRequestFullscreen(video).catch(() => {
                    if (allowRetry && window !== window.top) {
                        setTimeout(() => enterFullscreen(false), 70);
                    }
                });
            } else if (allowRetry && window !== window.top) {
                setTimeout(() => enterFullscreen(false), 70);
            }
        });
    }

    function exitFullscreen() {
        try {
            if (document.fullscreenElement && document.exitFullscreen) {
                document.exitFullscreen().catch(() => {});
            } else if (document.mozFullScreenElement && document.mozCancelFullScreen) {
                document.mozCancelFullScreen();
            }
        } catch (_) {}
    }

    function findVisibleUnmuteOverlay(bestVideo) {
        const container = bestVideo ? (findPlayerContainer(bestVideo) || document) : document;
        const explicitSelectors = [
            "#unmute:not([hidden])",
            'button[aria-label*="unmute" i]',
            '[role="button"][aria-label*="unmute" i]',
            '.jw-icon-volume[aria-label*="Unmute" i]',
            ".vjs-mute-control.vjs-vol-0",
            ".clappr-unmute",
            '.plyr__control[data-plyr="mute"][aria-pressed="true"]'
        ];
        for (const sel of explicitSelectors) {
            try {
                const hit = document.querySelector(sel) || (container !== document ? container.querySelector(sel) : null);
                if (hit && isVisibleElement(hit) && typeof hit.click === "function") {
                    return hit;
                }
            } catch (_) {}
        }

        const textRe = /^(unmute|tap to unmute|click to unmute|click for sound|sound on)$/i;
        try {
            // Outer frames (e.g. ntv.st wrapping dembed.st iframe) often render their own <button>UNMUTE</button>
            // without owning the <video> element directly, so check explicit buttons even when bestVideo is null.
            const selector = bestVideo ? 'button, a, [role="button"], div' : 'button, [role="button"]';
            const root = bestVideo ? container : document;
            const candidates = root.querySelectorAll(selector);
            for (const el of candidates) {
                if (el.childElementCount > 2) continue;
                const txt = (el.innerText || el.textContent || "").trim().replace(/\s+/g, " ");
                if (txt.length >= 6 && txt.length <= 24 && textRe.test(txt) && isVisibleElement(el)) {
                    return el;
                }
            }
        } catch (_) {}
        return null;
    }

    function tryDismissUnmuteOverlay(bestVideo) {
        try {
            const unmuteBtn = findVisibleUnmuteOverlay(bestVideo);
            if (!unmuteBtn) return false;
            unmuteBtn.click();
            if (bestVideo) {
                try {
                    bestVideo.defaultMuted = false;
                    bestVideo.removeAttribute("muted");
                    bestVideo.muted = false;
                    if (typeof bestVideo.volume === "number" && bestVideo.volume < 0.1) {
                        bestVideo.volume = 1.0;
                    }
                } catch (_) {}
            }
            return true;
        } catch (_) {
            return false;
        }
    }

    function setMuteState(muted) {
        autoUnmuteEnabled = !muted;
        if (unmuteRetryTimer !== null) {
            clearTimeout(unmuteRetryTimer);
            unmuteRetryTimer = null;
        }

        const videos = Array.from(document.querySelectorAll("video"));
        for (const v of videos) {
            if (!muted && !isVisibleVideo(v)) continue;
            try {
                if (!muted) {
                    v.defaultMuted = false;
                    v.removeAttribute("muted");
                }
                v.muted = muted;
                if (!muted && typeof v.volume === "number" && v.volume < 0.1) {
                    v.volume = 1.0;
                }
            } catch (_) {}
        }

        if (muted) {
            for (const a of document.querySelectorAll("audio")) {
                try { a.muted = true; } catch (_) {}
            }
        }

        try {
            if (typeof window.jwplayer === "function") {
                const jw = window.jwplayer();
                if (jw && typeof jw.setMute === "function") {
                    jw.setMute(muted);
                    if (!muted && typeof jw.getVolume === "function" && jw.getVolume() < 10 && typeof jw.setVolume === "function") {
                        jw.setVolume(100);
                    }
                }
            }
        } catch (_) {}

        if (!muted) {
            const best = findBestVideo();
            if (!tryDismissUnmuteOverlay(best)) {
                unmuteRetryTimer = setTimeout(() => {
                    unmuteRetryTimer = null;
                    tryDismissUnmuteOverlay(findBestVideo());
                }, 450);
            }
        }
    }

    function togglePlayPauseVideo() {
        const video = findBestVideo();
        if (!video) return;
        try {
            if (video.paused) {
                const p = video.play();
                if (p && typeof p.catch === "function") p.catch(() => {});
            } else {
                video.pause();
            }
        } catch (_) {}
    }

    function seekVideoBy(deltaSec) {
        const video = findBestVideo();
        if (!video) return;
        const delta = Number(deltaSec) || 0;
        if (!delta) return;
        try {
            const cur = Number(video.currentTime);
            if (!Number.isFinite(cur)) return;
            let target = cur + delta;
            if (video.seekable && video.seekable.length > 0) {
                const start = video.seekable.start(0);
                const end = video.seekable.end(video.seekable.length - 1);
                target = Math.max(start, Math.min(end, target));
            } else if (Number.isFinite(video.duration) && video.duration > 0) {
                target = Math.max(0, Math.min(video.duration, target));
            } else {
                target = Math.max(0, target);
            }
            video.currentTime = target;
        } catch (_) {}
    }

    // Zero-polling event hook: GeckoView does not fire MediaSession.onPlay for muted autoplay videos,
    // so unmute once on native HTML5 "playing" and notify outer frames to dismiss any UNMUTE overlay.
    document.addEventListener("playing", (ev) => {
        if (!autoUnmuteEnabled) return;
        const v = ev && ev.target;
        if (!v || v.tagName !== "VIDEO") return;
        if (!isVisibleVideo(v)) return;
        const firstTime = !autoUnmutedVideos.has(v);
        if (!firstTime && !v.muted) return;
        autoUnmutedVideos.add(v);
        try {
            v.defaultMuted = false;
            v.removeAttribute("muted");
            v.muted = false;
            if (typeof v.volume === "number" && v.volume < 0.1) {
                v.volume = 1.0;
            }
        } catch (_) {}
        tryDismissUnmuteOverlay(v);
        try {
            browser.runtime.sendMessage({ type: "GTV_VIDEO_PLAYING" }).catch(() => {});
        } catch (_) {}
    }, true);

    browser.runtime.onMessage.addListener((msg) => {
        if (!msg || typeof msg !== "object") return;
        switch (msg.action) {
            case "ENTER_FULLSCREEN":
                enterFullscreen(true);
                break;
            case "EXIT_FULLSCREEN":
                exitFullscreen();
                break;
            case "SET_MUTE":
                setMuteState(!!msg.muted);
                break;
            case "SYNC_AUTO_UNMUTE":
                autoUnmuteEnabled = !!msg.enabled;
                break;
            case "DISMISS_UNMUTE_OVERLAY":
                if (autoUnmuteEnabled) {
                    const best = findBestVideo();
                    if (!tryDismissUnmuteOverlay(best)) {
                        if (unmuteRetryTimer !== null) clearTimeout(unmuteRetryTimer);
                        unmuteRetryTimer = setTimeout(() => {
                            unmuteRetryTimer = null;
                            if (autoUnmuteEnabled) tryDismissUnmuteOverlay(findBestVideo());
                        }, 450);
                    }
                }
                break;
            case "TOGGLE_PLAY_PAUSE":
                togglePlayPauseVideo();
                break;
            case "SEEK_BY":
                seekVideoBy(msg.deltaSec);
                break;
            case "SET_VIDEO_FIT":
                applyVideoFit(msg.mode || "normal");
                break;
        }
    });
})();
