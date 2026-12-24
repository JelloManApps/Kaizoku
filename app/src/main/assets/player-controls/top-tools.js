// Top-frame-only on-demand Zoom & Element Inspector (never injected into sub-iframes!)
(() => {
    let pickerCandidates = [];
    let pickerHighlightBox = null;

    function setZoomPercent(zoomPercent) {
        try {
            const pct = Number(zoomPercent) || 100;
            document.documentElement.style.zoom = (pct === 100) ? "" : String(pct / 100);
        } catch (_) {}
    }

    function normalizedHost() {
        return (window.location.hostname || "").toLowerCase().replace(/^www\./, "");
    }

    function clearPickerHighlight() {
        if (pickerHighlightBox) {
            try { pickerHighlightBox.remove(); } catch (_) {}
            pickerHighlightBox = null;
        }
    }

    function showPickerHighlightForElement(el) {
        clearPickerHighlight();
        if (!el || !el.getBoundingClientRect) return;
        const rect = el.getBoundingClientRect();
        const box = document.createElement("div");
        box.id = "gtv-picker-highlight";
        box.style.cssText = [
            "position: fixed !important",
            `left: ${Math.max(0, Math.round(rect.left))}px !important`,
            `top: ${Math.max(0, Math.round(rect.top))}px !important`,
            `width: ${Math.max(8, Math.round(rect.width))}px !important`,
            `height: ${Math.max(8, Math.round(rect.height))}px !important`,
            "border: 3px solid #FF2EE6 !important",
            "background: rgba(255, 46, 230, 0.22) !important",
            "box-shadow: 0 0 0 2000px rgba(0,0,0,0.28) !important",
            "z-index: 2147483646 !important",
            "pointer-events: none !important",
            "box-sizing: border-box !important",
            "border-radius: 6px !important"
        ].join(";");
        document.documentElement.appendChild(box);
        pickerHighlightBox = box;
    }

    function hideElementNow(el) {
        if (!el) return;
        try {
            const st = window.getComputedStyle(el);
            const isFixed = st.position === "fixed";
            el.style.setProperty("display", "none", "important");
            el.style.setProperty("visibility", "hidden", "important");
            el.style.setProperty("pointer-events", "none", "important");
            if (isFixed && el.parentElement) {
                for (const sib of el.parentElement.children) {
                    if (sib === el) continue;
                    try {
                        const sst = window.getComputedStyle(sib);
                        if (sst.position !== "fixed") continue;
                        const sr = sib.getBoundingClientRect();
                        const covers = sr.width >= window.innerWidth * 0.85 && sr.height >= window.innerHeight * 0.85;
                        const hasText = ((sib.innerText || sib.textContent || "").trim().length > 0);
                        const hasMedia = !!(sib.querySelector && sib.querySelector("video, iframe, img, input, form"));
                        if (covers && !hasText && !hasMedia) {
                            sib.style.setProperty("display", "none", "important");
                            sib.style.setProperty("visibility", "hidden", "important");
                            sib.style.setProperty("pointer-events", "none", "important");
                        }
                    } catch (_) {}
                }
            }
            if (document.body && window.getComputedStyle(document.body).overflow === "hidden") {
                document.body.style.setProperty("overflow", "auto", "important");
            }
            if (document.documentElement && window.getComputedStyle(document.documentElement).overflow === "hidden") {
                document.documentElement.style.setProperty("overflow", "auto", "important");
            }
        } catch (_) {}
    }

    function escapeCssIdent(str) {
        return str.replace(/([!"#$%&'()*+,./:;<=>?@[\\\]^`{|}~])/g, "\\$1");
    }

    function extractStableClasses(el) {
        if (!el.classList || el.classList.length === 0) return [];
        const stable = [];
        for (const cls of el.classList) {
            if (!cls || cls.length > 36) continue;
            if (cls.includes(":") || cls.includes("[") || cls.includes("/") || cls.includes("!") || cls.includes(".")) continue;
            if (/^[a-z][a-z0-9_-]{1,30}$/i.test(cls)) {
                stable.push(cls);
                if (stable.length >= 3) break;
            }
        }
        return stable;
    }

    function buildSpecificAttrSelector(el) {
        const tag = (el.tagName || "").toLowerCase();
        try {
            if (tag === "a") {
                const href = (el.getAttribute("href") || "").trim();
                if (href.startsWith("http")) {
                    const u = new URL(href);
                    if (u.hostname && u.hostname !== window.location.hostname) {
                        return `a[href*="${u.hostname}"]`;
                    }
                }
            }
            if (tag === "img" || tag === "iframe") {
                const src = (el.getAttribute("src") || "").trim();
                if (src.startsWith("http")) {
                    const u = new URL(src);
                    if (u.hostname && u.hostname !== window.location.hostname) {
                        return `${tag}[src*="${u.hostname}"]`;
                    }
                    const file = u.pathname.split("/").filter(Boolean).pop() || "";
                    if (file.length >= 4 && file.length <= 40 && !file.includes('"')) {
                        return `${tag}[src*="${file}"]`;
                    }
                }
            }
        } catch (_) {}
        return "";
    }

    function buildNthPathSelector(el) {
        const parts = [];
        let cur = el;
        let steps = 0;
        while (cur && cur !== document.body && cur !== document.documentElement && steps < 4) {
            const tag = (cur.tagName || "div").toLowerCase();
            if (cur.id && /^[a-zA-Z][a-zA-Z0-9_-]{1,50}$/.test(cur.id)) {
                parts.unshift(`#${escapeCssIdent(cur.id)}`);
                break;
            }
            const classes = extractStableClasses(cur);
            if (classes.length > 0 && steps > 0) {
                parts.unshift(`${tag}.${classes.map(escapeCssIdent).join(".")}`);
                break;
            }
            let nth = 1;
            let sib = cur.previousElementSibling;
            while (sib) {
                if (sib.tagName === cur.tagName) nth++;
                sib = sib.previousElementSibling;
            }
            parts.unshift(`${tag}:nth-of-type(${nth})`);
            cur = cur.parentElement;
            steps++;
        }
        return parts.join(" > ");
    }

    function buildSelectorForElement(el) {
        const tag = (el.tagName || "div").toLowerCase();
        if (el.id && /^[a-zA-Z][a-zA-Z0-9_-]{1,50}$/.test(el.id)) {
            return { selector: `#${escapeCssIdent(el.id)}`, isUnique: true };
        }
        const attrSel = buildSpecificAttrSelector(el);
        if (attrSel) {
            return { selector: attrSel, isUnique: true };
        }
        const role = el.getAttribute && el.getAttribute("role");
        if (role && (role === "dialog" || role === "alertdialog")) {
            return { selector: `${tag}[role="${role}"]`, isUnique: false };
        }
        const classes = extractStableClasses(el);
        if (classes.length > 0) {
            const clsSel = `${tag}.${classes.map(escapeCssIdent).join(".")}`;
            let matchCount = 0;
            try { matchCount = document.querySelectorAll(clsSel).length; } catch (_) {}
            return { selector: clsSel, isUnique: matchCount === 1 };
        }
        return { selector: buildNthPathSelector(el), isUnique: true };
    }

    function sanitizeHasText(raw) {
        const cleaned = raw
            .replace(/[()[\]{}\\/,;:*+?^$|]/g, " ")
            .replace(/[^\x20-\x7E]/g, " ")
            .replace(/\s+/g, " ")
            .trim();
        if (cleaned.length < 3) return "";
        return cleaned.length > 32 ? cleaned.slice(0, 32).trim() : cleaned;
    }

    function extractHeadlineText(el) {
        try {
            const heading = el.querySelector && el.querySelector("h1, h2, h3, [role='heading']");
            const hText = heading ? sanitizeHasText(heading.innerText || heading.textContent || "") : "";
            if (hText.length >= 3) return hText;

            const raw = (el.innerText || el.textContent || "").trim();
            if (raw.length >= 3) {
                const firstLine = raw.split(/[\n\r|•]/)[0] || "";
                const safeLine = sanitizeHasText(firstLine);
                if (safeLine.length >= 3) return safeLine;
                return sanitizeHasText(raw);
            }
        } catch (_) {}
        return "";
    }

    function inspectElementAtNormalizedPoint(normX, normY) {
        clearPickerHighlight();
        pickerCandidates = [];

        const x = Math.round(Math.max(0, Math.min(1, normX)) * window.innerWidth);
        const y = Math.round(Math.max(0, Math.min(1, normY)) * window.innerHeight);
        const el = document.elementFromPoint(x, y);
        const domain = normalizedHost();

        if (!el || el === document.body || el === document.documentElement) {
            browser.runtime.sendMessage({
                type: "GTV_ELEMENT_PICKED",
                domain,
                defaultIndex: 0,
                candidates: []
            }).catch(() => {});
            return;
        }

        const seenEls = new Set();
        const rawChain = [];
        const ROOT_APP_IDS = /^(root|app|__next|__nuxt|main)$/i;
        let cur = el;
        let depth = 0;
        while (cur && cur !== document.body && cur !== document.documentElement && depth < 12) {
            const curId = (cur.id || "").trim();
            if (ROOT_APP_IDS.test(curId) || cur.tagName === "MAIN") break;
            if (!seenEls.has(cur)) {
                seenEls.add(cur);
                const rect = cur.getBoundingClientRect();
                const style = window.getComputedStyle(cur);
                const isOverlayBackdrop = style.position === "fixed" &&
                    rect.width >= window.innerWidth * 0.55 &&
                    rect.height >= window.innerHeight * 0.45;
                const isModalCard = (cur.getAttribute("role") === "dialog") ||
                    (style.position === "fixed") ||
                    (parseInt(style.zIndex || "0", 10) >= 20 && rect.width >= 200 && rect.height >= 100);
                rawChain.push({ el: cur, rect, isOverlayBackdrop, isModalCard });
            }
            cur = cur.parentElement;
            depth++;
        }

        const chosen = [];
        const addIfNew = (item, label) => {
            if (!item || chosen.some((c) => c.el === item.el)) return;
            chosen.push({ ...item, label });
        };

        const backdrop = rawChain.find((r) => r.isOverlayBackdrop);
        const modalCard = rawChain.find((r) => r.isModalCard && (!backdrop || r.el !== backdrop.el));
        const clicked = rawChain[0];
        const parent = rawChain[1];

        addIfNew(clicked, "Clicked Element");
        if (parent && parent.el !== modalCard?.el && parent.el !== backdrop?.el) {
            addIfNew(parent, "Parent Container");
        }
        const grandParent = rawChain[2];
        if (!modalCard && !backdrop && grandParent &&
            grandParent.rect.width < window.innerWidth * 0.92 &&
            grandParent.rect.height < window.innerHeight * 0.88) {
            addIfNew(grandParent, "Section / Banner Container");
        }
        if (modalCard) addIfNew(modalCard, "Popup / Dialog Box");
        if (backdrop) {
            addIfNew(backdrop, "Full Popup Overlay (Recommended)");
        } else if (modalCard && modalCard.el.parentElement &&
            modalCard.el.parentElement !== document.body &&
            modalCard.el.parentElement !== document.documentElement) {
            const p = modalCard.el.parentElement;
            const hasFixedBackdrop = Array.from(p.children || []).some((sib) => {
                if (sib === modalCard.el) return false;
                try {
                    const st = window.getComputedStyle(sib);
                    const r = sib.getBoundingClientRect();
                    return st.position === "fixed" && r.width >= window.innerWidth * 0.5 && r.height >= window.innerHeight * 0.45;
                } catch (_) { return false; }
            });
            if (hasFixedBackdrop) {
                addIfNew({ el: p, rect: modalCard.rect }, "Full Popup + Backdrop (Recommended)");
            }
        }

        pickerCandidates = chosen.map((item) => {
            const { selector, isUnique } = buildSelectorForElement(item.el);
            const headline = extractHeadlineText(item.el);
            const textMatch = (!isUnique && headline.length >= 3) ? headline : "";
            const ublockRule = textMatch
                ? `${domain}##${selector}:has-text(${textMatch})`
                : `${domain}##${selector}`;

            return {
                el: item.el,
                label: item.label,
                domain,
                selector,
                textMatch,
                ublockRule,
                sizeLabel: `${Math.round(item.rect.width)}×${Math.round(item.rect.height)}px`
            };
        });

        const defaultIndex = pickerCandidates.length - 1;
        if (pickerCandidates[defaultIndex]) {
            showPickerHighlightForElement(pickerCandidates[defaultIndex].el);
        }

        let linkUrl = "";
        let linkLabel = "";
        try {
            const anchor = el.closest && el.closest("a[href]");
            if (anchor && typeof anchor.href === "string" && /^https?:\/\//i.test(anchor.href)) {
                linkUrl = anchor.href;
                linkLabel = ((anchor.innerText || anchor.textContent || "").trim().replace(/\s+/g, " ")).slice(0, 64);
            }
        } catch (_) {}

        browser.runtime.sendMessage({
            type: "GTV_ELEMENT_PICKED",
            domain,
            defaultIndex,
            linkUrl,
            linkLabel,
            candidates: pickerCandidates.map((c) => ({
                label: c.label,
                domain: c.domain,
                selector: c.selector,
                textMatch: c.textMatch,
                ublockRule: c.ublockRule,
                sizeLabel: c.sizeLabel
            }))
        }).catch(() => {});
    }

    function highlightPickerCandidate(index) {
        const item = pickerCandidates[index];
        if (item && item.el) showPickerHighlightForElement(item.el);
    }

    function hidePickerCandidateNow(index) {
        const item = pickerCandidates[index];
        clearPickerHighlight();
        if (item && item.el) hideElementNow(item.el);
        pickerCandidates = [];
    }

    browser.runtime.onMessage.addListener((msg) => {
        if (!msg || typeof msg !== "object") return;
        switch (msg.action) {
            case "SET_ZOOM":
                setZoomPercent(msg.zoomPercent);
                break;
            case "INSPECT_ELEMENT":
                inspectElementAtNormalizedPoint(
                    typeof msg.normX === "number" ? msg.normX : 0.5,
                    typeof msg.normY === "number" ? msg.normY : 0.5
                );
                break;
            case "PICKER_HIGHLIGHT":
                highlightPickerCandidate(typeof msg.index === "number" ? msg.index : 0);
                break;
            case "PICKER_HIDE_NOW":
                hidePickerCandidateNow(typeof msg.index === "number" ? msg.index : 0);
                break;
            case "PICKER_CANCEL":
                clearPickerHighlight();
                pickerCandidates = [];
                break;
        }
    });
})();
