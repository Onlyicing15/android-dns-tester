## Pinglens 2.3.0 — DNS discovery, country control and ranking profiles

The native Android DNS, latency and network-stability diagnostics app
(no WebView, no embedded Python). 2.3.0 adds a real discovery pipeline with
country detection, finishable pause/stop, ranking profiles and partial-result AI
and export.

Everything below is in the attached APK, built from this tag with versionCode 24.

### DNS discovery with country control

**DISCOVER** in the resolver panel opens a planner that builds a candidate pool
from:

- the resolvers selected in the app (manual list),
- IPv4 and IPv6 CIDR ranges and `start-end` address ranges, one per line,
- a built-in seed catalogue of well-known public resolvers by country
  (US, CH, FR, DE, BR, TW, RU, CN, KR, VN, TR, IR, HK, SG, AU, SE, CA and the
  GLOBAL anycast group),
- random addresses inside the selected countries,
- exclusions by IP, CIDR or `country:XX`.

Modes: **country-first**, **selected countries only**, **random**, **balanced**
and **adaptive**. Limits are configurable (max resolvers, per-country cap,
screening samples, deep samples, IPv6 on/off, country detection on/off, resume).
The plan is previewed before starting — candidates, exclusions and duplicates —
and named profiles can be saved and reloaded.

Discovery is adaptive without being biased: every selected region is screened
first, the promising candidates are then deepened, and exploration of the
remaining regions continues, so a good resolver is never skipped just because its
first sample was unlucky. Screening is cheap (a couple of cache-busted queries)
and only survivors get the deep sample count and a TCP handshake.

### Country detection

**DETECT COUNTRIES** geo-locates the selected resolvers without running the
benchmark. Each lookup is repeated **3 times per resolver** across HTTPS
sources (ipwho.is, ipapi.co, rdap.org — no API keys). The result records the
country, region, source, number of answers, consistency and a confidence level:

- **HIGH** — at least three answers from at least two sources agree;
- **MEDIUM** — one source agrees with itself at least 75% of the time;
- **LOW / disagreement** — sources disagree; the app shows the split instead of
  pretending to know;
- **unknown** — nothing answered; the row says so.

Detection also runs during a benchmark and during discovery on a separate
single thread, so DNS timing is never delayed by a geo lookup. Detected
countries persist and appear in the row subtitle, the country filter and the
**Country ranking** profile.

### Finishable pause, stop and large scans

- **STOP** now stops scheduling immediately, aborts in-flight probes, resets
  their sockets, shuts the worker pool down and keeps every completed result.
- **PAUSE / RESUME** stops new samples at the next sample boundary, keeps the
  probe in flight, and excludes paused time from the run duration. Resume
  continues the same scan; a checkpointed discovery scan can be resumed from its
  file/memory checkpoint.
- Large scans use bounded adaptive concurrency, fast screening, deep testing of
  promising candidates, live progress and ETA, and incremental result
  persistence, so a partial run is already a usable result.

### Ranking profiles

Sorting is now a profile picker instead of a one-way cycle:

| Profile | What dominates |
|---|---|
| Fastest | DNS median (ties: jitter, then failure rate) |
| Gaming | low median + low jitter + low p95 |
| Most stable | jitter and coefficient of variation |
| Most reliable | success rate, confidence, failures |
| Lowest jitter | jitter |
| Lowest p95 | 95th percentile |
| Best TCP | measured TCP handshake, labelled fallback when absent |
| Country ranking | best per country |
| Balanced | every measured metric |
| Custom | six configurable weights |

Scores are a weighted sum of min-max normalised **measured** metrics; no metric
is invented. Rows that were not eligible (missing hosts, too few samples, too
many failures) are never ranked first, and only rows measured under comparable
conditions and targets are compared. Tapping a row explains its score
contribution and the tie-break that applied.

### Live results, AI and export

- Ranking, country filtering and the table update live while a run continues.
- **ANALYSE WITH AI** works on all rows, the top 10 by the active profile, or
  only the selected resolvers — including a run that is still in progress. Large
  tables are summarised (bounded top slice plus counts, country statistics and
  anomalies) rather than pasted whole, and the prompt forbids inventing numbers.
- **CSV export** exports exactly what the table shows, including a partial run,
  the active filter, country, TCP, confidence and score.
- History entries can be compared against the run recorded before them:
  per-resolver median and jitter deltas plus which resolvers appeared or
  disappeared, with a warning when the targets or transports differ.

### Verification

- `:app:testDebugUnitTest` — **190 tests, 0 failures**.
- New coverage: range parsing (IPv4/IPv6/CIDR/start-end), country detection
  (3 repetitions, agreement, disagreement, unavailable sources), adaptive
  planning and bias avoidance, ranking profiles and custom weights, discovery
  session, cancellation and pause/resume, partial prompts, history comparison,
  discovery dialog wiring and persistence.
- Performance: the discovery screening planner was measured against a naive
  every-address probe pass in the same JVM — `naive=270 probes/4388 ms` versus
  the screening pass, **4.2× less wall clock** at identical candidate coverage.
- Signed release APK built with the project keystore, verified with
  `apksigner verify` and `aapt dump badging` (versionCode 24, versionName 2.3.0).

### Limits

- No Android device or emulator is available in this environment, so
  on-device behaviour (real ISP geolocation, VPN paths, layout at large font
  scales) is **not device-verified**.
- Country detection depends on public geo services; when they disagree, the app
  reports disagreement rather than a country.
- Discovery probes use the default network path; VPN/Direct binding applies to
  the benchmark run, not to discovery.
- The app cannot change router settings; only recommendations are shown.
