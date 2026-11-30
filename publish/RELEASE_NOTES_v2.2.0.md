## DNS Console 2.2.0 — Android DNS Tester

The native Android DNS benchmark (no WebView, no embedded Python). 2.2.0 makes
customization instant, makes benchmarks roughly 2.5× faster, and adds real
VPN/Direct network paths, MTU diagnostics and a network comparison report.

Everything below is in the attached APK, built from this tag with versionCode 22.

### Instant customization (no restart, no Activity recreation)

- Theme, palette, accent and density changes repaint the live view tree and every
  adapter row in place — the workspace, the open customization dialog and the
  network report update the moment you tap.
- **Icon styles now actually change the icons.** The UI uses a small vector
  `IconDrawable` set (outline, rings, dots, square, chip) applied to every icon
  slot, instead of a stored preference nothing read.
- **Animation controls are functional**: off / fast / standard / slow change the
  duration used by the panels, and *off* really disables them.
- **12 font families** plus **custom TTF/OTF import** through the system file
  picker; the family is applied across the app, including the imported face.
- **Persian/Arabic**: bundled families fall back per-glyph, RTL modes
  (auto / LTR / RTL) set layout direction, and a Persian sample is rendered in the
  live preview so the shaping can be seen before applying.
- **Text scaling 0.75×–2.00×** for all text plus separate scales for headings,
  body, numeric columns and captions.
- Large text no longer collapses panels: every fixed height became
  `wrap_content` + `minHeight`, and the summary strip no longer steals the space
  the resolver/result lists need.
- The dialog previews every choice before you apply it, and all settings persist.

### Benchmark speed

The old scheduler slept a fixed 60 ms between every sample, serialized all work
behind a small worker pool, and opened a fresh socket per probe.

- **Per-resolver pacing (15 ms)** replaces the fixed sleep, so samples that a
  resolver can answer immediately are no longer delayed artificially.
- Units run in parallel on a bounded pool (auto-tuned, capped at 16 workers);
  UDP sockets are reused per thread/resolver/path and closed once per run.
- Live progress **and remaining-time estimate**.
- Every probe is classified as **ok / timeout / connection failure / invalid
  response / protocol error**, and the counts are shown per run and per resolver.

Measured under identical conditions (three resolvers, 8 samples each, 15 ms
simulated RTT, 4 workers — the 2.1.0 default), both schedulers in the same JVM:

| Scheduler | Time for 48 samples |
|---|---|
| 2.1.0 (fixed 60 ms gap) | 1156 ms |
| 2.2.0 (parallel + pacing) | 468 ms |

**2.47× faster**, with identical sample counts and identical median/p95/jitter
values (asserted in `BenchmarkPerformanceTest`). Higher worker counts scale
further; the exact numbers are printed by the test.

### Real VPN / Direct paths

- **AUTO / VPN / DIRECT / COMPARE** are backed by `ConnectivityManager`, not by a
  label: the app enumerates VPN, Wi-Fi, cellular and underlying networks and picks
  a real `Network` for each path.
- Sockets are bound per path (process-level `bindProcessToNetwork` plus
  `Network.getSocketFactory()` for TCP) and each binding is **verified with a TCP
  handshake** before measurement, so a run can never silently measure the VPN and
  report it as Direct.
- Unavailable, blocked, lockdown and OEM-restricted paths are reported as
  unavailable with the platform reason — no results are invented for them.
- Every result carries the network it was measured on; VPN and Direct runs are
  kept in separate tables and compared side by side.
- Network changes during a run are observed and reported.

### MTU diagnostics

- **Local interface MTU** from `LinkProperties`/`NetworkInterface` (measured).
- **Path MTU**: an EDNS0-padding (RFC 7830) payload sweep over real DNS queries,
  reported as a **lower bound** with a confidence value, because Android does not
  allow setting DF on a UDP socket without root.
- VPN vs Direct MTU comparison, fragmentation/failure detection, and the
  methodology, destination and limitations are printed with the result.
- When nothing can be measured the value is **Unknown** with a reason.

### Network report

A new **NET** panel combines DNS median, TCP connect, jitter, failure rate,
stability, MTU and the recorded network context into one comparison view: per-path
resolver ranking, run history timeline, warnings derived from the measurements,
and copy/export of the whole comparison.

### Verification

- **98 JVM tests pass**, including new suites for live theming without recreation,
  icon/animation/font selection through the real dialog, Persian text and RTL,
  large-text layout at 2.0×, benchmark concurrency and legacy-vs-new performance,
  network binding and blocked-path handling, MTU padding and unavailable MTU
  behaviour, and comparison/advice logic.
- Signed release APK, sha256
  `489b56e42fe8294c3d689da428c830065669de561784ff168a9212cd1c9e57dd`.

### Known limitations

- **Not run on a physical device or emulator** (no `/dev/kvm` here). Real VPN
  binding, real path-MTU sweeps and on-device layout are therefore unverified;
  the code paths behind them are unit-tested with Robolectric and loopback
  sockets, and each one reports "unavailable" rather than guessing when the
  platform refuses.
- Path MTU is a DNS-payload estimate (a lower bound), not a raw ICMP PMTU probe.
- The tag-triggered CI release workflow still needs a keystore secret; this APK was
  built and signed locally with the repository keystore.
