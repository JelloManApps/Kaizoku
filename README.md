<p align="center">
  <img src="docs/banner.png" alt="Kaizoku Android TV Browser Banner" width="520" />
</p>

<h1 align="center">海賊 Kaizoku — Android TV Streaming Browser</h1>

<p align="center">
  A minimalist, ultra-lightweight <strong>uBlock Origin</strong>–based Android TV web browser built on <strong>Mozilla GeckoView</strong>, featuring a Rainmeter-inspired obsidian/neon interface and automatic starred link discovery from <strong>FMHY</strong>.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Version-1.0-00E5FF?style=flat-square" alt="Version 1.0" />
  <img src="https://img.shields.io/badge/Platform-Android%20TV%2011%2B-A855F7?style=flat-square" alt="Android TV 11+" />
  <img src="https://img.shields.io/badge/Engine-GeckoView%20162-FF2EE6?style=flat-square" alt="GeckoView 162" />
  <img src="https://img.shields.io/badge/Adblock-uBlock%20Origin%20Built--In-00F5C4?style=flat-square" alt="uBlock Origin" />
  <img src="https://img.shields.io/badge/License-GPL--3.0-8E96B8?style=flat-square" alt="GPL-3.0 License" />
</p>

---

## Table of Contents

- [About](#about)
- [Disclaimer](#disclaimer)
- [Screenshots](#screenshots)
- [Core Features](#core-features)
- [How to Use Kaizoku](#how-to-use-kaizoku)
  - [Homepage (Bookmarks & FMHY Discover)](#homepage-bookmarks--fmhy-discover)
  - [Top Navigation Bar & Tab Sleeping](#top-navigation-bar--tab-sleeping)
  - [TV Remote Controls & Shortcuts](#tv-remote-controls--shortcuts)
  - [uBlock Origin, Element Blocking & TV RAM Guard](#ublock-origin-element-blocking--tv-ram-guard)
  - [Complete Settings Reference](#complete-settings-reference)
  - [Page Tools Reference](#page-tools-reference)
  - [Phone Companion (QR Link Send & Wi-Fi Backup/Restore)](#phone-companion-qr-link-send--wi-fi-backuprestore)
- [Installation (Sideloading)](#installation-sideloading)
- [Building from Source](#building-from-source)
- [Architecture & 2 GB TV Optimizations](#architecture--2-gb-tv-optimizations)
- [Credits & Acknowledgments](#credits--acknowledgments)
- [License](#license)

---

## About

**Kaizoku** (*海賊*, Japanese for *pirate*) is a focused, single-purpose Android TV web browser built around one simple idea:

> **A fast, lightweight, TV-remote-friendly browser powered by real uBlock Origin that scrapes the starred Live TV and Live Sports sections of [Free Media Heck Yeah (FMHY)](https://fmhy.net/video) for streaming links — nothing more, nothing less.**

Instead of bolting fragile custom ad-blockers onto Android WebView, Kaizoku runs **Mozilla GeckoView** with stock **uBlock Origin** bundled directly inside, paired with:
- A clean dual-column homepage that strictly scrapes **only the starred sites** from [`fmhy.net/video#live-tv`](https://fmhy.net/video#live-tv) and [`fmhy.net/video#live-sports`](https://fmhy.net/video#live-sports), nesting alternate mirrors neatly under each primary site.
- Native TV-remote ergonomics (precision D-pad virtual cursor, fullscreen video remote OSD, cross-frame auto-unmute, and instant mirror switching).
- Aggressive memory hygiene tailored so a real Gecko + uBlock browser runs smoothly on constrained **2 GB RAM** smart TV hardware.

---

## Disclaimer

> [!IMPORTANT]
> **Personal Sideloaded Build — Hardware-Specific Target**
>
> This application was created strictly as a **personal sideloaded project** and was developed, tuned, and verified specifically for **one exact television model and OS**:
> - **TV Model:** Hisense **65A65K** (`songshan` / MediaTek MT9612 `m7632`)
> - **CPU / ABI:** Quad-core 32-bit ARMv7 @ 1.5 GHz (`armeabi-v7a`)
> - **GPU / UI:** ARM Mali-G52 (OpenGL ES 3.2), 1920×1080 @ 320 dpi
> - **Memory / Storage:** ~1.8 GB physical RAM (`ro.config.low_ram = false`), ~799 MB ZRAM swap
> - **Operating System:** **Android TV 11 (API 30)**
>
> While `arm64-v8a` and universal APKs can also be compiled from this source tree, memory budgets, GeckoView cache caps, codec settings, and remote-control behaviors are tested and optimized specifically for the hardware and Android version listed above. Your experience on other TVs, sticks, or Android versions may vary.

> [!WARNING]
> **No Hosted Content & User Responsibility**
>
> - Kaizoku is strictly a **web browser** and directory parser. It does **not** host, store, proxy, redistribute, or own any video streams, channels, or third-party websites.
> - The Discover list simply parses publicly available links from FMHY's Live TV and Live Sports sections.
> - This software is provided **"AS IS"** without warranty of any kind. You are solely responsible for how you use this browser and for complying with all applicable local laws.

---

## Screenshots

*Captured directly on the target Hisense 65A65K (Android TV 11) at 1920×1080:*

| Home Screen (Bookmarks, FMHY Discover & Resume) | Page Tools (Switch Mirror & Video Fit) |
| :---: | :---: |
| ![Kaizoku Home Screen](docs/screenshots/home.png) | ![Page Tools Top](docs/screenshots/page-tools.png) |

| Page Tools (Recent History & Sleep Timer) | Rename & Reorder Bookmarks |
| :---: | :---: |
| ![Page Tools Bottom](docs/screenshots/page-tools-more.png) | ![Rename and Reorder Bookmarks](docs/screenshots/rename-bookmark.png) |

| Recent History (Last 20 Channels) | Settings Dialog |
| :---: | :---: |
| ![Recent History Dialog](docs/screenshots/history.png) | ![Settings Dialog](docs/screenshots/settings.png) |

---

## Core Features

- **Real uBlock Origin Built-In (`1.78.3`):** Full Firefox WebExtension support with all standard filter lists, custom filter imports (e.g., `https://big.oisd.nl`), native `$popup` tab blocking bridge (`gtv-bridge.js`), Element Zapper & Picker, Long-Press permanent blocking, Per-Site 1-click `✕` filter undo, and a built-in **TV RAM Guard** (`Optimize for 2 GB TV`).
- **Focused FMHY Starred Scraper:** Strictly scrapes only the starred entries from `https://fmhy.net/video#live-tv` and `https://fmhy.net/video#live-sports`, grouping all mirrors/backup domains neatly inside collapsible drawers (`+N links`). Zero scraping of unrelated sections.
- **TV-First Bookmarks & History:** Pin favorites via **Hold OK** or **★**, rename custom bookmarks, reorder them (`▲ Move Up` / `▼ Move Down`), jump back into your last watched channel via **`↺ Resume`**, and browse persistent **Recent History (Last 20)**.
- **Smooth Hardware Video Playback:** Native hardware decoding (`H.264`, `AV1`, `HEVC/Dolby Vision`) + Widevine DRM, proper Android `AudioFocus`, `FLAG_KEEP_SCREEN_ON` while watching, zero-polling cross-frame **Auto-Unmute** (automatically clicks stubborn site `UNMUTE` overlays), **Video Screen Fit** (`Normal` / `Fill` / `Zoom 112%`), and a dedicated **Fullscreen Video Remote OSD**.
- **Precision Virtual Cursor:** Tunable D-pad cursor with single-tap pixel steps, hold acceleration, edge auto-scroll, right-edge scroll rail, and **Grab-Scroll** mode for horizontal carousels.
- **On-Demand Phone Companion (QR):** Temporary LAN HTTP server (active only while the QR dialog is open — 0% idle overhead) to paste URLs from your phone **and** 1-click **Backup / Restore** your Kaizoku settings, bookmarks, and history as JSON.

---

## How to Use Kaizoku

### Homepage (Bookmarks & FMHY Discover)

When Kaizoku launches, it opens directly to the Rainmeter homepage:
- **Category Filters (`ALL` · `LIVE TV` · `LIVE SPORTS`):** Filter both your **Bookmarks** and **Discover · FMHY** lists instantly.
- **`↺ Resume: <Site>` Pill:** Appears automatically once you've visited a site, letting you jump right back into your previous channel or game with 1 click (persists across restarts).
- **Nested Mirrors (`+N links`):** Tap the cyan pill on any site card to expand or collapse alternate mirror URLs, Discord/Telegram links, or backup domains cleanly underneath it.
- **Bookmarking:** Either **Hold OK** on any Discover site/mirror card or click its **★** star icon to pin it to **Bookmarks**. You can also add any custom website via **`+ URL`** in the top-right hero bar.
- **Renaming & Reordering Bookmarks:** Click the **pencil icon** on any saved Bookmark card to open the **Rename Bookmark** dialog:
  - Displays the bookmark's exact URL so you can tell multiple links from the same site apart.
  - Use **`▲ Move Up`** and **`▼ Move Down`** to arrange your Bookmarks in your preferred order.
  - Custom names and order persist across FMHY refreshes and restarts.
- **Syncing FMHY (`↻`):** Links cache locally for 15 minutes for instant 0 ms startup; tap the refresh button in the hero bar anytime to pull fresh links immediately.

---

### Top Navigation Bar & Tab Sleeping

| Control | Function |
| :--- | :--- |
| **Tab Strip + `+` / `Close Others`** | Manage up to 5 tabs. On ≤ 2.5 GB TVs, background tabs automatically sleep (`☾`) the moment you switch tabs so only **1 live tab** occupies RAM; clicking a sleeping tab reloads it instantly. |
| **`◀` / `▶` / `↻` / `⌂`** | Back, Forward, Reload/Stop, and return to Kaizoku Home (returning to Home releases the web session & lets the TV sleep). |
| **Address Bar** | Opens the URL & Search dialog with instant local autocomplete (Bookmarks, FMHY sites, Mirrors, Recent History), `.com`/`.org`/`.net`/`Clear` quick chips, Voice Search, and Phone QR shortcut. |
| **Fullscreen (`⛶`)** | Forces the active HTML5 video player into native fullscreen (or exits fullscreen) without hunting for tiny player icons. |
| **Audio Toggle (`🔊` / `🔇`)** | Toggles Mute and **Auto-Unmute** live. When ON, Kaizoku unmutes newly playing streams and automatically dismisses cross-frame `UNMUTE` overlays. |
| **Star (`★`)** | Bookmarks or unbookmarks the current webpage. |
| **uBlock (`🛡 uBlock`)** | Displays the live blocked-request count badge and opens the real **uBlock Origin popup** (works on webpages *and* directly from the Home screen). |
| **Add-ons (`⊞ Add-ons`)** | Manage installed Firefox WebExtensions or install additional `.xpi` add-ons from `addons.mozilla.org`. |
| **Desktop / Mobile** | Toggles Desktop vs. Mobile viewport & User-Agent **per site** (automatically remembered for that domain). |
| **Page Tools (`⊞`)** | Opens the Rainmeter **Page Tools** popover (Switch Mirror, Video Fit, Zoom, Chrome UA, uBlock Undo, Grab-Scroll, History, Sleep Timer, Phone Companion, Voice). |
| **Settings (`⚙`)** | Opens the full **Settings** dialog. |

---

### TV Remote Controls & Shortcuts

| Remote Input | Behavior |
| :--- | :--- |
| **D-Pad (Tap / Hold)** | Moves the virtual cursor with configurable tap step & hold acceleration. Pushing against the top/bottom screen edge triggers slow edge auto-scroll (toggleable). |
| **OK (Short Press)** | Clicks the element under the virtual cursor. |
| **OK (Long Press)** | **On Home:** Bookmarks/unbookmarks the highlighted site or mirror.<br>**On Webpages:** Opens Kaizoku's **Element Blocker** (pick element → **Block Permanently** writes directly into uBlock's `My filters`, **Hide Once**, or **Open Link in New Tab**). |
| **Fullscreen Video Mode** | When a video enters fullscreen, the cursor hides and the remote switches to **Video Remote Mode**:<br>• **OK** — Play / Pause<br>• **◀ / ▶** — Seek −10 s / +10 s (with OSD progress bar)<br>• **▲ / ▼** — Wake the virtual cursor to click player menus<br>• **Back** — Re-hides woken cursor first, then exits fullscreen |
| **Red Key** | Toggle Fullscreen Video |
| **Green Key** | Toggle Mute / Auto-Unmute |
| **Yellow Key** | Bookmark / Unbookmark Current Page |
| **Blue Key** | Toggle **Grab / Drag-Scroll Mode** (D-pad drags horizontal carousels & sliders; OK or Back exits) |
| **Media Keys (`◀◀` / `▶▶` / `▶❚❚`)** | Rewind, Fast-Forward, and Play/Pause active stream |
| **CH+ / CH−** | Scroll Page up/down *or* Switch Tabs (configurable in Settings) |
| **INFO Key** | Open **Page Tools** |
| **PREV / NEXT** or **Ctrl+Tab** | Switch between open tabs |

---

### uBlock Origin, Element Blocking & TV RAM Guard

1. **Opening uBlock:** Click **`uBlock`** in the top bar (works from both websites and Home) to toggle blocking, launch the **Element Zapper** (`⚡`), launch the **Element Picker** (`🎯`), or open the full **Dashboard**.
2. **TV RAM Guard (`Optimize for 2 GB TV`):**
   - Inside **uBlock Dashboard → Filter lists**, if total active filters exceed **400,000**, a warning banner appears with a 1-click **`Optimize for 2 GB TV`** button.
   - Clicking it resets filter lists to the optimal 2 GB TV preset (**uBlock defaults + `big.oisd.nl`** ≈ ~310k filters, ~120–145 MB RAM) while preserving all of your personal **`My filters`**.
   - *Tip:* Enabling 20+ extra filter lists (>1M filters) on a 2 GB TV will starve Android's Low Memory Killer and cause video spinners — keep active filters under ~400k.
3. **Importing Custom Filter Lists:** Open **Dashboard → Filter lists → Import**, enter URLs (e.g., `https://big.oisd.nl` — autocapitalization and missing `https://` prefixes are normalized automatically), and click **Apply changes**. A live status banner confirms progress and updates the list count.
4. **Long-Press Permanent Element Blocking & 1-Click Undo:**
   - **Hold OK** on any annoying banner, chat sidebar, or Discord popup → select the highlighted box → click **Block Permanently**. Kaizoku hides it immediately and saves the cosmetic filter straight into uBlock Origin's native **`My filters`**.
   - To undo an accidental block without typing on a TV keyboard, open **Page Tools → My uBlock Filters (This Site)** (or **Settings → My uBlock Filters (Per-Site Undo)**) and tap **`✕`** next to the rule.

---

### Complete Settings Reference

Use **OK** or **◀ / ▶** on any row in **Settings** (`⚙`) to adjust values:

#### Browser
| Setting | Default | Description |
| :--- | :---: | :--- |
| **Request Desktop Sites** | `ON` | Requests desktop layouts globally (can still be overridden per site from the toolbar). |
| **Auto-Hide Top Bar While Browsing** | `OFF` | Automatically collapses the tab strip and address bar after 4.5 s while browsing; push cursor to the top edge to reveal. |
| **Right-Edge Page Scrollbar** | `ON` | Reveals a quick vertical scroll rail (`▲` / `▼` / `Top`) when moving the cursor to the far right edge. |
| **Block Unrequested Background Popups** | `ON` | Works with uBlock's live `$popup` filter engine via `gtv-bridge.js` to block ad click-hijack tabs and redirect chains while allowing legitimate user-clicked links. |
| **Block WebRTC P2P Leeching (Restart)** | `OFF` | Sets `media.peerconnection.enabled: false` on next restart to prevent WebRTC P2P upload sharing. *Keep **OFF** for P2P-HLS sites like `ntv.st` (`dembed.st`), which require `RTCPeerConnection` to start streams.* |
| **Default Search Engine** | `Google` | Cycles between `Google`, `DuckDuckGo`, and `Bing` for non-URL queries typed in the address bar. |
| **CH+ / CH− Remote Keys** | `Scroll Page` | Choose whether remote channel buttons scroll the webpage (`Scroll Page`) or cycle tabs (`Switch Tabs`). |
| **DNS-over-HTTPS (Bypass ISP Blocks)** | `System Default` | Cycles `System Default`, `Cloudflare (1.1.1.1)`, `AdGuard DNS (Ad-Block)`, and `Quad9 (Security)` using GeckoView's native TRR resolver. |

#### Remote Cursor
| Setting | Default | Description |
| :--- | :---: | :--- |
| **Slow Max-Edge Screen Auto-Scroll** | `ON` | Gently scrolls the page only when pushing the cursor at the absolute top or bottom edge of the screen. |
| **Cursor Speed Preset** | `Balanced` | Quick presets: `Fine Precision`, `Balanced`, `Fast` (automatically switches to `Custom` when individual sliders are edited). |
| **Single-Tap Precision Step** | `8 dp` | Distance moved per single D-pad tap (`2–24 dp`). Lower values make tiny player buttons easy to click. |
| **Hold Delay (Before Gliding)** | `180 ms` | How long to hold a D-pad direction before smooth gliding starts (`100–350 ms`). |
| **Hold Glide Start Speed** | `180 dp/s` | Initial glide velocity when holding D-pad (`60–500 dp/s`). |
| **Hold Glide Max Speed** | `900 dp/s` | Top accelerated velocity across the 65" screen (`300–1600 dp/s`). |
| **Cursor Pointer Size** | `Medium` | Cycles `Small`, `Medium`, `Large`. |
| **Cursor Click Mode** | `Touch Tap` | Cycles `Touch Tap` (best for most players) vs. `Mouse Click` (useful for hover-sensitive desktop menus). |

#### Privacy & Filters
| Setting | Default | Description |
| :--- | :---: | :--- |
| **Clear Cache & Cookies on Exit** | `OFF` | Automatically wipes browser caches, cookies, and DOM storage when exiting Kaizoku. |
| **My uBlock Filters (Per-Site Undo)** | `Manage ▸` | Opens the native 1-click `✕` filter undo dialog for the active site or all custom `My filters`. |
| **Clear Browser Cache & Cookies Now** | `Clear ▸` | Immediately clears GeckoView caches, cookies, and DOM storage (never deletes your Bookmarks or uBlock filters). |

---

### Page Tools Reference

Press **`INFO`** on your remote or click the **Page Tools (`⊞`)** icon:

| Tool | Description |
| :--- | :--- |
| **Switch to Next Mirror** | Shown automatically when viewing any FMHY site that has mirrors (e.g., `ntv.st` → `ntvs.cx`). One click hops to the next mirror if a stream stalls or buffers. |
| **Video Screen Fit (Crop Black Bars)** | Use **◀ / ▶** or OK to cycle `Normal` → `Fill` (`object-fit: cover`) → `Zoom 112%` (crops windowboxed black bars on 16:9 TVs). |
| **Page Zoom (Saved Per Site)** | Use **◀ / ▶** or `−` / `+` (`75%–150%`) to scale text and layouts cleanly per domain. |
| **Browser User-Agent (Per Site)** | Switch between `Firefox` and `Chrome Desktop` for any streaming player that rejects Firefox's User-Agent (saved per domain). |
| **My uBlock Filters (This Site)** | View and delete custom blocked elements for the current site with a single click (`✕`). |
| **Grab / Drag-Scroll Mode** | Turns the D-pad into a virtual finger drag for horizontal sports carousels and channel sliders. |
| **Recent History (Last 20)** | Opens your persistent last-20 visited channels & pages with timestamps, 1-click open, and **CLEAR ALL**. |
| **Couch Sleep Timer** | Use **◀ / ▶** or OK to cycle `OFF` → `30m` → `60m` → `90m`. Shows remaining minutes (`● 29m left`); when finished, pauses playback and returns Home so the TV enters standby. |
| **Phone Companion (Send Link & Backup)** | Opens the on-demand QR code server for sending URLs and backing up / restoring Kaizoku over Wi-Fi. |
| **Voice Search** | Triggers Android TV's microphone voice input for hands-free navigation. |

---

### Phone Companion (QR Link Send & Wi-Fi Backup/Restore)

1. Open **Page Tools → Phone Companion** (or the QR icon in the Address Bar).
2. Scan the QR code with any phone on the same Wi-Fi network (or type the displayed `http://<TV-IP>:8765` address).
3. From your phone browser you can:
   - **Open on TV:** Paste any URL or search query to launch it immediately on your TV.
   - **Download Backup (`.json`):** Saves a portable `kaizoku-backup.json` containing all renamed/ordered **Bookmarks**, **Settings** (including cursor speeds & DoH), **Per-Site Preferences** (zoom, UA, desktop mode), and **Recent History**.
   - **Restore from Backup File:** Upload a saved `kaizoku-backup.json` to restore everything instantly after a reinstall or TV reset.
4. Closing the QR window shuts down the local HTTP server completely (0% background overhead).

---

## Installation (Sideloading)

> **Prerequisite:** Enable **Developer Options** and **USB Debugging** (or **Network Debugging**) on your Android TV.

1. Download the APK matching your TV's CPU architecture from the **[Releases](../../releases)** page:
   - **`app-armeabi-v7a-release.apk`** — 32-bit Android TVs (including **Hisense 65A65K / MT9612**, Fire TV Sticks, and most 2 GB budget TVs).
   - **`app-arm64-v8a-release.apk`** — 64-bit Android TVs / NVIDIA Shield / newer Google TV boxes.
   - **`app-universal-release.apk`** — Works on either ABI (larger download).
2. Sideload over ADB:
   ```bash
   adb connect <TV_IP>:5555   # or connect via USB cable
   adb install -r app-armeabi-v7a-release.apk
   ```
3. Launch **Kaizoku** from your Android TV Apps row.

---

## Building from Source

- **Requirements:** JDK 17 (Android Studio's bundled JBR works out of the box) and Android SDK (`compileSdk 37`, `minSdk 30`, `targetSdk 35`).
- Run unit tests and build all release APKs:
  ```bash
  ./gradlew testDebugUnitTest assembleRelease
  ```
- Output APKs are generated in `app/build/outputs/apk/release/`.

---

## Architecture & 2 GB TV Optimizations

Kaizoku is intentionally engineered to run full Firefox (`GeckoView 162`) + real `uBlock Origin` comfortably inside a **1.78 GB physical RAM** TV:
- **Zero Duplicate Ad-Blockers:** GeckoView Tracking Protection is disabled (`useTrackingProtection(false)`) so uBlock Origin is the sole filtering engine.
- **Single Content Process (`fission.autostart: false`):** Prevents GeckoView from spawning 3–4 duplicate cross-origin content processes (~250–300 MB RAM saved on embedded video iframes).
- **Strict 1-Live-Tab Policy (`TabMemoryPolicy`):** Caps ≤ 2.5 GiB TVs (even when `ro.config.low_ram = false`) to **1 active `GeckoSession`**, sleeping background tabs cleanly (`☾`) to avoid Android LMK kills.
- **Mali-G52 & Flash-Safe Caches (`geckoview-config.yaml`):** Caps memory cache (`16 MB`), disk cache (`32 MB`), WebRender image surface cache (`32 MB` / 15 s expiry), and HLS readahead buffers, while disabling background DNS/link prefetching and preserving all native `OMX.MS.*` hardware video codecs (`H.264`, `AV1`, `HEVC`, Widevine EME).
- **Split Content Scripts (0% Idle CPU):** `video-controls.js` (tiny all-frames script with event-driven `"playing"` auto-unmute and CSS video fit) is isolated from `top-tools.js` (top-frame-only zoom & element inspector) — zero polling intervals, zero MutationObservers.
- **Lightweight Kotlin Layer:** R8-minified `classes.dex` (~1.7 MB) with zero third-party HTTP/HTML/DOM libraries (pure regex section-slicer for FMHY, stdlib `HttpURLConnection`, and pure-Kotlin QR matrix renderer).

---

## Credits & Acknowledgments

Kaizoku stands on the shoulders of extraordinary open-source software. Full credit and gratitude go to the developers and communities behind the projects that form its backbone:

- **[Mozilla & GeckoView](https://mozilla.github.io/geckoview/)** *(MPL-2.0)* — Provides the full modern Firefox rendering engine, hardware video pipeline, Widevine EME support, and WebExtensions runtime that make real desktop-class ad blocking possible on Android TV.
- **[uBlock Origin](https://github.com/gorhill/uBlock)** by **Raymond Hill (`gorhill`)** & contributors *(GPL-3.0)* — The unmatched open-source content, ad, tracker, popup, and cosmetic blocker bundled at the core of Kaizoku.
- **[TV Bro](https://github.com/truefedex/tv-bro)** by **`truefedex`** & contributors *(GPL-3.0)* — The gold-standard open-source Android TV browser whose UX and architecture directly inspired Kaizoku's RAM-aware tab sleeping, per-site zoom & User-Agent overrides, grab-scroll mode, local Wi-Fi QR link sending, and error-page recovery patterns.
- **[Free Media Heck Yeah (FMHY)](https://fmhy.net/)** — The community-maintained directory whose starred Live TV and Live Sports lists power Kaizoku's Discover homepage.

---

## License

Because Kaizoku bundles **uBlock Origin** (GPL-3.0), this project is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see the [LICENSE](LICENSE) file for the full text. Third-party components retain their respective open-source licenses (Mozilla GeckoView: MPL-2.0; uBlock Origin: GPL-3.0).
