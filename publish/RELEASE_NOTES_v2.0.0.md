## DNS Console 2.0.0 — native Android rewrite

This release replaces the WebView/Python shell with a native Android application
and a pure-Java DNS engine. It is the first release built on the new
architecture.

### Why the old app stopped after a few seconds

v1 loaded a local web console into a WebView while a Python HTTP server ran
inside the app process. Three defects compounded:

1. The app set no `WebViewClient.onRenderProcessGone()`. When Android reclaimed
   the WebView renderer, the default callback (`false` = "can't recover") made
   the platform **kill the entire application process**.
2. `onDestroy()` was empty and `onCreate()` always started a new Python runtime
   and a new local server, so every rotation or recreation leaked another
   interpreter and listener, making that reclamation more likely.
3. Request handlers ran blocking `subprocess` chains (5 s timeouts, chained) in
   the same process as the UI.

### What changed

- **No WebView, no Python, no Chaquopy, no local HTTP server, no localhost
  port.** The UI is native (`Activity` + `RecyclerView` + fixed panels) and the
  benchmark issues raw UDP/TCP DNS packets directly.
- **No per-recreation service.** The engine lives in a controller retained across
  configuration changes, so rotating the device no longer starts anything twice.
- **Smaller artifact:** 41.8 MB → 2.7 MB, one universal APK, minSdk 24
  (Android 7.0), targetSdk 34. Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`.

### DNS testing

- Benchmark resolvers against **Cloudflare, Google, PlayStation Network, Xbox
  Live, Steam, Epic, Riot/Valorant, Discord, Roblox** or any custom hostname, and
  add your own resolvers by IP or hostname.
- **DNS resolve time and endpoint connect time are measured separately** and are
  never mixed. The endpoint probe uses the system resolver before the timer
  starts, so it cannot distort a resolver's numbers.
- Repeated samples with **cache-busting query names**, validated replies
  (transaction ID, question echo, type/class, truncation), UDP or TCP.
- Per resolver: median, mean, p95, min/max, population standard deviation,
  consecutive-sample jitter, spikes and failure rate.
- An untimed **verification lookup** of the real hostname is required before a
  resolver can be ranked, so a resolver that answers NXDOMAIN or nothing is shown
  as unranked with the reason instead of looking fast.
- **Best resolver** = eligible resolvers (verified address for every host,
  ≥ 3 samples, ≥ 90 % replies) ordered by median, then jitter, then failure rate.
  There is no synthetic 0–100 score anywhere in the app.

### Interface

Dark, desktop-workspace layout with a left rail (TEST / AI / INFO): resolvers and
targets side by side, a test-setup strip, a results table with per-target tabs and
a per-row detail dialog, and a log panel. Lists scroll inside their own panels
instead of the page scrolling. Landscape and ≥ 600 dp screens get a three-column
layout. The AI workspace can send the last run to an OpenRouter model.

### Verification status

- **34 JVM tests pass**, covering DNS encoding/parsing, real UDP and TCP round
  trips against loopback DNS servers, statistics, ranking rules, a full engine
  run, activity/layout behaviour, and layout rendering (Robolectric).
- **Live-network check** of the shipped engine: 1.1.1.1 5/5 @ 13.6 ms,
  8.8.8.8 5/5 @ 16.1 ms, 9.9.9.9 5/5 @ 28.3 ms, Google endpoint median 5.1 ms.
- **Build-verified:** `assembleRelease` succeeds; the APK contains no
  `libpython*`, no Chaquopy assets and no WebView payload.
- **This APK was signed with the maintainer's key.**
- **Not device-verified:** there was no Android device or emulator (no KVM) in
  the build environment, so the app has not been launched on real hardware.
  Layouts and activity wiring were exercised on the JVM with Robolectric and the
  workspaces were rendered to images; that is not the same as a phone run. The
  OpenRouter request path was not exercised live.

See `REPORT.md` in the repository for the full analysis and the
implemented / tested / build-verified / device-verified breakdown.

### Install

Download `dns-console-2.0.0.apk` below. Android will ask you to allow installing
unknown apps for your browser or file manager. Requires Android 7.0 or newer.
