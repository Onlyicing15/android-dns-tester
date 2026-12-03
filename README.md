# Pinglens

Latency, DNS and network-stability diagnostics for gamers — Android app plus the
Termux/Linux console tool it grew out of.

## Files

| File | What it is |
|------|------------|
| `advanced_core.py` | The whole tool in one file — async DNS/game telemetry, DNS manager, APN benchmark (Shizuku), **and** the local web console (HTTP server + dashboard UI embedded). |

Everything is in a single `advanced_core.py`: the CLI, the web server, and the
dashboard front-end (HTML/CSS/JS are embedded as strings). There is nothing else
to copy alongside it — just run the one file.

## Android app

The Android build is a **native Java application** — no WebView, no embedded
Python, no local HTTP server. It resolves DNS itself with raw UDP/TCP packets
(`android/app/src/main/java/com/onlyicing/dnsconsole/engine/`), so there is no
interpreter and no renderer process to lose.

Download the latest signed APK from the
[**Releases page**](https://github.com/Onlyicing15/android-dns-tester/releases/latest):

1. Open the Releases page on your phone and download `dns-console-*.apk`.
2. Tap the file and allow "Install unknown apps" for your browser when prompted.
3. Open **Pinglens** and pick resolvers and targets, then **RUN TEST**.

![DNS Testing workspace](docs/screenshots/workspace-results.png)

*(Rendered from the real Android layouts by the Robolectric render test — not a
device screenshot.)*

### What it measures

- **DNS resolve time** — the time to get a validated DNS answer from each
  selected resolver, measured over repeated samples with cache-busting query
  names. UDP or TCP, separately.
- **Endpoint connect** — a TCP connect to the target's real host, timed
  independently of the resolvers, shown separately and never mixed into the DNS
  numbers.
- Per resolver: median, mean, p95, min/max, std dev, consecutive-sample jitter,
  spikes and failure rate.
- **Compact results table** — one row per resolver shows the numbers you compare
  with most: rank, name and address, country with its detection confidence, the
  profile score, and a metric strip with DNS median, p95, jitter, loss, TCP
  handshake and sample count. A metric that was not measured is a `—`, never a
  zero; the full breakdown, raw samples and score contributions stay one tap
  away in the detail dialog.
- **Ranking profiles** — Fastest, Gaming, Most stable, Most reliable, Lowest
  jitter, Lowest p95, Best TCP, Country ranking, Balanced and Custom (six
  configurable weights). A resolver is only eligible when it returned an address
  for every target host, produced enough samples and answered most probes; it is
  then scored from a weighted sum of **measured** metrics, normalised across the
  comparable rows. Tapping a row explains each contribution and the tie-break.
  Missing measurements (for example no TCP handshake) are labelled as missing,
  never replaced by an estimate.

### DNS discovery and country control

**DISCOVER** builds a candidate pool from the selected resolvers, IPv4/IPv6 CIDR
ranges, `start-end` ranges, a built-in per-country seed catalogue, random
addresses and exclusions (`IP`, CIDR, `country:XX`). Modes: country-first,
selected-countries-only, random, balanced and adaptive; limits, samples and
IPv6/detection/resume toggles are configurable, profiles can be named and
saved, and the plan is previewed before anything is sent.

Discovery screens every selected region first, deepens the promising candidates,
then keeps exploring the rest — cheap screening instead of probing every address
equally, without dropping a candidate for one unlucky sample.

**MONITOR COUNTRIES** in the results toolbar (and **COUNTRIES** in the resolver
toolbar) opens the independent country monitor. It shows the plan before any
request — total, to check, reused and skipped — then live processed / known /
failed / skipped / remaining counts, with Stop and Refresh. Detection also starts
automatically when a benchmark finishes (including a stopped run, so partial
results get countries too) and during a discovery scan. Automatic lookups start
only after the benchmark has stopped measuring, so no geolocation traffic can
overlap the latency samples; while a run is RUNNING or PAUSED the monitor action
is visibly disabled with its reason, and detection always uses its own threads —
never the probe pool. There is no timer, background job or scheduler: every
lookup belongs to a batch the user started.

Each resolver gets **three repeats** against three HTTPS sources (ipwho.is,
ipapi.co, rdap.org). The sources of one repeat are queried in parallel and a
whole resolver has a hard wall-clock budget, so detection cannot outlive the
scan that asked for it; a stopped scan keeps every verdict that already
completed. Private, loopback, link-local and CGNAT addresses are recognised
before a request is made.

Every verdict records each lookup, the sources that answered, their agreement
and a confidence: high only for at least three agreeing answers from two
independent sources, medium for a clear majority, low for disagreement, and
unknown when nothing usable came back. Failures are classified instead of
collapsed into one silent "unknown" — not started, timeout, HTTP/API failure,
parsing failure, no usable country result, sources disagree, success — and
each one is written to the Log panel with the resolver address and source, so a
missing country can be explained. Detected countries drive the table, the
country filter (its chip shows how many rows have a known country) and the
Country ranking profile.

#### Country database and cache policy

Verdicts persist locally in the `countries` preference (schema 2) and are reused
in later sessions, so a resolver is not geo-located again just because the app
restarted. The store is bounded twice over — **2,000 records or 512 KB of JSON,
whichever comes first** — and prunes before every write: addresses in the current
resolver list are protected, records holding a country outlive records without
one, and fresh records outlive stale ones. Writes are batched, not per lookup.

The cache windows are explicit: an agreed high/medium answer is fresh for 30
days, a single-source (low) answer for 7 days, a disputed record is eligible
again after a day and a failed one after six hours — and only inside a run the
user starts. Nothing dispatches a lookup on a timer. A refresh that fails **keeps
the last known country**, moves the timestamp and marks the record STALE with the
failure reason, so a flag never silently disappears or turns into a guess. The
2.3.1 verdict array migrates to schema 2 on first load (codes and names kept,
statuses derived), with a one-time `countries_backup_v1` copy; unreadable JSON
reads as an empty store and leaves the old key intact.

#### Country flags

Every row — results, resolver list and discovery — shows a compact 16×12 dp flag
drawn from **bundled VectorDrawables** (`res/drawable/flag_<cc>.xml`, flat paths,
no emoji, no font dependency, no new Gradle dependency). States never mislead:
FRESH shows the flag at full opacity (`DE · high`), STALE keeps the last known
flag dimmed to 40% **and** says `DE · stale`, while DISPUTED, FAILED, UNKNOWN and
PRIVATE show no flag at all (`disputed`, `country unavailable`, `unknown`,
`private`). Each flag carries a country/state `contentDescription`; the visible
code is not announced twice. Addresses stay LTR with `textDirection="ltr"` so
`1.1.1.1` never reorders beside a flag in an RTL locale. Disputed and failed
rows group under `unknown` in the country filter, and the Country ranking profile
keeps unknown rows last.

### Pause, stop and partial results

**STOP** stops scheduling immediately, aborts in-flight probes, releases their
sockets and the worker pool, and keeps completed results. **PAUSE / RESUME**
stops new samples at the next boundary, excludes paused time from the duration
and continues the same run; discovery scans checkpoint so they can be resumed.
Ranking, country filtering and AI analysis work on partial results while a run
continues, and CSV export writes exactly what the table currently shows.

### Network paths: AUTO / VPN / DIRECT / COMPARE

The path chips above the workspace pick a real Android `Network`, not a label.
**AUTO** uses the default network, **VPN** the active VPN, **DIRECT** an underlying
non-VPN network, and **COMPARE** runs the same resolvers and targets on both and
keeps the two result tables side by side. Sockets are bound per path (process
binding plus the network's socket factory for TCP) and each binding is verified
with a TCP handshake before measuring, so a Direct run can never silently go
through the VPN. A path that the platform refuses is reported as unavailable with
the reason instead of producing numbers.

### MTU diagnostics

**NET → MTU** shows the local interface MTU (measured from `LinkProperties`), a
path-MTU lower bound from an EDNS0-padding DNS payload sweep, the VPN-vs-Direct
comparison, and the methodology, destination, confidence and limitations of each
number. Values that cannot be measured are shown as **Unknown** with a reason —
nothing is estimated silently.

### Network report

**NET** combines DNS median, TCP connect, jitter, failure rate, stability, MTU and
the recorded network context (interface, VPN flag, path) into one comparison view,
with per-path resolver ranking, a run timeline and warnings derived from the
measurements. The whole comparison can be copied or exported.

### Loaded latency (bufferbloat)

**NET → BUFFERBLOAT TEST** measures the latency your connection develops *under load*:
idle, during a real download, during a real upload, and with both at once. It runs a TCP
handshake probe every 250 ms while generating real HTTP traffic over the same VPN/Direct
path, then reports the added latency, jitter, loss and an A–F grade per phase, names the
likely cause (download-side, upload-side or both) and gives shaping/SQM advice — while
stating plainly that the app cannot change router settings. Traffic is bounded by an
explicit byte budget and duration (25 MB down / 10 MB up by default, configurable), warned
about before START, and released immediately on cancel or dialog close. Results are kept
in history and compared across paths in the NET report.

### Customization

Theme, palette and density changes apply instantly without recreating the
activity — the workspace, the open dialog and the network report all repaint in
place. Icon style really swaps the icon set, animation style has a working *off*,
there are 12 font families plus TTF/OTF import, RTL modes for Persian/Arabic, and
text scaling from 0.75× to 2.00× with separate heading/body/numeric/caption sizes.
Every option is previewed in the dialog and persisted.

The full explanation, the crash root cause and the verification matrix are in
[**REPORT.md**](REPORT.md).

### Interface

Dark, desktop-style workspace with a left rail: **TEST** (resolver list, target
list, test setup, results and log as fixed panels side by side), **AI** (OpenRouter
analysis of the last run) and **INFO**. Lists scroll inside their panels instead
of the page scrolling; landscape/tablet layouts use extra columns.

### Build and test

```bash
cd android
./gradlew :app:testDebugUnitTest    # 262 JVM tests (engine, network, country, flags, theme, layout, bufferbloat)
./gradlew :app:assembleRelease      # signed APK, needs JDK 17 + Android SDK 34
```

Pushing a tag like `v2.2.0` (or running the **Android Release** workflow by hand)
builds the APK and attaches it to a GitHub Release.

Notes:

- Requires Android 7.0 (API 24) or newer; one universal APK, 2.8 MB.
- The APK is signed with the local release key (`android/keystore.properties`,
  gitignored). The `v*` CI workflow builds and tests, but signing there needs the
  keystore supplied as a repository secret. Only install builds from this
  repository's Releases page.
- The desktop/Termux web console below is unchanged and still runs
  `advanced_core.py`; the Android app no longer bundles it.

## Run the CLI

```bash
python advanced_core.py
```

## Run the local web console

```bash
python advanced_core.py --web                    # auto-opens your browser on http://localhost:8000
python advanced_core.py --web --port 9000        # pick a port
python advanced_core.py --web --no-open          # don't auto-open; just print the link
python advanced_core.py --web --all              # bind 0.0.0.0 so other devices on your LAN can open it
python advanced_core.py --web --background       # no auto-open (for boot scripts)
python advanced_core.py --web --install-autostart # (Termux) start automatically at boot via Termux:Boot
python advanced_core.py --web --api-key sk-or-... # default OpenRouter key for AI analysis
```

For AI analysis you can also export the key instead of passing the flag:

```bash
export OPENROUTER_API_KEY=sk-or-...
python advanced_core.py --web
```

On Termux it opens automatically via `termux-open-url` (install `termux-tools`);
on desktop it uses `open` / `xdg-open` / the Python `webbrowser` module. If
nothing opens, the server always prints the local link to paste into a browser.

You can also start it from the CLI menu with the `[W]` option.

For autostart: install the **Termux:Boot** app from F-Droid, open it once, then
run `python advanced_core.py --web --install-autostart` and reboot. The console
will come up on your LAN automatically.

### What the dashboard does

- **Bulk Scanner** — paste thousands of DNS servers (one per line or comma
  separated). They are scanned in parallel with a thread pool; tune **workers**
  (concurrency), **chunk** (how often progress is reported), **protocol** and
  **timeout**. The protocol can be **UDP (53)**, **TCP (53)**, **TLS / DoT (853)**,
  **UDP + TCP** together, or **Auto** (try each until one answers) — the results
  table shows which protocol actually replied. Pick a **probe target** (Google,
  a game or a CDN) so every server is asked to resolve that host, and tick
  **geo-locate** to resolve each server's country/ASN. Large lists are sent with
  a POST body, so tens of thousands of servers no longer overflow the URL.
  Results stream in live with latency bars, jitter, loss and status. Filter,
  show alive-only, and **export CSV** (includes country/ASN). After a scan the
  panel also suggests **recommended pairs** — a fastest pair and a
  best-diversity pair from different countries.
- **Fixed 3-row deck, no page scroll** — all thirteen sections sit side by side
  in a dashboard that fills the screen in at most **three rows**, so nothing is
  off-screen and the page never scrolls. Each card is a tile that opens and
  closes in place: click its header (or the chevron, or anywhere on a collapsed
  tile) to expand/collapse it, and the state is remembered in your browser.
  **expand all / collapse all** live in the dock bar at the top, and the **⤢**
  button on any card pops it into a full-screen **focus** overlay (Esc or ✕ to
  close). Tall content scrolls *inside* its own card, so the page itself stays put.
- **Navigation** — a hamburger menu (top-left) opens a side drawer listing every
  section; tapping a section opens and flashes it (everything is already on
  screen, so there is nothing to scroll to).
- **Auto-Test** — a timer that re-runs the scan on an interval, forever (or for a
  fixed number of cycles). Fully customizable: interval, protocol, packets,
  workers, target source (scanner box or saved list), **probe target**, and
  latency/jitter/loss alert thresholds. Set a **chunk size** to test only that
  many servers per cycle and **rotate through the list**, so a huge list is
  covered progressively instead of all at once. A countdown ring shows the time
  to the next cycle, and a live log records every cycle and alert.
- **Stability** — deterministic 0–100 ranking built up across every scan and
  **saved to disk** (`~/.dns_console_history.json`) so it keeps building between
  sessions. Clear it any time.
- **Saved DNS** — add one, or paste many at once. Persisted to `~/dns_list.txt`
  and shared with the CLI's DNS manager.
- **Probe Lab** — DNS resolve, TCP ping, TLS handshake, HTTP GET, **game
  latency** (protocol-aware, per profile), MTU advice, and a **UDP / TCP / TLS**
  probe that tests all three DNS transports side by side. The protocol probe
  takes a **resolver IP** and a **probe target**, so you can ask a specific
  server (e.g. `1.1.1.1`) to resolve a chosen game/CDN host over UDP, TCP and DoT.
- **Network · VPN** — public egress IP, country, ISP, active interface, VPN
  tunnel flag and MTU — check what your VPN exposes.
- **Device** — a read-only Shizuku snapshot (operator, network type, interface, VPN).
- **APN Benchmark** — lists carrier APNs; benchmarking switches the preferred
  APN, tests each, then restores the original (Shizuku; confirm-gated).
- **Game Profiles** — add/remove profiles (shared with the CLI).
- **Diagnosis** — reference-host + gateway reachability with a quality rating.
- **Import DNS list** — drop or paste **any** file and every DNS server in it is
  detected. Handles plain text, CSV, JSON, logs, HTML/XML, UTF-16, gzip, and ZIP
  containers (`.zip`, `.xlsx`, `.ods`, `.docx`). Then save the list or scan it
  straight away.
- **AI Analysis (OpenRouter)** — send your scan or history to an OpenRouter model
  for a plain-English ranking and a primary/backup recommendation. A model menu
  lets you filter the full OpenRouter catalogue by **free** or **paid** and shows
  each model's input price. Paste a key in the UI (kept in your browser) or start
  the server with `--api-key` / `$OPENROUTER_API_KEY`.
- **Appearance** — six theme presets plus custom accent/text/muted/background
  colours, font family, font size, UI density and effect toggles (aurora, grid,
  scanlines, sparkles). Saved in your browser and applied instantly.
  The default **Bento** preset is a soft-ground board of large rounded tiles
  with a lime primary accent (the accent you pick also drives buttons, chips and
  badges). The default preset was previously called "Nexus"; the stored theme is
  kept per browser, so use **reset** to pick up the new look.


Everything runs on your machine; no external services, no dependencies beyond
the Python standard library. The only outbound call is to OpenRouter, and only
when you click an AI button.
