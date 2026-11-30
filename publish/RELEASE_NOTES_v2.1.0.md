## DNS Console 2.1.0 — Android DNS Tester

The native Android DNS benchmark (no WebView, no embedded Python) with the
resolver manager, live OpenRouter model browser, full customization, run history
and export.

This release re-versions the reforge as **2.1.0 (versionCode 21)** and ships a
fresh signed build from `main`, so the updated app carries an unambiguous version
number instead of reusing 2.0.0. The feature set below is present in the attached
APK (verified in the packaged `classes.dex` after the build).

### DNS Manager

- Import TXT / CSV / JSON from the system file picker, or paste thousands of
  entries at once
- IPv4 and IPv6 validation, duplicate collapsing, and a report of rejected rows
- Search, all / favourites / custom filters, grouped view, saved collections
- Per-resolver menu: favourite, edit, delete (custom) or hide (built-in); bulk
  select and delete
- Export the current list back to JSON; everything persists across launches

### AI Model Browser

- Browse the live OpenRouter catalogue instead of typing a model name
- Free / paid filters, search, provider, context window and per-million pricing
  per row
- Refresh on demand, and a connectivity test that uses your saved OpenRouter key

### Customization

- Six built-in palettes plus custom background, panel and accent colours
- Font family, scale and weight, numeric face, density, icon style
- Animation speed, including a global *off* switch
- Persisted settings with reset-to-defaults; the workspace repaints immediately

### History and export

- Every completed run is recorded; open **HISTORY** to review or copy a ranked
  summary
- **CSV** exports the full per-resolver, per-target result table to the clipboard

### UI and readability

- Summary metrics (best resolver, DNS median, edge connect, failed) size to their
  content, so nothing is clipped
- Tighter labels that fit without ellipsis (`p95 13.1`, `1.1.1.1 · #1/4`)
- Resolver header keeps the selection counter and ALL / NONE; the manager lives
  in the add-row
- Post-run diagnostics append precise warnings (low reply rate, unverified hosts,
  endpoint failures) to the log

### Measurement integrity

Ranking rules and the probe path are unchanged: validated DNS answers over
repeated samples, a separate TCP endpoint connect measurement, and no synthetic
score. No benchmark data is fabricated.

### Known limitations

- Not run on a physical device or emulator; layout inflation and wiring are
  covered by Robolectric tests
- The landscape/tablet layout can still clip the TEST SETUP and LOG panels at
  short window heights
- The live OpenRouter fetch and the system file picker are exercised at
  parser/dialog level only

### Build

- `com.onlyicing.dnsconsole` 2.1.0 (versionCode 21), minSdk 24, targetSdk 34
- 48 JVM tests passing, signed release APK attached below
- sha256 `d0049fda15e51d92dab118856b4187665b019f6ffe7cf2a9a6382cc5355e6178`
