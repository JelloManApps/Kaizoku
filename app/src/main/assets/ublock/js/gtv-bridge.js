// Native GeckoTV bridge: allows Kaizoku's long-press Element Blocker, Per-Site
// Blocked Elements manager, and GeckoView popup-tab guard to use uBlock Origin's
// own native "My filters" storage and live filtering engines (zero duplicate engine).
import { broadcast } from './broadcast.js';
import cosmeticFilteringEngine from './cosmetic-filtering.js';
import {
    sessionFirewall,
    sessionSwitches,
    sessionURLFiltering,
} from './filtering-engines.js';
import {
    domainFromHostname,
    hostnameFromURI,
} from './uri-utils.js';
import µb from './background.js';

(() => {
    const NATIVE_APP = 'gtv_ublock_bridge';
    let port = null;
    let reconnectTimer = null;

    function scheduleReconnect() {
        if (reconnectTimer) return;
        reconnectTimer = setTimeout(() => {
            reconnectTimer = null;
            connect();
        }, 1500);
    }

    function urlsMatchIgnoringScheme(a, b) {
        if (typeof a !== 'string' || typeof b !== 'string') return false;
        if (!a || !b) return false;
        const pa = a.indexOf('://');
        const pb = b.indexOf('://');
        const na = pa !== -1 ? a.slice(pa) : a;
        const nb = pb !== -1 ? b.slice(pb) : b;
        return na === nb;
    }

    function incrementOpenerPopupBadge(openerURL) {
        try {
            const openerHost = hostnameFromURI(openerURL);
            if (!openerHost) return;
            for (const [tabId, pageStore] of µb.pageStores) {
                if (pageStore && pageStore.tabHostname === openerHost) {
                    pageStore.popupBlockedCount = (pageStore.popupBlockedCount || 0) + 1;
                    if (pageStore.counts && pageStore.counts.blocked) {
                        pageStore.counts.blocked.any += 1;
                    }
                    µb.incrementRequestStats(1, 0);
                    if (µb.userSettings.showIconBadge) {
                        µb.updateToolbarIcon(tabId, 0b010);
                    }
                    break;
                }
            }
        } catch (_) {}
    }

    // GeckoView on Android does not fire browser.webNavigation.onCreatedNavigationTarget
    // for NavigationDelegate.onNewSession, so uBlock's built-in tab.js $popup blocker
    // cannot see click-hijack popups (e.g. AdCash aclib.runPop). Bridge it here using
    // uBlock's own live staticNetFilteringEngine, switches, and maybeGoodPopup click check!
    function handleCheckPopup(msg) {
        const requestId = msg.requestId || 0;
        const openerURL = typeof msg.openerURL === 'string' ? msg.openerURL.trim() : '';
        const targetURL = typeof msg.targetURL === 'string' ? msg.targetURL.trim() : '';
        const strictCrossOrigin = msg.strictCrossOrigin !== false;

        const reply = (block, reason = '') => ({
            type: 'GTV_UBLOCK_POPUP_DECISION',
            requestId,
            block: Boolean(block),
            reason,
        });

        if (!targetURL || !targetURL.startsWith('http')) {
            return reply(false, 'non-http');
        }
        if (!µb.readyToFilter) {
            return reply(false, 'not-ready');
        }
        try {
            if (openerURL && µb.isTrustedSite(openerURL)) {
                return reply(false, 'trusted-opener');
            }
            if (µb.isTrustedSite(targetURL)) {
                return reply(false, 'trusted-target');
            }

            const openerHost = hostnameFromURI(openerURL);
            const targetHost = hostnameFromURI(targetURL);
            const openerDomain = domainFromHostname(openerHost) || openerHost;
            const targetDomain = domainFromHostname(targetHost) || targetHost;
            const isCrossOrigin = Boolean(openerDomain && targetDomain && openerDomain !== targetDomain);

            // Did the user genuinely click an <a href="..."> pointing to this URL?
            const clickedHref = µb.maybeGoodPopup && typeof µb.maybeGoodPopup.url === 'string'
                ? µb.maybeGoodPopup.url
                : '';
            const matchesClickedLink = Boolean(clickedHref) && (
                urlsMatchIgnoringScheme(targetURL, clickedHref) ||
                (targetDomain && targetDomain === (domainFromHostname(hostnameFromURI(clickedHref)) || hostnameFromURI(clickedHref)))
            );

            // 1. Per-site uBlock "no-popups" switch
            if (openerHost && !matchesClickedLink && sessionSwitches.evaluateZ('no-popups', openerHost)) {
                incrementOpenerPopupBadge(openerURL);
                return reply(true, 'no-popups-switch');
            }

            // 2. Dynamic URL / firewall rules + uBlock's static $popup rules
            const fctxt = µb.filteringContext.duplicate();
            fctxt.setTabURL(openerURL || targetURL)
                 .setDocOriginFromURL(openerURL || targetURL)
                 .setURL(targetURL)
                 .setType('popup');

            if (openerHost && !matchesClickedLink) {
                const urlRes = sessionURLFiltering.evaluateZ(openerHost, targetURL, 'popup');
                if (urlRes === 1 && sessionURLFiltering.type === 'popup') {
                    incrementOpenerPopupBadge(openerURL);
                    return reply(true, 'url-filtering-popup');
                }
                if (urlRes === 2) {
                    return reply(false, 'url-filtering-allow');
                }
                const fwRes = sessionFirewall.evaluateCellZY(openerHost, targetHost, 'popup');
                if (fwRes === 2) {
                    return reply(false, 'firewall-allow');
                }
            }

            if (!matchesClickedLink) {
                const popupRes = µb.staticNetFilteringEngine.matchRequest(fctxt, 0b0001);
                if (popupRes === 1) {
                    incrementOpenerPopupBadge(openerURL);
                    return reply(true, 'ublock-popup-rule');
                }
                if (popupRes === 2) {
                    return reply(false, 'ublock-popup-allow');
                }
            }

            // 3. Cross-origin ad/tracker/malware domain check (catches EasyList/OISD/URLHaus/uBlock
            //    domain rules like ||wpnaffiliates.com^ even when rule has no $popup modifier)
            if (isCrossOrigin) {
                fctxt.setType('main_frame');
                const docRes = µb.staticNetFilteringEngine.matchRequest(fctxt, 0b0001);
                if (docRes === 1) {
                    incrementOpenerPopupBadge(openerURL);
                    return reply(true, 'ublock-document-rule');
                }
                if (!matchesClickedLink) {
                    fctxt.setType('sub_frame');
                    const subRes = µb.staticNetFilteringEngine.matchRequest(fctxt, 0b0001);
                    if (subRes === 1) {
                        incrementOpenerPopupBadge(openerURL);
                        return reply(true, 'ublock-domain-rule');
                    }
                }
            }

            // 4. Unsolicited cross-domain JS window.open() click-hijack (e.g. AdCash aclib.runPop
            //    or burner .cfd/.top popunder domains where no <a href> was clicked!)
            if (strictCrossOrigin && isCrossOrigin && !matchesClickedLink) {
                incrementOpenerPopupBadge(openerURL);
                return reply(true, 'script-popup-hijack');
            }

            return reply(false, 'allowed');
        } catch (err) {
            return reply(false, 'error:' + String(err && err.message ? err.message : err));
        }
    }

    async function handleAddUserFilter(msg) {
        const filter = typeof msg.filter === 'string' ? msg.filter.trim() : '';
        if (!filter) {
            return { type: 'GTV_UBLOCK_FILTER_SAVED', ok: false, error: 'Empty filter' };
        }
        const docURL = (typeof msg.docURL === 'string' && msg.docURL.startsWith('http'))
            ? msg.docURL
            : undefined;

        try {
            // Ensure uBlock's "My filters" list is active so newly saved rules always take effect
            if (Array.isArray(µb.selectedFilterLists) &&
                !µb.selectedFilterLists.includes(µb.userFiltersPath)
            ) {
                µb.selectedFilterLists.push(µb.userFiltersPath);
                await µb.saveSelectedFilterLists(µb.selectedFilterLists);
            }

            await µb.appendUserFilters(filter, {
                autoComment: Boolean(docURL),
                docURL,
            });
            // Clear per-host cosmetic selector cache after append completes so refresh sees it immediately
            if (docURL) {
                µb.createUserFilters({ filters: '', docURL });
            }
            return { type: 'GTV_UBLOCK_FILTER_SAVED', ok: true, filter };
        } catch (err) {
            return {
                type: 'GTV_UBLOCK_FILTER_SAVED',
                ok: false,
                filter,
                error: String(err && err.message ? err.message : err),
            };
        }
    }

    async function handleGetUserFilters(msg) {
        const requestId = msg.requestId || 0;
        try {
            const details = await µb.loadUserFilters();
            return {
                type: 'GTV_UBLOCK_USER_FILTERS',
                requestId,
                ok: !details.error,
                content: typeof details.content === 'string' ? details.content : '',
                error: details.error ? String(details.error) : '',
            };
        } catch (err) {
            return {
                type: 'GTV_UBLOCK_USER_FILTERS',
                requestId,
                ok: false,
                content: '',
                error: String(err && err.message ? err.message : err),
            };
        }
    }

    function removeRuleLineCleanly(rawContent, targetRule) {
        const lines = rawContent.split(/\r?\n/);
        const kept = [];
        let removedAny = false;

        for (let i = 0; i < lines.length; i++) {
            if (lines[i].trim() === targetRule) {
                removedAny = true;
                continue;
            }
            kept.push(lines[i]);
        }
        if (!removedAny) {
            return { removed: false, content: rawContent };
        }

        // Prune orphaned auto-comment lines (`! ...`) that now have no rule lines beneath them
        const cleaned = [];
        for (let i = 0; i < kept.length; i++) {
            const trimmed = kept[i].trim();
            if (trimmed.startsWith('!')) {
                let hasRuleBelow = false;
                for (let j = i + 1; j < kept.length; j++) {
                    const nextTrimmed = kept[j].trim();
                    if (nextTrimmed === '' || nextTrimmed.startsWith('!')) {
                        break;
                    }
                    hasRuleBelow = true;
                    break;
                }
                if (!hasRuleBelow) {
                    continue;
                }
            }
            cleaned.push(kept[i]);
        }

        // Collapse consecutive blank lines and trim outer whitespace
        const compact = [];
        for (const line of cleaned) {
            if (line.trim() === '' && (compact.length === 0 || compact[compact.length - 1].trim() === '')) {
                continue;
            }
            compact.push(line);
        }
        while (compact.length > 0 && compact[compact.length - 1].trim() === '') {
            compact.pop();
        }
        return { removed: true, content: compact.join('\n') };
    }

    async function handleRemoveUserFilter(msg) {
        const requestId = msg.requestId || 0;
        const filter = typeof msg.filter === 'string' ? msg.filter.trim() : '';
        const docURL = (typeof msg.docURL === 'string' && msg.docURL.startsWith('http'))
            ? msg.docURL
            : undefined;
        if (!filter) {
            return { type: 'GTV_UBLOCK_FILTER_REMOVED', requestId, ok: false, filter, error: 'Empty filter' };
        }

        try {
            const details = await µb.loadUserFilters();
            if (details.error) {
                return {
                    type: 'GTV_UBLOCK_FILTER_REMOVED',
                    requestId,
                    ok: false,
                    filter,
                    error: String(details.error),
                };
            }
            const { removed, content } = removeRuleLineCleanly(details.content || '', filter);
            if (!removed) {
                return {
                    type: 'GTV_UBLOCK_FILTER_REMOVED',
                    requestId,
                    ok: true,
                    filter,
                    content: details.content || '',
                };
            }
            await µb.saveUserFilters(content);
            await µb.loadFilterLists();
            if (docURL) {
                cosmeticFilteringEngine.removeFromSelectorCache(hostnameFromURI(docURL));
            }
            broadcast({ what: 'userFiltersUpdated' });
            return {
                type: 'GTV_UBLOCK_FILTER_REMOVED',
                requestId,
                ok: true,
                filter,
                content,
            };
        } catch (err) {
            return {
                type: 'GTV_UBLOCK_FILTER_REMOVED',
                requestId,
                ok: false,
                filter,
                error: String(err && err.message ? err.message : err),
            };
        }
    }

    function connect() {
        if (port) return;
        const api = globalThis.browser ?? globalThis.chrome;
        if (!api || !api.runtime || typeof api.runtime.connectNative !== 'function') return;

        try {
            port = api.runtime.connectNative(NATIVE_APP);
            port.onMessage.addListener(async (msg) => {
                if (!msg || typeof msg !== 'object') return;
                let reply = null;
                if (msg.action === 'CHECK_POPUP') {
                    reply = handleCheckPopup(msg);
                } else if (msg.action === 'ADD_USER_FILTER') {
                    reply = await handleAddUserFilter(msg);
                } else if (msg.action === 'GET_USER_FILTERS') {
                    reply = await handleGetUserFilters(msg);
                } else if (msg.action === 'REMOVE_USER_FILTER') {
                    reply = await handleRemoveUserFilter(msg);
                }
                if (reply) {
                    try { port?.postMessage(reply); } catch (_) {}
                }
            });
            port.onDisconnect.addListener(() => {
                port = null;
                scheduleReconnect();
            });
            port.postMessage({ type: 'GTV_UBLOCK_BRIDGE_READY' });
        } catch (_) {
            port = null;
            scheduleReconnect();
        }
    }

    connect();
})();
