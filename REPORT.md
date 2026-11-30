# DNS Console 2.0 — reforge report

This report covers the rebuild of the Android app: why v1 crashed, what replaced it,
how the measurements are defined, how the interface was restructured, and exactly
what has and has not been verified.

Status words used throughout:

| Term | Meaning |
|------|---------|
| **implemented** | Code is in the tree and compiles. |
| **tested** | Exercised by an automated test that runs in this repo. |
| **build-verified** | Present in the APK produced by a real Gradle build (inspected after packaging). |
| **device-verified** | Installed and run on Android hardware or an emulator. **Nothing here is device-verified** — see [Limits](#limits). |

---

## 1. Why v1 stopped after a few seconds

### The architecture

v1 was not an Android app with a DNS engine. It was a **WebView pointed at an
in-process Python HTTP server**:

- `advanced_core.py` (still in the repo, still the desktop/Termux CLI) contains
  `WebConsoleHandler(BaseHTTPRequestHandler)` at line 8988 and a
  `ThreadingHTTPServer` started at line 9817, serving `serve_forever()` at 9854.
- The Android build ran that file through **Chaquopy** (CPython embedded in the
  app), started the server on `127.0.0.1:<port>`, and loaded
  `http://127.0.0.1:<port>/` into a full-screen **WebView**.
- The published v1.0.12 APK confirms the packaging: 41.8 MB, `arm64-v8a` +
  `x86_64`, `libpython3.12.so`, `assets/chaquopy/app.imy`. So the crash was never
  a missing library or a broken native ABI — the process started fine and then died.

### The cause

Three defects compound, and only the combination explains "opens, shows the page,
stops a few seconds later":

1. **A lost WebView renderer kills the whole app process.** Since Android 8,
   when the renderer process used by a WebView dies (out-of-memory kill, renderer
   crash, update), the platform calls
   `WebViewClient.onRenderProcessGone(WebView, RenderProcessGoneDetail)`. If that
   callback is **not overridden**, the default returns `false`, which means "the
   app cannot recover" — Android then **kills the application process**. The
   relevant Chromium message is
   `Render process kill (OOM or update) wasn't handed by all associated webviews, killing application.`
   The v1 `MainActivity` set no `WebViewClient` subclass at all, and its manifest
   ran the activity in the default process, so a renderer loss took the Python
   engine down with it.
2. **Every Activity recreation started a second Python runtime and a second
   server.** `MainActivity.onDestroy()` was empty and `onCreate()` unconditionally
   called `Python.start(...)` + `start_server(...)` on a newly chosen port. A
   rotation, a theme change, or Android reclaiming the activity for memory
   therefore left the previous interpreter and its listener alive while adding
   another CPython VM (~40 MB native plus the 41.8 MB asset set). Memory pressure
   grows quickly on a phone, which is exactly what makes the renderer the victim
   in (1).
3. **The page's requests ran long blocking work inside the app process.** The
   handler dispatches benchmark and diagnostics calls that shell out with
   `subprocess.run(..., timeout=5)` (lines 388, 392, 405, 409, 1186, 1197) and
   chain several of those per request. Those threads live in the same process as
   the WebView; while a request is in flight the UI's polling stalls, and a
   watchdog/ANR-adjacent kill becomes likely on a low-memory device.

So the observed behavior is not a startup bug at all — startup succeeded. The app
died when the renderer was reclaimed, and the engine that kept spawning behind it
made that reclamation more likely.

### The fix

The crash surface is removed, not suppressed:

- **No WebView.** The UI is native Android (`Activity` + `RecyclerView` +
  `LinearLayout` panels). There is no renderer process to lose, so
  `onRenderProcessGone` cannot be reached and the "kill the application" path
  cannot be entered.
- **No Python, no Chaquopy, no embedded server, no localhost port.** The
  benchmark is pure Java (`com.onlyicing.dnsconsole.engine`) issuing DNS packets
  over a `DatagramSocket`/`Socket` directly. Nothing to start, nothing to leak,
  no extra interpreter.
- **No per-recreation service.** The engine is a plain object owned by a
  `RunController` retained across configuration changes
  (`onRetainCustomNonConfigurationInstance`), so rotation no longer starts a
  second anything. `onDestroy()` unregisters the log sink, detaches the callback
  and cancels the run only when the activity is really finishing.
- **No multi-second blocking chain on the UI path.** Probes run on a bounded
  worker pool with per-probe socket timeouts; the UI only receives results.

APK size is the visible side effect: **41.8 MB → 2.7 MB** (release, signed).

---

## 2. Measurement model

Everything displayed is computed from the samples that were actually collected.
There is no 0–100 "score" anywhere; the string `score` does not appear in the
engine.

### Two independent measurements

| Measurement | What is timed | Shown as |
|---|---|---|
| **DNS resolve time** | Send a DNS query to the selected resolver and receive a validated reply. | `DNS` column, `DNS MEDIAN` metric |
| **Endpoint connect** | TCP connect to the target's real host on port 443, resolved through the **system** resolver before the timer starts. | `EDGE CONNECT` metric, `EST.` column contribution |

The endpoint probe deliberately does **not** involve the resolvers under test, so
it can never inflate or deflate a resolver's numbers; it only answers "how far is
this service from me right now". `EST.` is labelled as derived
(`DNS median + endpoint median`) in the results footer and in the About workspace.

### How a DNS sample is taken

1. One **untimed verification** query for the target's real hostname
   (e.g. `web.np.playstation.com`). The reply must contain an address; NXDOMAIN,
   SERVFAIL, a truncated reply or a timeout marks the unit unverified.
2. `samples` **timed** queries for a random label under the target's domain
   (cache-busting), so a cached answer does not produce a fake 1 ms result.
3. Every reply is validated: transaction ID, QR bit, question echo, QTYPE/QCLASS.
   Truncated (TC) replies are treated as failures for UDP because the answer is
   incomplete. The stopwatch runs from `send` to the validated `receive`.

UDP is the default transport; TCP is selectable because some networks block or
spoof UDP/53 and the difference is real information, not noise.

### Statistics

| Metric | Definition (`engine/Stats.java`) |
|---|---|
| median | Middle value of the successful samples (mean of the two middles for even counts) |
| mean | Arithmetic mean of the successful samples |
| p95 | Nearest-rank 95th percentile |
| std dev | **Population** standard deviation over the samples |
| jitter | Mean absolute difference between **consecutive** samples (answers "how much does the next lookup differ from the previous one") |
| spikes | Samples slower than both `2 × median` and `median + 25 ms` (the floor stops a sub-millisecond resolver from calling 1 ms of wobble a spike) |
| failure rate | `failures / (successes + failures)` |

All of these are computed only from real samples. A resolver with zero successful
samples shows `—`, never `0.0 ms`.

### Ranking (no synthetic score)

A resolver is **eligible** for a target only when all of the following hold:

- it returned an address for **every** hostname of the target (verified), and
- it produced at least **3** successful samples, and
- its success rate is at least **90 %**.

Eligible resolvers are ordered by **median**, then **jitter**, then failure rate.
Ineligible rows stay visible but are marked `–` with the reason ("no answer",
"fewer than 3 samples", "failure rate above 10%") and are excluded from
`BEST RESOLVER`. `RankingTest` and `BenchmarkEngineTest` pin these rules.

---

## 3. Interface

A dark, fixed workspace rather than a scrolling page:

- **Left rail** — `TEST`, `AI`, `INFO`, plus the version. Switching is a
  `View` visibility change in a `FrameLayout`; there is no navigation stack.
- **DNS Testing workspace** — top bar (run/stop, status, progress), a metrics
  strip (best resolver, DNS median, endpoint connect, failed %), a row with the
  **resolver list** and **target list** side by side (each scrolls internally,
  checkboxes, add-custom field), a **test setup** strip (UDP/TCP, samples,
  timeout, workers, each with −/+ steppers), the **results** table (target tabs,
  sort control, per-row detail dialog) and the **log** panel.
- **AI workspace** — setup panel (OpenRouter key + model) above the analysis
  output panel; the key is stored in the app's private `SharedPreferences` and is
  never displayed in the log.
- **Info workspace** — what is measured, how ranking works, the endpoint caveat,
  and the build identity.
- **Wide/landscape** — `res/layout-sw600dp` and `res/layout-land` variants put
  resolvers, targets, results and log into columns instead of the phone stack.

### UI and tooling upgrade (this pass)

- The metrics strip sizes to its content (`wrap_content`, `minHeight` 56dp)
  instead of a fixed 52dp band, so **DNS median / edge connect / failed** and
  their sub-lines are no longer clipped. Sub-values were shortened so they fit
  in a quarter-width cell rather than ellipsising (`p95 13.1`, `1.1.1.1 · #1/4`).
- **Resolvers panel**: header keeps `3/11 · ALL · NONE`; a compact `☰` button in
  the add-row opens the DNS manager.
- **DNS manager** (`DnsManagerDialog`): import TXT/CSV/JSON through the system
  file picker or paste a large list, IPv4/IPv6 validation, duplicate collapse,
  invalid-row reporting, search, filters (all / favourites / custom), grouped
  view, per-row menu (favourite, edit, delete custom, hide built-in), bulk
  `SELECT ALL` / `CLEAR` / `DELETE CHECKED`, saved collections, JSON export.
- **Model browser** (`ModelBrowserDialog`): live OpenRouter catalogue with
  free/paid filters, search, provider/context/pricing per row, refresh and a
  connectivity test that now requires the saved OpenRouter key.
- **Customization** (`SettingsDialog`): six built-in palettes plus custom
  background/panel/accent colours, font family/scale/weight, numeric face,
  density, icon style and animation speed (including *off*). Everything is
  persisted in `UiSettings`; **Reset** restores the defaults; the activity
  recreates itself so the whole tree repaints through `ThemeApplier`.
- **Results panel**: `CSV` copies a full results table (per target, per
  resolver) to the clipboard; `HISTORY` lists recorded runs and copies a
  ranked summary of the selected one.
- **Diagnostics**: after each run, `Diagnostics.analyze` appends precise
  warnings (low reply rate, unverified hosts, endpoint failures) to the log.
  Ranking rules are unchanged — no synthetic score was introduced.

No page-level scroll: the workspace fills the window and each list scrolls inside
its own panel. Screenshot-equivalent renders below are produced from the **real
inflated layouts** by the Robolectric render test (see §5); they are not captures
from a phone.

![DNS Testing workspace with results](docs/screenshots/workspace-results.png)

---

## 4. What changed in the tree

| Path | Change |
|---|---|
| `android/app/build.gradle.kts` | Chaquopy removed; Java 17, AppCompat/RecyclerView, JUnit + Robolectric, signing from `keystore.properties` |
| `android/app/src/main/java/.../MainActivity.java` | Replaced: native workspace activity |
| `android/app/src/main/java/.../engine/` | New pure-Java engine: `DnsMessage`, `DnsProber`, `ConnectProber`, `BenchmarkEngine`, `Stats`, `Ranking`, `RunSummary`, `Catalog`, `AiClient`, `LogBus` |
| `android/app/src/main/java/.../ui/` | New: `RunController` (retained), `ResolverAdapter`, `TargetAdapter`, `ResultsAdapter`, `SystemDns` |
| `android/app/src/main/java/.../engine/DnsListParser.java`, `ModelCatalog.java`, `Diagnostics.java` | New: list import/validation, live OpenRouter catalogue, run diagnostics |
| `android/app/src/main/java/.../ui/DnsManagerDialog.java`, `ModelBrowserDialog.java`, `SettingsDialog.java`, `ThemeApplier.java`, `UiSettings.java`, `ResolverStore.java`, `HistoryStore.java`, `Widgets.java` | New: manager, model browser, customization, runtime theming, persisted lists and run history |
| `android/app/src/main/res/` | New dark theme, panels, workspaces, row layouts, `sw600dp`/`land` variants |
| `android/app/src/test/` | 34 JVM tests, including loopback UDP/TCP DNS servers and activity/render tests |
| `.github/workflows/android-release.yml` | Comment corrected; unit tests run before the release build |
| `README.md` | Android section rewritten for the native app |
| `advanced_core.py` | **Unchanged.** Still the desktop/Termux CLI and web console; the Android app no longer bundles or runs it |

---

## 5. Verification

### Tested (automated, JVM)

`./gradlew :app:testDebugUnitTest` — **48 tests, all passing**:

| Suite | Covers |
|---|---|
| `DnsMessageTest` | Query encoding, response parsing, ID/question/type validation, NXDOMAIN, truncation |
| `DnsProberLoopbackTest` | Real UDP **and** TCP round trip against loopback DNS servers built in the test; timeouts, malformed replies, TC handling |
| `StatsTest` | median/mean/p95/population stddev/jitter/spikes/success rate |
| `RankingTest` | eligibility rules, ordering, `best`, ineligible reasons |
| `BenchmarkEngineTest` | full run: one verification + N timed probes per unit, aggregation, ranks, cancellation, failure path |
| `MainActivitySmokeTest` (Robolectric) | real layouts inflate; all three workspaces switch; selection counters; config steppers; sort cycling; run refused with nothing selected |
| `WideLayoutSmokeTest` (Robolectric) | `w900dp-land` variant inflates with the same ids |
| `UiRenderTest` (Robolectric, native graphics) | draws the real activity to PNG for the empty, populated and AI views |
| `UiRenderWideTest` (Robolectric, native graphics) | draws the `w900dp-land` three-column workspace |
| `DnsListParserTest` (Robolectric) | TXT/CSV/JSON import, header mapping, address-column guessing, duplicate counting, invalid rows, 2000-row paste, IPv6 literals, dedupe order |
| `ModelCatalogTest` (Robolectric) | OpenRouter payload parsing, free/paid flags, per-million pricing, provider extraction, malformed payloads yield nothing |
| `DialogSmokeTest` (Robolectric) | the customization and DNS manager dialogs inflate and the manager imports text without crashing |

`MainActivitySmokeTest` earned its keep immediately: it found a real
`ClassCastException` in `bindViews()` (the status dot was declared as a
`TextView` but the layout contains a plain `View`), which would have crashed the
activity on launch. That is fixed and the test now passes.

### Live network check (engine code, real resolvers, from this machine)

The same engine classes the APK ships were run against the public internet:

```
1.1.1.1  verify ok=true addr=142.251.153.119   timed 5/5 avg=13.6 ms
8.8.8.8  verify ok=true addr=142.251.150.119   timed 5/5 avg=16.1 ms
9.9.9.9  verify ok=true addr=142.251.155.119   timed 5/5 avg=28.3 ms
edge Google measured=true ip=142.251.157.119 median=5.1 ms
```

This exercises the real query builder, validation, timing, cache-busting label and
the TCP endpoint prober end to end (loopback tests alone would not).

### Build-verified

- `./gradlew :app:assembleDebug :app:assembleRelease` → `BUILD SUCCESSFUL`.
- `app-release.apk` 2,753,111 bytes, sha256
  `d0049fda15e51d92dab118856b4187665b019f6ffe7cf2a9a6382cc5355e6178`
  (2.1.0 build; the 2.0.0 artifact was 2,753,099 bytes,
  `52ba5e28…6600ff`).
  (`app-debug.apk` ~3.4 MB.)
- `aapt2 dump badging`: `com.onlyicing.dnsconsole`, versionName `2.1.0`,
  versionCode `21`, minSdk 24, targetSdk 34, permissions `INTERNET` and
  `ACCESS_NETWORK_STATE` only.
- `unzip -l`: **no** `libpython*`, no `assets/chaquopy/*`, no `advanced_core.py`,
  no `*WebView*` payload — the old architecture is genuinely gone from the artifact.
- `apksigner verify --print-certs`: signed with the repository key
  (`CN=DNS Console, O=Onlyicing1`, SHA-256 `0f0cec62…397394`).

### Not verified

- **No device or emulator run.** This environment has no `/dev/kvm`, no physical
  device and no emulator image, so the APK has never been launched on Android.
  Layout inflation, activity wiring and rendering were exercised on the JVM
  through Robolectric, which is strong but **not** the same as running on a phone.
- No real-phone measurement comparison (Android's own resolver, mobile radio
  latency, Wi-Fi vs LTE behaviour).
- The AI workspace was never exercised against OpenRouter (no key used here); its
  request/response parsing is code-reviewed only. The model *browser* fetch was
  not run against the live endpoint either — only its parser is tested.
- **Landscape/tablet layout is not fully resolved.** In the `w900dp-land` render
  the `TEST SETUP` and `LOG` panels still extend past the bottom edge of the
  window (the phone layout is unaffected). Their height is allocated in a
  weighted column that measures inconsistently, so this needs a real device to
  settle; the customization screen’s panel-order/visibility preferences exist in
  `UiSettings` but are not yet driven by the wide layout.
- The file picker path (`ACTION_OPEN_DOCUMENT` → `importText`) was exercised at
  the parser/dialog level, not through a real system picker.

---

## 6. Limits and next steps

1. Install the APK on a phone, run a benchmark against the three default targets,
   and confirm the numbers are plausible for that network (expect 5–40 ms on
   Wi-Fi, higher on mobile).
2. Rotate the device mid-run: the run should continue (retained controller) and
   the result table should survive.
3. If a resolver answers NXDOMAIN for a target host, that is reported as
   unverified rather than as a fast resolver — check that the label reads
   "no answer".
4. AI analysis needs an OpenRouter key entered in the AI workspace; it is stored
   only in the app's private preferences.

---

## 7. Build

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
cd android
./gradlew :app:testDebugUnitTest      # 48 JVM tests
./gradlew :app:assembleRelease        # signed APK (keystore.properties)
```

`android/keystore.properties` and `android/keystore/` are **not** in the
repository (both are gitignored), so a local `assembleRelease` signs with the local
key while the tag-triggered CI workflow would need that key as a secret. The 2.2.0
artifact below was built and signed locally.

---

## 8. v2.2.0 — live customization, faster benchmarks, real network paths, MTU

This section covers the 2.2.0 pass only; sections 1–7 still describe the 2.0/2.1
architecture, which is unchanged.

Status words are the same as above: **implemented** (compiles), **tested**
(automated test in this repo), **build-verified** (present in the packaged APK),
**device-verified** (nothing in this pass is).

### 8.1 Root causes found before changing anything

| Symptom | Actual cause in the 2.1 code |
|---|---|
| Theme changes needed a restart | The only apply path ran in `onCreate`; the dialog wrote preferences and the activity re-read them next launch. Colours were resolved as `@color/*` resource ids once, so even a re-run of the applier could not pick up a new palette. |
| Icon style did nothing | The preference existed in `UiSettings` but no code ever read it; icons were static `TextView`s/`ImageView`s with XML drawables. |
| Animation controls did nothing | `animationDuration()` was only used by one dialog; no view animation read it, and "off" had no code path. |
| Only 3 font families | The family map had three entries and `applyTypeface` only handled headings vs body. |
| Persian/Arabic broke | No layout-direction handling anywhere, and the family list had no Arabic-capable face, so glyphs fell back mid-word without shaping direction. |
| Large text clipped | 44 fixed `layout_height` values in the panel layouts; at 1.4×+ the text overflowed and panels overlapped. |
| Benchmarks slow | `BenchmarkEngine` slept a fixed **60 ms between every sample** (`Thread.sleep(60)`) and every probe opened a new socket; units were serialized in small batches. |
| No VPN/Direct results | There was no `ConnectivityManager` use at all; the "path" was a stored string shown in the UI. |
| No MTU | Nothing measured it. |

### 8.2 What changed

**Engine** (`engine/`): `ProbeOutcome` (ok/timeout/connection/invalid/protocol),
`SocketProvider` (per-path socket factories), `BenchmarkConfig` (workers, pacing gap,
path, socket mode, auto-tuned worker count, cap 16), rewritten `BenchmarkEngine`
(parallel units on a bounded pool, per-resolver `Pacer`, ETA callback, outcome
counters), `UnitResult`/`RunSummary` (counters, path label, network summary),
`DnsProber` (socket reuse, `closeAll`, padded and size probes), `DnsMessage`
(EDNS0 padding per RFC 7830). New: `NetworkPath`, `NetworkFacts`,
`NetworkScanner`, `PathRoute` (bind/verify/release, TCP factory socket),
`MtuDiagnostics`, `ComparisonReport`, `NetworkAdvisor`.

**UI** (`ui/`): `UiSettings` (12 families, 5 icon styles, scale 0.75–2.0, four
category scales, animation off/fast/standard/slow, three RTL modes, custom font
path, network path), `IconDrawable` (vector icon set), `Anim`, rewritten
`ThemeApplier` (full live repaint, categories, RTL, icons, status dots),
rewritten `SettingsDialog` (live preview with Persian sample, font import,
instant apply), new `NetworkReportDialog`, rewritten `RunController` (path
sequence, attempts, comparison), adapters repaint bound rows on change.

**Activity/layouts**: path chips, network scan/state, NET button, MTU button, font
import, `applyCustomization()` on every change, ETA display, post-run network
warnings; 44 fixed heights converted to `wrap_content` + `minHeight`, summary
columns and dividers restored to explicit heights after the conversion exposed
`View.getDefaultSize` filling the panel.

### 8.3 Benchmark: old vs new, identical conditions

`BenchmarkPerformanceTest` runs the **2.1 scheduler** (kept in test sources as
`LegacyBenchmark`) and the 2.2 scheduler in the same JVM against three loopback
DNS servers (127.0.0.1/2/3, one port, 15 ms simulated RTT), same resolvers, same
targets, same sample count, same timeout, same 4 workers (the 2.1 default):

```
benchmark: legacy=1156 ms, optimised=468 ms, speedup=2.47x
           (6 units x 8 samples, 15 ms simulated RTT, 3 resolvers)
```

The test asserts identical unit counts, identical sample counts per unit, zero
failures, and that median/p95/jitter stay in the same range under both schedulers,
so the speedup does not come from dropping measurements. The model: the legacy
scheduler paid `60 ms + RTT` per sample serially; the new one pays `RTT` because
per-resolver pacing (15 ms) is shorter than the RTT and units run in parallel.
With a real 20–80 ms RTT the fixed 60 ms was a 40–75 % overhead per sample, so
2.5× is a conservative, reproducible figure rather than a best case.

### 8.4 Network paths

- `NetworkScanner` enumerates VPN, Wi-Fi, cellular and underlying networks via
  `ConnectivityManager` (API-gated active/underlying calls), with capabilities.
- `PathRoute` binds a path: `bindProcessToNetwork(network)` for UDP (Android has
  no public per-socket network binding for unconnected UDP) plus
  `Network.getSocketFactory()` for TCP, then **verifies** with a TCP handshake
  before the run and restores the previous default afterwards.
- `RunController` runs the selected path sequence, records one `Attempt` per path
  with state (measured / unavailable / blocked) and the platform reason, and
  keeps one `RunSummary` per path plus a `ComparisonReport`.
- Lockdown/blocked/OEM refusals surface as unavailable with the exception type;
  nothing is measured through the wrong route to fill a table.

### 8.5 MTU

- Local MTU: `LinkProperties.getMtu()` then `NetworkInterface.getMTU()`
  (**measured**), with the interface name.
- Path MTU: DNS queries padded to 1472/1400/1280/1232/1100/900/512 bytes are sent
  with DF unset; the largest payload that gets a valid answer is reported as a
  **lower bound** (`ESTIMATED`) with a confidence value. Android does not allow
  DF/ICMP control on unprivileged sockets, so this is the strongest permitted
  signal — it is labelled as such in the UI, and `Unknown` with a reason when no
  probe answers.

### 8.6 Verification for this pass

`./gradlew :app:testDebugUnitTest` — **98 tests, all passing** (48 from 2.1 plus
50 new). New suites:

| Suite | Covers |
|---|---|
| `BenchmarkPerformanceTest` | legacy vs new scheduler (speedup, identical results), concurrency 1/4/8 produces the same measurements, progress + ETA |
| `NetworkBindingTest` | path enum/labels, `NetworkFacts` selection, binding unavailable/blocked without fabricating results |
| `MtuDiagnosticsTest` | padded probe sizes, lower-bound semantics, invalid/unavailable paths |
| `DnsPaddingTest` | RFC 7830 padding length and that the query stays valid |
| `NetworkFactsTest` / `NetworkAdvisorTest` / `ComparisonReportTest` | network facts, warnings from measurements, per-path ranking and comparison |
| `UiSettingsTest` | defaults, persistence, all families/icons/animations/RTL modes, custom font path |
| `ThemeLiveUpdateTest` | palette, typeface weight, RTL, icon swap, animation off and scale applied to a live activity **without recreation** |
| `CustomizationInteractionTest` | real dialog clicks persist theme/icon/animation/font/direction and notify the activity |
| `LargeTextLayoutTest` | 2.0× scale portrait and RTL: no collapse, no overlap, lists stay measured |
| `RunControllerCompareTest` | COMPARE always finishes with one attempt per path and honest states |

Build-verified: APK 2,789,883 bytes, `versionCode=22`, `versionName=2.2.0`,
sha256 `489b56e42fe8294c3d689da428c830065669de561784ff168a9212cd1c9e57dd`,
signed with `CN=DNS Console, O=Onlyicing1` (`0f0cec62…397394`), and the new
classes (`MtuDiagnostics`, `NetworkScanner`, `NetworkReportDialog`, `PathRoute`,
`IconDrawable`, `ComparisonReport`, `NetworkAdvisor`) are present in `classes.dex`.

### 8.7 Not verified (2.2.0)

- **No device or emulator** (no `/dev/kvm` here): real VPN binding, a real path-MTU
  sweep against a live gateway, and on-device layout/typography are unverified.
- Robolectric cannot grant `ACCESS_NETWORK_STATE` results that match a phone, so the
  compare path is tested for termination and honest states, not for a measured VPN
  result.
- Custom TTF/OTF import is tested at the settings level; the system file picker
  itself was not driven.
- The `v*` CI workflow still cannot sign without the keystore secret, so the
  released APK was built and signed locally.
