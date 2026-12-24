// Ultra-lightweight on-demand player & element-picker control bridge (zero polling, zero storage, zero observers)
(() => {
    const NATIVE_APP = "tvbrowser_controls";
    let port = null;
    let autoUnmuteEnabled = true;

    function sendToActiveTab(msg) {
        browser.tabs.query({ active: true }).then((tabs) => {
            if (tabs && tabs.length > 0) {
                for (const tab of tabs) {
                    if (tab && tab.id >= 0) {
                        browser.tabs.sendMessage(tab.id, msg).catch(() => {});
                    }
                }
                return;
            }
            return browser.tabs.query({}).then((allTabs) => {
                for (const tab of allTabs || []) {
                    if (tab && tab.id >= 0) {
                        browser.tabs.sendMessage(tab.id, msg).catch(() => {});
                    }
                }
            });
        }).catch(() => {});
    }

    function sendToNative(payload) {
        if (port) {
            try {
                port.postMessage(payload);
                return;
            } catch (_) {
                port = null;
                setTimeout(connect, 1500);
            }
        }
        browser.runtime.sendNativeMessage(NATIVE_APP, payload).catch(() => {});
    }

    browser.runtime.onMessage.addListener((msg, sender) => {
        if (!msg || typeof msg !== "object") return;
        if (msg.type === "GTV_ELEMENT_PICKED") {
            sendToNative(msg);
        } else if (msg.type === "GTV_VIDEO_PLAYING") {
            if (autoUnmuteEnabled) {
                const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
                const cmd = { action: "DISMISS_UNMUTE_OVERLAY" };
                if (tabId >= 0) {
                    browser.tabs.sendMessage(tabId, cmd).catch(() => {});
                } else {
                    sendToActiveTab(cmd);
                }
            }
        }
    });

    function connect() {
        if (port) return;
        try {
            port = browser.runtime.connectNative(NATIVE_APP);
            port.onMessage.addListener((msg) => {
                if (msg && typeof msg === "object" && msg.action) {
                    if (msg.action === "SET_MUTE") {
                        autoUnmuteEnabled = !msg.muted;
                    } else if (msg.action === "SYNC_AUTO_UNMUTE") {
                        autoUnmuteEnabled = !!msg.enabled;
                    }
                    sendToActiveTab(msg);
                }
            });
            port.onDisconnect.addListener(() => {
                port = null;
                setTimeout(connect, 1500);
            });
            port.postMessage({ type: "GTV_CONTROLS_READY" });
        } catch (_) {
            port = null;
            setTimeout(connect, 1500);
        }
    }

    connect();
})();
