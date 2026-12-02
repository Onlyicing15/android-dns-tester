## Pinglens 2.3.1 — country detection that actually runs, and a readable results table

The native Android DNS, latency and network-stability diagnostics app (no WebView,
no embedded Python). 2.3.1 fixes country detection and makes the result table
useful without opening a dialog per resolver. Everything from 2.3.0 — discovery,
ranking profiles, pause/stop, bufferbloat, AI analysis — is unchanged.

Built from this tag with versionCode 25.

### Country detection: the root cause, fixed

2.3.0 shipped a country detector that worked in unit tests and then produced
nothing on a phone. The causes were in the wiring, not the providers:

- **The benchmark path never detected a country.** `CountryDetector` was only
  reachable from the discovery dialog. A normal run created rows whose country was
  never looked up, so the country column stayed empty and the filter only ever
  offered "ALL".
- **Discovery threw its detections away.** A resolver's nine sequential HTTP
  lookups could take far longer than the scan, and the scan's executor was shut
  down after 2.5 s — the results that were still in flight were discarded, and
  there was no log line saying so.
- **The dialog swallowed discovery logs.** `DiscoveryDialog` forwarded scan events
  to a status label only, so country detection, plan notes and scan errors never
  reached the Log panel.
- **Nothing was recorded about a failure.** The detector logged nothing at all,
  which is why a real-device report contained no country-detection evidence.

What changed:

- Country detection is now part of every run. `CountryService` drives it for the
  benchmark's resolvers when the run finishes (a stopped run detects on its partial
  rows) and for the rows on screen via **DETECT COUNTRIES**. It runs on its own
  daemon thread, reuses cached verdicts, writes into the persisted country
  directory and reports each verdict so the table and the filter update live.
  Automatic lookups never overlap the latency samples, and detection never touches
  the probe pool, so Pause and Stop are unaffected.
- Detection is bounded. The three sources of a repeat are queried **in parallel**,
  each lookup has a hard timeout, and one resolver has a 15 s budget. A verdict
  records when the budget cut the repeats short instead of pretending they ran.
  A finished discovery scan waits up to 8 s for lookups already running and keeps
  what completed; dead candidates are no longer geo-located at all.
- Failures are classified and logged: not started, timeout, HTTP/API failure,
  parsing failure, no usable country result, sources disagree, cancelled, success.
  The Log panel now shows `country detect · <ip> → <cc> · <confidence> · <outcome>
  · n/m lookups · k/3 sources` plus one line per source answer or failure.
- The country chip shows how much data exists (`COUNTRY: ALL · 5/8 known`) instead
  of hiding an empty table behind "ALL".
- Private, loopback, link-local, CGNAT and multicast addresses are recognised
  before a request is sent, and in-flight lookups are closed on Stop.

Confidence rules are unchanged and conservative: high only for ≥3 agreeing
answers from ≥2 independent sources, medium for a clear majority, low when sources
disagree, unknown when nothing usable came back.

### Compact results table

Each row now carries what people were opening the detail dialog for:

```
#1  Cloudflare                 DE · high   S 96
    1.1.1.1
    DNS 12.4ms · P95 18.9ms · JIT 1.2ms · LOSS 0% · TCP 8.1ms · n 8
```

- rank, resolver name, address, detected country with confidence, profile score
- DNS median, p95, jitter, loss, TCP handshake, sample count
- `NO ANSWER` / `UNRANKED` when verification or eligibility fails
- unavailable metrics are an em dash, never `0`
- the strip wraps (up to four lines) instead of clipping, so it stays readable at
  large text scales and on narrow screens
- tapping a row still opens the full detail: raw samples, score contributions,
  conditions, verification and errors

Sorting, ranking profiles, country filtering, selection, AI analysis and CSV export
keep working on the same displayed rows; the CSV gained a `country_confidence`
column and still reflects exactly what is on screen.

### Verification

- `:app:testDebugUnitTest`: **221 tests, 0 failures**.
- New coverage: parallel lookups, budget truncation, timeout classification,
  cancellation, kind/JSON round-trip, log lines, the country service (detection,
  cache reuse, limits, double start, cancel), automatic detection once a run has
  finished (and after a scan, with dead candidates skipped and slow lookups
  surviving the drain), the compact row formatter, the activity-level table wiring
  and a 320 dp / 3× text layout test.
- Signed release APK `dns-console-2.3.1.apk`, `versionCode=25`,
  `versionName=2.3.1`, `com.onlyicing.dnsconsole`, 2,881,111 bytes,
  sha256 `8ce84a40e57cf0c20e087193d04e149bac8c1c57d5e9ee59bb6ef688915a293f`,
  `apksigner verify` OK with the same signer as 2.3.0.

### Not verified on a device

No device or emulator was available here (`/dev/kvm` is absent), so the real
ISP/VPN country results, the on-device country filter interaction and large-font
layout on hardware are implemented and unit-tested but not device-verified. Geo
answers still depend on public providers: an address can be unlocatable or
contested, in which case the app reports unknown or disagreement rather than a
guess.
