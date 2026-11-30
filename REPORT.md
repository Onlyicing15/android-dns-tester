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

`android/keystore.properties` and `android/keystore/` are committed on purpose so
CI can sign builds without secrets; treat the release key as public (see the
comment in that file).
