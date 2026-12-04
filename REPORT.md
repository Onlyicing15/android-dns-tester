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

## 9. v2.2.0 (second cut) — model-browser crash, Pinglens branding, bufferbloat

This section covers the additional 2.2.0 scope on top of §8. Status words as before.

### 9.1 The AI model browser crash

**Symptom:** the app died when FREE or PAID was tapped in the model browser.

**Root cause:** `ModelBrowserDialog.Adapter.onCreateViewHolder` created the row root with
`new View(parent.getContext())`, while `Holder`'s constructor attached the five cells with
`((ViewGroup) itemView).addView(row)`. The first row ever bound therefore threw
`java.lang.ClassCastException: android.view.View cannot be cast to android.view.ViewGroup`.
It surfaced on the filter tap because that is when the list is first populated with rows
(the dialog opens on an async fetch, so the free/paid tap was usually the first bind).

**Fix (cause, not symptom):** the row root is now a `LinearLayout` built by the adapter, so
the cast is gone by construction. The same pass removed the adjacent defects that would have
crashed or misbehaved next:

- null-safe names/providers and price parsing (`NaN`/`Infinity`/JSON `null` no longer produce
  `"null"` names or `$NaN` labels);
- a refresh now re-applies the active FREE/PAID filter instead of silently resetting to ALL;
- a fetch error stays visible when a filter is tapped (previously `applyFilters` hid it);
- the selection is kept inside the visible list, so USE cannot return a filtered-out model;
- fixed 22 dp row heights became wrap-content with a minimum height, so 3× text no longer
  clips the columns.

**Tests:** `ModelBrowserDialogTest` (6 tests) lays the dialog out for real — binding rows is
exactly what used to throw — and covers FREE/PAID/ALL filtering, row selection + USE
(saving the choice), refresh keeping the filter, HTTP-error and empty catalogs, malformed
JSON, missing/NaN pricing and 3× text.

### 9.2 Branding: Pinglens

The old name ("DNS Console") described one protocol, and the icon was a purple/magenta
globe-plus-crosshair that read as "VPN" at launcher size. The product measures DNS, latency,
jitter, loss, MTU and loaded latency — it is a measuring instrument, not a tunnel.

**Names considered** (all checked against the brief: testing, precision, network
intelligence; no VPN vocabulary):

| Candidate | Why it was considered | Why not chosen |
|---|---|---|
| **Pinglens** | "ping" is the gamer's word for latency; "lens" is the diagnostic/inspection half; short, one word, easy to say and type | — **chosen** |
| Netrace | network + trace, technical feel | reads like a traceroute utility only |
| Hopscout | explorers/probes hops, memorable | playful, less precise |
| Latenscope | literally latency + scope | long, harder to say |
| Netpulse | pulse = latency trace | very common in networking products |
| Pingpoint | pinpoints the problem | "Pingpoint" collides with point-of-sale naming |

**Chosen:** **Pinglens** — it says *what the app does* (measure latency), fits the gaming
user, carries no VPN connotation, and gives a mark that works at 48 px.

**Identity:** console navy `#0B1220` surface, mint `#37E0B0` measurement ring, a white
ECG-style pulse crossing the ring, and a single blue sample dot. The mark is a lens (a
measurement instrument) crossed by the signal being measured; no shield, no tunnel, no
neon grid. It was reviewed as rendered PNGs at 432, 192, 96 and 48 px before committing
(`BrandRenderTest` writes them to `build/reports/brand/`).

**Applied consistently:** `app_name`, launcher icon (adaptive + monochrome + legacy + round),
Android 12 splash (`windowSplashScreen*`), pre-12 splash drawable, a `Theme.Pinglens.Start`
starting theme that the activity leaves in `onCreate`, the rail badge (now the mark instead of
the text "DNS"), the about panel, every copy/export label and the provider request header.
The package id stays `com.onlyicing.dnsconsole` (no migration, settings and history survive).

**Tests:** `BrandingTest` asserts the name in resources and in the manifest label, that all
five icon layers and both splash assets resolve, and that the about panel shows the new brand
and no longer contains the old one.

### 9.3 Bufferbloat / loaded-latency analyzer

New engine classes, no new dependencies:

- `BufferbloatConfig` — idle/phase/warm-up durations, probe interval/timeout, per-direction
  byte budgets, optional throttle, endpoints, probe host/port and the `SocketProvider` path.
- `LoadGenerator` — real HTTP download (streaming GET) and upload (chunked POST) over the
  run's sockets; stops at the byte budget, on request, or on failure; counts only bytes that
  actually moved; closes the connection in a `finally`.
- `LatencySampler` — TCP-handshake probe loop (250 ms default) recording RTT, failure and
  error text per sample.
- `BufferbloatTest` — runs idle → download → upload → combined, streaming samples to the UI,
  cancelling both the load and the sampler, and keeping partial samples when cancelled.
- `BufferbloatAnalyzer` — pure statistics (median, p95, min/max, jitter, loss), added latency
  per phase, A–F bands (A <30 ms, B <60, C <100, D <200, F ≥200 added), primary finding
  (download / upload / both / none), confidence from probe counts, recommendations and the
  plain-text report with method and limits.

**Not simulated:** every number comes from a handshake that happened while real bytes were
being transferred. `BufferbloatLiveTest` proves it against a loopback HTTP server and TCP
endpoint, asserting both sides' byte counters are non-zero and that the medians are timed
values.

**Bounded by design:** the dialog states the traffic estimate before START
("up to 25 MB down + 8 MB up across 3 load phases…"), duration and budget are adjustable
(4/6/10 s; 10/25/50 MB), the generator never exceeds the budget, and `cancel()` or closing the
dialog stops the load and the sampler. Closing the dialog cannot leave traffic running.

**Verdict and advice:** the result names download-side, upload-side or both, and the advice
is conditional on the measurements (ingress shaping, egress SQM/cake, shared-queue suspicion
when the combined phase is worse than either alone, Wi-Fi jitter, load-induced loss). The last
line always states that the app has no access to the router and cannot change its settings —
there is no such functionality, so nothing claims it.

**Integration:** results are stored in `HistoryStore` (20 runs, with path label, medians,
grades and bytes), shown in the NET report next to DNS/TCP/MTU, compared VPN-vs-Direct when
both paths have a run, and exported in the bufferbloat CSV. The run uses the selected path's
verified binding, so a VPN run is measurably a VPN run.

### 9.4 Text readability

The maximum scale went from 2.00× to **3.00×** (with per-category multipliers up to 2.00× and
an effective ceiling of 3.60×), the "All text" stepper moves in 0.1 steps, and the model
browser rows stopped using fixed 22 dp heights. `LargeTextLayoutTest` now checks 2.0×, 2.5×
and 3.0× in portrait plus 2.0× in landscape, asserting the workspace, resolver list, numeric
readouts and run button stay measured and that no label is shorter than its line height.

### 9.5 Verification for this cut

`./gradlew :app:testDebugUnitTest` — **122 tests, all passing** (98 from §8 plus 24 new).
New suites: `ModelBrowserDialogTest` (6), `BufferbloatAnalyzerTest` (8), `BufferbloatLiveTest`
(3, real loopback traffic), `BufferbloatDialogTest` (2), `BrandingTest` (3), `BrandRenderTest`
(asset render), plus the extended `LargeTextLayoutTest` and `ThemeLiveUpdateTest`.

Build-verified for this cut: APK 2,815,699 bytes, `versionCode=23`, `versionName=2.2.0`,
sha256 `5cc42bcc0c20420de3432d3df3da0599ae2d4ab057717131cf96ed4f08bb7273`, signed with `CN=DNS Console, O=Onlyicing1`. In the packaged APK
`aapt2 dump badging` reports `application-label:'Pinglens'`, and the resource table contains
`mipmap/ic_launcher`, `drawable/ic_launcher_foreground`, `drawable/ic_launcher_monochrome`,
`drawable/ic_splash_mark`, `drawable/bg_splash`, `drawable/ic_brand_mark`, plus the
`windowSplashScreenAnimatedIcon`/`windowBackground` attributes pointing at them;
`classes.dex` contains `BufferbloatTest`, `BufferbloatAnalyzer` and `LoadGenerator`.

**Measured cost of the new feature** (loopback run, `BufferbloatLiveTest`): 6042 ms for the
full idle+download+upload+combined sequence, 6,029,312 bytes downloaded and 3,014,656 bytes
uploaded for the 1 s-per-phase test budget, 48 probes (11+12+12+13) and `down A · up A`
grades; wall clock matches the configured budget plus the 120 ms warm-up and 400 ms settle per
phase. With defaults (6 s phases, 25 MB/10 MB budgets) a run is ~21 s and at most ~83 MB of
traffic. When the feature is not running it costs nothing: no threads, no sockets, no timers
are started until START is pressed.

### 9.6 Not verified (this cut)

- The bufferbloat test has **not** been run against a real ISP link or router: only loopback
  HTTP/TCP servers here. Grade thresholds and advice are therefore calibrated from the
  standard bands, not from a measured household connection.
- VPN/Direct loaded-latency comparison is implemented through path-labelled history; no real
  VPN was available to produce both entries.
- The launcher icon was reviewed as rendered PNGs, not on a home screen; adaptive masking and
  themed-icon tinting are the launcher's behaviour, not something this repo can display.
- The model browser's live OpenRouter fetch still cannot run here (no key, no browser); its
  parsing, error and filtering paths are covered by tests.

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

---

## 9. 2.3.0 — discovery, country control, pause/stop and ranking profiles

Status words as defined at the top: **implemented** (in the tree, compiles),
**tested** (automated test in this repo), **build-verified** (inspected in the
packaged APK), **device-verified** (installed on hardware). Nothing in this
section is device-verified.

### 9.1 Discovery pipeline

**Implemented** as a standalone `ScanSession` (not a rewrite of
`RunController`/`BenchmarkEngine`): a `DiscoveryPlanner` turns a `DiscoverySpec`
(manual selection, CIDR/start-end ranges, seed countries, random addresses,
exclusions, limits, mode, checkpoint) into a bounded candidate list; the session
then screens, deepens, measures a TCP handshake, geo-locates and checkpoints.
Discovery results are added to the app resolver list and benchmarked normally.

**Tested**: `IpRangeTest` (IPv4, IPv6, CIDR, start-end, malformed, oversized),
`DiscoveryPlannerTest` (modes, country filter, exclusions, duplicates, manual
entries kept under a country filter, no bias against a country),
`ScanSessionTest` (screening → deep, TCP, country lookups, checkpoint/resume,
cancellation), `DiscoveryPerformanceTest` (screening vs probing every address:
`naive=270 probes/4388 ms`, 4.2× wall-clock reduction at the same coverage).

### 9.2 Country detection

**Implemented**: `CountryDetector` queries each resolver **three times per
source** across `ipwho.is`, `ipapi.co` and `rdap.org` over HTTPS, records every
answer, and derives confidence (HIGH only with ≥3 agreeing answers from ≥2
sources; MEDIUM at ≥75% agreement from one source; DISAGREEMENT at LOW
otherwise; unknown when no source answers). Active probes call the detector once;
the discover dialog's **DETECT COUNTRIES** action runs it standalone.

**Tested**: `CountryDetectorTest` — three attempts per resolver, agreement,
disagreement, unavailable sources, malformed JSON, and that an unresolved
resolver is reported as unknown rather than guessed. Country lookups on their own
thread during a benchmark are covered by `ScanSessionTest`.

### 9.3 Pause, stop, large scans

**Implemented**: `BenchmarkEngine` polls a `ScanControl` between samples,
supports pause (no new samples; in-flight probe finishes; paused time excluded)
and hard cancel (abort flag, thread interrupt, socket registry reset, polled
futures, pool shutdown). Discovery checkpoints every ≥500 ms and can resume.
Progress/ETA already existed and now also account for paused time.

**Tested**: `BenchmarkControlTest` (cancel stops scheduling and preserves
completed units; pause holds at a boundary and resume completes; concurrent
cancellation is safe), `ScanSessionTest` (checkpoint reload, cancellation closes
the pool), the whole existing `BenchmarkEngineTest` suite unchanged.

### 9.4 Ranking

**Implemented**: `RankProfile` + `RankWeights` with the ten profiles required
(Fastest, Gaming, Most stable, Most reliable, Lowest jitter, Lowest p95, Best TCP,
Country ranking, Balanced, Custom), normalised measured metrics, eligibility
gating, confidence and failure weighting, TCP fallback labelling, per-country
ranks, and `Ranking.explain` for the row detail and the AI prompt.

**Tested**: `RankingProfilesTest` (each profile orders by its stated metric,
custom weights change the order, Fastest preserves legacy median→jitter→failure,
missing TCP falls back and is flagged, ineligible rows are not first,
explanation names the deciding metric).

### 9.5 Live results, AI, export, history

**Implemented**: the table re-ranks and filters on every streamed unit;
`ANALYSE WITH AI` offers all rows / top 10 / selected resolvers and builds a
bounded prompt from partial results; CSV exports the displayed rows including a
partial run; history entries can be compared with the previous run.

**Tested**: `AiPromptTest` (100-row summary is bounded, country statistics,
missing TCP stated, partial scope labelled, completed-run path intact),
`HistoryCompareTest` (median/jitter deltas, new and removed resolvers, different
target/transport warnings), `DiscoveryStoreTest` (profiles, last plan, country
persistence), `DiscoveryDialogTest` (plan rendering, mode chip, range and
exclusion wiring), `MainActivitySmokeTest` (ranking profile dialog applies a
profile).

### 9.6 Verification summary (2.3.0)

- `:app:testDebugUnitTest`: **190 tests, 0 failures**.
- Signed release build: `dns-console-2.3.0.apk`, **2,872,179 bytes**,
  `versionCode=24`, `versionName=2.3.0`, `com.onlyicing.dnsconsole`,
  sha256 `51dd2b86f34732ab1868d8fe834c4462b7630ca8dddce20775da7662eae56827`,
  `apksigner verify` OK, signer `CN=DNS Console, O=Onlyicing1`
  (`0f0cec62…397394`).

### 9.7 Not verified (2.3.0)

- **No device or emulator** (no `/dev/kvm`): real ISP country results, VPN/Direct
  discovery paths, and on-device large-font layouts are unverified. Discovery
  probes use the default path; VPN/Direct binding applies to the benchmark run.
- Geo sources are public services; a resolver may be unlocatable or contested, in
  which case the app reports unknown/disagreement.
- The discovery plan's candidate cap and the seed catalogue are code-reviewed and
  unit-tested, but not validated against a live network here.

## 10. 2.3.1 — country detection root cause and the compact results table

### 10.1 The proven root cause

The device report said country detection produced no visible results and left no
trace in the log. Both are explained by the wiring, not by blocked providers:

1. **The benchmark never asked for a country.** `CountryDetector`,
   `CountryDirectory` and `CountryService` were referenced only by
   `DiscoveryDialog`, `ScanSession` and `MainActivity` (for the discovery dialog).
   `RunController` and `BenchmarkEngine` contained no country code at all, so a
   normal run created `ResultRow`s whose `Resolver.countryCode` stayed null. The
   table therefore had no country to show and `CountryDirectory.groupsIn(...)` —
   which feeds the filter dialog — only ever contained `unknown`.
2. **Detection was scheduled for candidates that could not have a country, and
   then killed.** `ScanSession.screen()` called `scheduleCountryDetection` for
   every screened entry, including `SKIPPED` ones, filling a single-threaded queue
   with up to `COUNTRY_LOOKUP_LIMIT = 48` lookups. One resolver needed nine
   *sequential* HTTP lookups (3 sources x 3 repeats) with a 3.5 s connect and 6 s
   read timeout each. The scan's `finally` block shut that pool down after only
   `awaitTermination(2500 ms)` and then `shutdownNow()`, so in-flight verdicts were
   discarded without a line in the log.
3. **Discovery logs never reached the Log panel.** `DiscoveryDialog`'s
   `ScanSession.Listener.onLog` wrote the message to a status label and nothing
   else. Plan notes, scan failures and any country message stayed inside the
   dialog, which is exactly the "no country-detection start/completion/errors in
   the log" symptom.
4. **The detector itself logged nothing.** No start, source answer, failure or
   completion line existed, and every failure collapsed into an unattributed
   "no data" string, so even a working run left no evidence.
5. **"COUNTRY: ALL" could not be told apart from "no data".** The chip was a pure
   filter label; it never reflected whether any row had a country.

### 10.2 Changes (scoped to country detection)

- `engine/GeoSource` — `GeoAnswer` carries a typed `Kind` (OK, TIMEOUT, HTTP,
  PARSE, NO_COUNTRY, PRIVATE, CANCELLED, ERROR, SKIPPED); the old two-argument
  factories still work.
- `engine/HttpGeoSource` — bounded timeouts, a registry of in-flight connections
  with `abortPending()`, private/loopback/link-local/CGNAT/multicast rejection
  before any request, HTTP/parse/timeout classification and provider error bodies.
- `engine/CountryDetector` — the three sources of a repeat are queried in
  parallel on a daemon pool, every lookup is bounded, a resolver has a
  `DEFAULT_BUDGET_MS = 15000` budget, verdicts record `truncated`, `cancel()`
  stops the batch and closes sockets, and start / per-source / completion lines
  are written to `LogBus` with the address, country, confidence and failure
  reasons.
- `engine/CountryVerdict` — attempts keep their `Kind`, plus `outcome()`
  (detected / sources disagree / cancelled / timeout / HTTP/API failure / parsing
  failure / no usable country result / not started), `failureDetail()`,
  `okCount()`/`attemptedCount()` and JSON round-trip for all of it.
- `engine/ScanSession` — detection is scheduled only for resolvers that answered,
  the country pool has two threads, the scan drains it for up to 8 s and logs how
  many verdicts were kept when it has to stop, and `detector.reset()` is called at
  start so a previous cancel cannot poison a new scan.
- `ui/CountryService` (new) — the missing benchmark/standalone driver: one bounded
  batch on a daemon thread, cached verdicts reused, every verdict persisted in the
  shared `CountryDirectory` and applied to the resolver, callbacks for the UI,
  cancel support.
- `ui/DiscoveryDialog` — discovery logs are mirrored into `LogBus`, the detect-only
  action resets/cancels its detector, logs start and per-resolver outcome, and the
  finish line reports detected/total.
- `MainActivity` — starts `CountryService` when a benchmark finishes (including a
  stopped run, so partial rows get countries too), adds the **DETECT COUNTRIES**
  action to the results toolbar, re-ranks and repaints on each verdict, shows
  `<known>/<rows> known` in the country chip, and exports `country_confidence` in
  the CSV.

Automatic detection starts only after the benchmark has stopped measuring, so no
geolocation request can add traffic while latency is sampled; the toolbar action
covers a mid-run request. Detection never shares the probe pool, so Pause and Stop
are unaffected, and the country work is cancelled with a discovery scan while its
finished verdicts are kept.

### 10.3 Compact results table

`item_result.xml` and `ResultsAdapter` were rebuilt around two blocks per row:

- identity line: rank, name, address, country with confidence (`DE · high`,
  or the explicit `unknown`), and the profile score (`S 96`, 100 = best fit);
- metric strip: `DNS 12.4ms · P95 18.9ms · JIT 1.2ms · LOSS 0% · TCP 8.1ms · n 8`,
  prefixed with `NO ANSWER` or `UNRANKED` when applicable.

The strip is one wrapping `TextView` (max four lines) rather than six weighted
columns, so it grows instead of clipping at large text scales and on narrow
screens. Loss is coloured by severity, missing values are an em dash, and the
detail dialog keeps raw samples, score components, conditions, verification and
errors. Sorting/filtering/selection/AI/CSV still operate on the same displayed
rows; the CSV adds `country_confidence` and otherwise keeps its columns.

`ui/ResultLine` holds the formatting so it can be tested without a device and so
"unavailable" can never render as `0`.

### 10.4 Tests (2.3.1)

New: `CountryDetectionReliabilityTest` (parallel sources, budget truncation,
timeout classification, cancel, per-kind failures, disagreement, private-address
filter, JSON round-trip, log content), `CountryServiceTest` (detects and applies,
cache reuse without lookups, batch limit, double start, cancel, empty list),
`ResultLineTest` (all metrics present, dashes instead of zeros, jitter/TCP
availability, country and confidence, status, loss), `CompactRowLayoutTest`
(320 dp at 3.6× effective text: wraps, no ellipsis, country/score/name still
visible), `ResultsUiTest` (finished run renders the strip, unknown country is
explicit, a detected country and the filter chip update, detect action refuses an
empty selection, and a finished run logging `country detection requested ·
benchmark finished`), plus `ScanSessionTest` additions (dead candidates are not
geo-located; slow country lookups survive the scan drain).

Full suite: **221 tests, 0 failures** (`:app:testDebugUnitTest`, Robolectric
sdk 33, 2 m 3 s).

### 10.5 Build and signing

- `:app:assembleRelease` → `publish/dns-console-2.3.1.apk`,
  **2,881,111 bytes**,
  sha256 `8ce84a40e57cf0c20e087193d04e149bac8c1c57d5e9ee59bb6ef688915a293f`.
- `apksigner verify --print-certs`: OK, `CN=DNS Console, O=Onlyicing1`,
  SHA-256 `0f0cec62f01c4f8d2c06ea4cf4717f6519502932843df2121ad5799486697394`.
- `aapt dump badging`: `com.onlyicing.dnsconsole`, `versionCode='25'`,
  `versionName='2.3.1'`, `sdkVersion:'24'`, `targetSdkVersion:'34'`.

### 10.6 What is still only implementation + test evidence

- **No device or emulator** (`/dev/kvm` absent). Real ISP/VPN geolocation, the
  on-device country filter interaction and hardware font-scale rendering are not
  device-verified here; they are covered by the unit, Robolectric layout and
  activity tests above.
- Whether the three public providers answer on a given network is outside the
  app's control. The fix makes that visible and classified ("timeout", "HTTP/API
  failure", "all sources unavailable") instead of silent, and it never invents a
  country.

## 11. Mission 2 — persistent resolver countries and flags

### 11.1 Architecture

The engine/UI split is unchanged and no benchmark code was touched.

- `engine/CountryVerdict` — additive `region`, `status` (`FRESH`, `STALE`,
  `DISPUTED`, `FAILED`, `UNKNOWN`, `PRIVATE`) and `lastError`; old JSON still
  loads (missing statuses are derived). `statusAt(now)` applies the expiry
  policy, `displayCode(now)` returns a code only for fresh/stale records.
- `engine/CountryExpiry` (new) — pure functions with injected `now`: 30 days for
  agreed high/medium answers, 7 days for single-source lows, 1 day before a
  disputed record is eligible again, 6 hours for failures. Private addresses are
  never queried.
- `engine/CountryStore` (new) — the only writer of persisted country data, built
  on a `Sink` (SharedPreferences in the app, in-memory in tests) so it needs no
  Android imports. Bounded to 2,000 records / 512 KB, prunes before writing,
  stages writes in batches, migrates the 2.3.1 array to schema 2 with a
  `countries_backup_v1` copy, and merges a failed refresh into a STALE record
  that keeps code, name and evidence.
- `engine/CountryDirectory` — `records()`/`remove()` plus `applyTo(...)` so every
  caller applies the same state rules; disputed/failed/unknown/private clear the
  displayed code and group under `unknown`.
- `engine/CountryMonitor` (new) — pure Java planning and accounting: dedup,
  fresh/missing/stale/private classification, progress counters, cooperative
  cancellation; no threads, no timers.
- `ui/CountryService` — one bounded daemon batch, now with `forceRefresh`,
  `onProgress`, private-address handling and store-aware merging.
- `ui/CountryMonitorDialog` (new) — plan first, then live counts and Stop /
  Refresh.
- `ui/CountryFlags` + `ui/CountryFlagView` (new) — code → bundled drawable, all
  six state labels/descriptions, 40% alpha for stale, no image for the rest.
- `res/drawable/flag_<cc>.xml` — 50 flat vector flags (24×18 viewport); coverage
  is enforced both ways against the resolver catalogue.

### 11.2 Storage, policy and failure handling

The `countries` key now holds `{"schema":2,"records":[...]}`. Each record keeps
address, code, name, region (only when a source returned one — none of the three
current sources does), sources answered/conflicting, consistency, confidence,
last-checked timestamp, status and the last failure reason. Fresh records are
reused without a request; only missing or expired ones are queued; Refresh
re-queries regardless of freshness and replaces a record only with a usable
answer. A failure over a known record keeps the country and marks it STALE.
Nothing is scheduled: eligibility only means a user-started run may query it.

### 11.3 UI and integration

The resolver toolbar gained **COUNTRIES**, the results toolbar's action is now
**MONITOR COUNTRIES** and is visibly disabled with its reason while a run is
running or paused. The detail dialog shows the record's status, region, sources,
agreement, confidence and last check, plus **REFRESH COUNTRY** for that resolver.
Flags appear in result rows (before the country label), the resolver list (beside
the address) and discovery rows; the IP address keeps `textDirection="ltr"` and
is forced LTR at bind time, so RTL mirrors the flag without reordering the
address. Country filtering and the Country ranking profile read the same
resolver state, with unknown last. CSV columns, history and AI prompts are
unchanged; a disputed record now contributes an empty `country` cell rather than
a country the data does not support.

### 11.4 Tests

New: `CountryExpiryTest`, `CountryStoreTest`, `CountryMonitorTest`,
`CountryFlagsTest`, `CountryFlagViewTest`. Extended: `CountryServiceTest`
(forced refresh, progress reconciliation, private skip), `CompactRowLayoutTest`
(RTL flag placement, LTR address), `ResultsUiTest` (disputed/failed group under
unknown; failure state copy) and `RankingTest` (country sort keeps unknown last).

Full suite: **262 tests, 0 failures** (`:app:testDebugUnitTest`, Robolectric
sdk 33). Baseline before this mission was 221.

### 11.5 Build and signing

- `:app:assembleRelease` → `publish/dns-console-2.3.1-country.apk`,
  **2,927,969 bytes**,
  sha256 `cc5be1aa01268941cef87bed7baaf73657a84c8a60cc8ea0cf8990d8b4c36a0d`.
- `apksigner verify -v`: `Verifies`, v2 scheme true, one signer,
  `CN=DNS Console, OU=Personal, O=Onlyicing1`, SHA-256
  `0f0cec62f01c4f8d2c06ea4cf4717f6519502932843df2121ad5799486697394` (the
  existing release key).
- `aapt dump badging`: `com.onlyicing.dnsconsole`, `versionCode='25'`,
  `versionName='2.3.1'`, `sdkVersion:'24'`, `targetSdkVersion:'34'`. This mission
  mandates no version bump, so the build keeps 2.3.1 / 25; this APK is a Mission
  2 build, not the 2.3.1 release asset.

### 11.6 Not verified on a device

`/dev/kvm` is unavailable, so there is no emulator or real-device run. These are
**not** verified and must not be assumed: flag legibility at 16 dp on real
densities, OEM layout inflation under hardware font-scale and display-size
overrides, RTL mirroring in a real RTL locale, TalkBack announcement order, and
whether the three providers answer on a given network. Unit and Robolectric tests
prove the logic, state mapping, asset coverage, inflation and row layout — not
on-device appearance.

## 12. Live benchmark results (incremental delivery)

### 12.1 Symptom

During a running benchmark the log streamed continuously while the Results
table stayed empty: counter `0 rows`, "Collecting samples…" visible, progress
`0/18566`. Configuration: UDP transport, AUTO path, 8 samples, 2.0 s timeout,
8 workers, one target (PlayStation Network, which has two hosts).

### 12.2 Proven root cause

`BenchmarkEngine.execute(...)` submitted **one TCP-handshake task per resolver
into the same bounded worker pool before any measurement task**:

```java
if (config.measureTcp && handshake != null) {
    for (final Resolver resolver : resolvers) futures.add(pool.submit(handshake...));
}
for (final Resolver resolver : resolvers) { ... futures.add(pool.submit(measure...)); }
```

`Executors.newFixedThreadPool(workers)` drains its queue in submission order, so
all handshakes ran before the first unit. `BenchmarkConfig`'s UI constructor
always passes `measureTcp = true` (`BenchmarkConfig(tcp, samples, timeoutMs,
workers, measureEdge, gapMs, path, sockets)` delegates with `true`), so this
stage exists even for a UDP run — which is why the log showed TCP handshake
lines while the transport was UDP.

18,566 units over two PSN hosts is 9,283 resolvers, therefore 9,283 handshake
jobs queued ahead of every measurement. Each handshake is up to three TCP
connects bounded by `min(timeoutMs, 900)` ms, i.e. up to ~2.7 s for a filtered
address; with 8 workers the handshake phase alone is roughly 20–50 minutes.
`onProgress` only counts units, so it stayed at `0/18566`, and `onUnit` never
fired once. Results were never produced — nothing was dropped, overwritten or
filtered: the engine simply had no completed unit to deliver.

### 12.3 Fix

1. **`engine/BenchmarkEngine.java`** — the handshake for a resolver is now
   submitted immediately before that resolver's own measurement tasks, inside
   the existing resolver loop. One scheduler, one pool, one result path; no new
   executor or loop. The first measurements now start after at most a few
   handshakes instead of after every handshake, and every handshake still runs
   and still feeds `RunSummary.tcpMedian`.
2. **`MainActivity.onUnit`** — the live repaint is coalesced with an
   `AtomicBoolean`, so a burst of finished units produces at most one pending
   main-thread refresh instead of one full table rebuild per unit (which could
   flood the message queue and leave the table visually frozen during a run).
   The first completed unit still paints its row immediately.
3. **`ui/RunController.java`** — added a prober-injecting constructor and routed
   socket closing through `closeSockets()` so the unchanged production path can
   be driven by an in-process prober in tests. The default constructor behaves
   exactly as before (`new DnsProber()`, `new ConnectProber()`, real handshake).

Rendering still goes through `refreshRows(controller.units(), activeTargetKey)`,
so ranking, country filtering, the sort profile, the counter text and the empty
state all run on the same code as before; pause/resume/stop/completion are
untouched.

### 12.4 Changed files

- `android/app/src/main/java/com/onlyicing/dnsconsole/engine/BenchmarkEngine.java`
- `android/app/src/main/java/com/onlyicing/dnsconsole/ui/RunController.java`
- `android/app/src/main/java/com/onlyicing/dnsconsole/MainActivity.java`
- `android/app/src/test/java/com/onlyicing/dnsconsole/engine/BenchmarkLiveResultsTest.java` (new, 5 tests)
- `android/app/src/test/java/com/onlyicing/dnsconsole/LiveResultsTest.java` (new, 2 tests)

No CSV, history, AI, discovery, CountryStore/CountryMonitor or benchmark-loop
semantics were changed.

### 12.5 Regression tests

`BenchmarkLiveResultsTest`:

- `aHandshakeBacklogNeverHoldsBackTheFirstResult` — 30 resolvers, slow
  handshake, 2 workers: the first unit must arrive while fewer than half the
  handshakes have run, progress must be > 0, and all 30 handshakes must still be
  recorded in `tcpMedian`. Verified to fail on the old ordering
  (`BenchmarkLiveResultsTest.java:144`) and pass on the fix.
- `concurrentWorkersDeliverEveryMeasurementExactlyOnce` — 25 resolvers × 2
  hosts, 8 workers: exactly 50 deliveries, no duplicate key, summary identical.
- `aStoppedRunKeepsExactlyTheUnitsItDelivered` — rows stream, then cancel keeps
  exactly the delivered set (no loss, no duplication).
- `rowsAppearOneResolverAtATimeAndStayRanked` — a finished unit is already a
  row; partial rows are ranked (fast one first); a failed unit is a row with no
  samples, not eligible, rank 0.
- `failedProbesAreDeliveredButNeverBecomeSuccessfulRows` — delivered units keep
  empty samples/timeouts, rows stay ineligible, `Ranking.best` is null.

`LiveResultsTest` (Robolectric, real Activity + real controller):

- `rowsAppearWhileTheBenchmarkIsStillRunning` — rows and `N rows` counter appear
  while `controller.isRunning()` is true, the placeholder is `GONE`, and after
  completion exactly one row per resolver remains.
- `anEmptyRunShowsNoRowsAndNoInventedNumbers` — an empty summary renders zero
  rows, keeps the empty state visible and reports `0 rows`.

Full suite: **269 tests, 0 failures** (`:app:testDebugUnitTest`, Robolectric
sdk 33). Baseline before this change was 262.

### 12.6 Build and signing

- `:app:assembleRelease` → `publish/dns-console-2.3.1-live-results.apk`,
  **2,928,601 bytes**,
  sha256 `d2f4499407139ce16f2eac66cf17738d268358c85b05270d62ee30f29ce3f59c`.
- `apksigner verify -v`: `Verifies`, v2 scheme true, one signer,
  `CN=DNS Console, OU=Personal, O=Onlyicing1`, SHA-256
  `0f0cec62f01c4f8d2c06ea4cf4717f6519502932843df2121ad5799486697394`
  (the existing release key).
- `aapt dump badging`: `com.onlyicing.dnsconsole`, `versionCode='25'`,
  `versionName='2.3.1'`, `sdkVersion:'24'`, `targetSdkVersion='34'`. No version
  bump, and this APK is not a published release asset.

### 12.7 What the tests do and do not prove

They prove the engine now emits a completed measurement to the listener without
waiting for the handshake backlog, that every unit is delivered exactly once
under 8 concurrent workers, that stop/completion preserve the delivered set, that
failed probes never become ranked measurements, and that the real Activity
renders rows and the row counter during an active run in Robolectric.

They do **not** prove on-device behaviour: `/dev/kvm` is unavailable, so the
9,283-resolver, 18,566-unit case was not re-run on hardware. Not verified on a
device: real time-to-first-row on a mobile network, handshake pacing against
carrier filtering, list scrolling/jank with thousands of live rows, and whether
a real run's provider answers match the in-process prober.
