# Rehab monitor

<!-- impeccable:product-schema 1 -->

## Platform

Android only, minimum API 24. Kotlin, Jetpack Compose and Material 3, with Python
3.11 embedded through Chaquopy. No cloud service, account or authentication.

## Users and purpose

People checking wearable readings and recording rehabilitation exercise sessions
on an Android phone. The wearable supplies real thigh/shin IMU and heel or forefoot
ADC readings over local Wi-Fi. Outputs are prototype estimates, not clinical
accuracy, diagnosis, anatomical knee angles, validated form or recovery scores.

## Capabilities and constraints

- **Home:** local-date calendar/history, grouped Squat and Sit-to-stand workouts,
  saved results, and review/closure of unfinished sessions after restart.
  Saved targets are loaded at session creation; completed cycles save once.
  Failed saves retain the exact attempt and block continuation until retry succeeds.
- **Settings → Register exercise:** healthy-thigh standing zero, one complete movement/return,
  measured preview and explicit reference save. Cancelled or failed replacement
  keeps the previously saved reference. Visible/system Back returns to Settings
  after cancellation succeeds, retaining Settings edits and its connection.
- **Sensors:** real raw/scaled IMU readings, independently labelled heel readings,
  bounded ten-second graphs and diagnostics. Optional legacy signed-axis/range
  setup, unloaded/loaded heel captures, standing reference, two movement checks
  and manually started/ended two-MPU sessions remain available.
- **Settings:** injured leg, whole-number targets from 1 to 1000 (default 10 each),
  and stable unloaded heel baseline capture/save/restore (version 1, ADC 1023).
- **Gait analysis:** separate Home entry, confirmed right-leg/bilateral forefoot
  setup, captures and standing calibration, measured path distance, manual
  baseline/comparison trials, explicit baseline replacement and editable tolerance.
  Usable timing comparisons require at least ten same-foot stride intervals on
  each side; strictly greater deviations determine Outside reference.

SQLite `exercise_references.db` schema version 4 stores references, settings,
grouped workouts and one gait baseline. Existing records and legacy schemas are
preserved. Legacy Sensors summaries are separate in-memory results: they survive
route exit during the same app process and clear after successful new Start;
process termination loses them. Live acquisition never resumes automatically.

Python owns sensor validation, calibration and calculations. Native workers
serialize processing and database work off the UI thread. Missing/stale values
remain unavailable. Backgrounding and route exits stop their owned connections;
grouped workouts retain a connection between children. Completed results survive
interruptions; partial cycles do not count.

Heel shares/contact are local ADC proxies, not calibrated force, pressure,
whole-leg loading or whole-foot stance. Gait forefoot loading is not verified heel
strike/toe-off; anatomical stance/swing/double support remain unavailable. Speed
and lengths are distance-derived trial averages. Mounting, thresholds, hardware
and accuracy still need physical verification described in README. Preserve the
firmware, CSV protocol, sensor side mapping and existing processing algorithms.

## Brand commitments

White, calm, accessible mobile-first UI. Android system sans-serif with medium
body/labels and semibold headings, sage accents, clear labels and Material controls/icons.
Home, Sensors and Settings use phone bottom navigation and a wide-screen rail.
No fabricated dashboard results or decorative shader. Retain brand SVG source
and font license. Native interaction/visual/accessibility acceptance requires
device execution; compiled Compose tests do not prove it.
