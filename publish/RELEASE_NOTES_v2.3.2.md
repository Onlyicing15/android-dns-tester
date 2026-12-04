## Pinglens 2.3.2 — results that appear while the benchmark is still running

The native Android DNS, latency and network-stability diagnostics app (no WebView,
no embedded Python). 2.3.2 fixes the live Results table: rows now stream in as
each resolver is measured instead of staying empty until the end of a run.
Everything from 2.3.1 — country detection, the compact result rows, discovery,
ranking profiles, pause/stop, bufferbloat, AI analysis — is unchanged.

Built from this tag with versionCode 26.

### Symptom

During a running benchmark the Log panel streamed continuously while the Results
table stayed empty: counter `0 rows`, "Collecting samples…" visible, progress
`0/18566`. The run used UDP transport, AUTO path, 8 samples, 2.0 s timeout and
8 workers against one target with two hosts (9,283 resolvers, 18,566 units).

### Root cause

`BenchmarkEngine.execute` submitted **one TCP-handshake task per resolver into
the same bounded worker pool before any measurement task**. A fixed thread pool
drains its queue in submission order, so all 9,283 handshakes ran before the
first measurement. The UI configuration always enables TCP measurement, so this
stage exists even for a UDP run. Each handshake is up to three TCP connects
bounded by `min(timeoutMs, 900)` ms — roughly 20–50 minutes of handshakes with
8 workers before unit one.

`onProgress` only counts completed units, so it stayed at `0/18566`; `onUnit`
never fired. Nothing was dropped or filtered: the engine had no finished unit to
deliver yet.

### Fix

- **`engine/BenchmarkEngine.java`** — a resolver's handshake is now submitted
  immediately before that resolver's own measurement tasks, inside the existing
  resolver loop. One scheduler, one pool, one result path; every handshake still
  runs and still feeds `RunSummary.tcpMedian`. The first measurements start after
  a few handshakes instead of after all of them. Cancelling a run is also
  race-free: unit delivery and the summary snapshot share one monitor, so a
  delivered row is always in the summary and nothing is delivered after
  `onFinished`.
- **`MainActivity.onUnit`** — the live repaint is coalesced with an
  `AtomicBoolean`, so a burst of finished units produces at most one pending
  main-thread refresh instead of a full table rebuild per unit. The first
  completed unit still paints its row immediately.
- **`ui/RunController.java`** — added a prober-injecting constructor and routed
  socket closing through `closeSockets()` so the production path can be driven by
  an in-process prober in tests. The default constructor behaves exactly as
  before.

Ranking, country filtering, the sort profile, the row counter, CSV export,
history, pause/resume/stop and completion are untouched.

### Verification

- `:app:testDebugUnitTest`: **269 tests, 0 failures** (baseline before this
  change: 262).
- New regression tests (`BenchmarkLiveResultsTest`, 5 tests): a handshake backlog
  never holds back the first result (verified to fail on the old ordering), every
  measurement delivered exactly once under 8 workers, a stopped run keeps exactly
  the units it delivered, partial rows stay ranked, and failed probes are
  delivered but never become successful rows.
- New Robolectric tests (`LiveResultsTest`, 2 tests): rows and the `N rows`
  counter appear while the controller is still running, and an empty run invents
  no numbers.
- Signed release APK `pinglens-2.3.2-live-results.apk`, `versionCode=26`,
  `versionName=2.3.2`, `com.onlyicing.dnsconsole`, 2,928,633 bytes,
  sha256 `b17efa03f7dbc59ef58306380d0ba29baab6dc61b50968ad26085c85087afb8a`,
  `apksigner verify` OK (v2 scheme) with the same signer as 2.3.1
  (`CN=DNS Console`, certificate SHA-256
  `0f0cec62f01c4f8d2c06ea4cf4717f6519502932843df2121ad5799486697394`), so it
  installs as an update over 2.3.1 without uninstalling.

### Not verified on a device

No device or emulator was available here (`/dev/kvm` is absent), so the
9,283-resolver case was not re-run on hardware. Not device-verified: real
time-to-first-row on a mobile network, handshake pacing against carrier
filtering, and list scrolling with thousands of live rows. The upgrade path was
checked statically (same package, same signing certificate, versionCode 25 → 26).
