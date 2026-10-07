# Native Kotlin Android migration

## Approved intent

Replace the Flutter presentation and Dart application state with native Kotlin,
Jetpack Compose, and Material 3. Preserve current screens, behavior, real wearable
integration, local storage, and embedded Python processing. Remove Flutter from
the finished repository; do not maintain a parallel Flutter application.

The user approved this direction on 2026-10-07. This document is the written
design for review before the implementation plan.

## Constraints

- Android only; Kotlin + Jetpack Compose + Material 3.
- No mock data in production; unavailable sensor values stay unavailable.
- Keep embedded Python through Chaquopy; do not rewrite processing algorithms.
- Preserve application ID `com.example.rehab_monitor` and existing signing setup.
- Preserve SQLite database `exercise_references.db`, schema version 4, and stored payload contracts.
- Preserve minimum SDK 24, compile SDK 36, target SDK 36, and Java 17.
- Retain existing AGP 8.11.1, Kotlin 2.2.20, Gradle 8.14.1, and Chaquopy 17.0.0 unless a verified incompatibility requires a reviewed change.
- Preserve firmware, sensor protocol, calibration rules, thresholds, and sensor side mapping.
- Keep code simple, with focused feature files and shared code only where reused.
- Keep the white, calm, accessible UI and existing navigation/content.
- Synthetic test inputs remain permitted; they must not enter the production sensor path.

These decisions supersede the old mock-only and Flutter-specific project
instructions. Update those instructions during implementation.

## Approach

Convert the existing `android/` Gradle project in place. Keep it as the Android
project root instead of creating another application or moving working native
sources. Replace `MainActivity : FlutterActivity` with a Compose-capable Android
activity and direct calls to the existing Kotlin services.

The alternatives are a separate native application or staged Flutter/native
coexistence. Both add transition code and conflict with the requested removal of
Flutter; neither is part of this design.

Reuse `WearableConnection.kt`, `WearableStream.kt`, `RehabProcessing.kt`,
`ExerciseReferenceStore.kt`, and `WorkoutSessionPayload.kt`. Keep the four Python
modules in `android/app/src/main/python/`. Do not redesign storage or introduce a
backend, authentication, dependency injection framework, or additional database.

Native screen state replaces Dart controllers and platform channels. Existing
wearable callbacks provide sensor/analytics events; existing command callbacks
return results. Keep processing serialized and SQLite work off the UI thread.
Parse and validate events once in shared native state rather than in each screen.
Use focused state holders for connection, workout orchestration, and persistent
feature data; Compose screens render state and dispatch actions.

## Feature parity

| Feature | Required native behavior |
| --- | --- |
| App shell | Home, Register, Sensors, Settings; bottom navigation on phones and navigation rail on wide displays. |
| Home/history | Calendar by local session start date, saved workouts, per-exercise results, session start, and review/close of unfinished sessions. |
| Grouped workout | Squat/sit-to-stand selection, saved references and repetition targets, session zero, live counting, automatic target completion, end-early/interrupted outcomes, and grouped session ending. |
| Result saving | Stable attempt identity, exactly-once result insertion, automatic save, retry after failure, and no continuation while a result remains unsaved. |
| Register | Exercise choice, healthy-thigh reference recording, stable standing zero, finish/preview, explicit save, and re-record/cancel preserving the old reference. |
| Sensors | Real raw/physical readings, bounded 10-second heel history, diagnostics, signed-axis/range confirmation, heel capture, standing and movement calibration, and legacy session summary. |
| Settings | Injured leg, exercise targets from 1 to 1000, and unloaded heel baseline capture/save/restore. |
| Gait | Setup confirmation, bilateral forefoot captures, standing calibration, measured path distance, manually started/stopped baseline/comparison trials, explicit baseline replacement, editable tolerance, and existing result classification. |

Match existing controls, labels, validation, disabled states, loading/error
feedback, and results. No redesign or reduced placeholder screens. Use the
existing Dart implementation and regression assertions as the behavior reference.

Preserve default repetition targets of 10 per exercise and unloaded heel baseline
payload `version=1`, `adc_max=1023`.

## Lifecycle and failure behavior

- Permission denial, Wi-Fi rejection, connection loss, malformed data, and command failures retain current retry/error behavior.
- Pending commands and stale callbacks cannot mutate a newer connection or attempt; preserve generation guards and command exclusion.
- Stopped/stale readings clear live values and graphs. Capture loss and interruption rules remain in existing processing.
- A connected stream remains in the receiving state until its first valid sample. Legacy summaries survive snapshots without a summary and clear only after a successful new legacy session start.
- Leaving Sensors, Register, or Settings disconnects their route-owned connection. Grouped workouts retain their connection between exercise routes.
- Backgrounding stops live readings and interrupts active work; preserve completed results and summaries before clearing live state.
- Returning does not silently resume live counting or session zero. Process restart restores saved records and permits unfinished-session review/closure, without resuming acquisition.
- Failed reference/baseline replacement keeps the last saved reference. Failed workout saving retains a retryable pending result.
- Cancelling or interrupting standing zero before an exercise becomes active produces no saved attempt. Keep the same attempt ID across save retries.
- Preserve permission-result forwarding, processing cleanup, storage worker drainage, and database closure when replacing the Flutter activity.

## UI and assets

Retain Manrope and the existing palette: ink `#252B29`, muted `#656C68`, sage
`#47664F`, pale sage `#EAF1EB`, border `#E8EBE8`, and white surfaces. Move the font
into Android resources; retain Android launcher resources. Use Compose Material 3
widgets and SDK drawing facilities for readings/graphs. Preserve text scaling,
screen reader labels, contrast, scrolling, and accessible touch targets.

Inspect actual use of the Flutter grain shader while porting its owning UI. Any
visible effect must be reproduced with Android drawing without retaining Flutter;
an unused shader needs no replacement. Do not add decorative features.

## Flutter removal

Remove Flutter plugin loading, Gradle blocks/SDK values, embedding imports,
manifest metadata, and Flutter-specific launch resources. Pin the existing resolved
Android SDK/version values explicitly, retaining app version `1.2.0` / code `3`.
The resulting Gradle build must work without an installed Flutter SDK.

Remove `lib/`, Dart-only tests/goldens, `pubspec.yaml`, `pubspec.lock`,
`analysis_options.yaml`, `.metadata`, `ios/`, `macos/`, `linux/`, `windows/`,
`web/`, and Flutter-only assets/shaders after their required native equivalents
and regression coverage exist. Preserve `test/python/`, native tests, firmware,
Android wrapper, relevant documentation, and unrelated user files. Remove obsolete
generated Flutter artifacts within the repository and update ignore rules.

Update README, PRODUCT, DESIGN, and AGENTS to describe the actual native app and
replace Flutter run/check commands. Historical documents may retain historical
Flutter references; active build/code instructions must not depend on Flutter.

## Verification and completion

Retain existing Kotlin JVM, Android device, and Python test suites. Port relevant
Dart controller/widget regression assertions into native state and Compose tests.
Cover save retry/duplicate events, cancelled zero, background interruption,
reference cancellation, settings validation, data reload after restart, and gait
baseline replacement. Real UI data remains sensor/storage sourced; test fixtures
are confined to tests.

Required automated checks:

```powershell
py -3.11 -m unittest discover -s test/python -v
android/gradlew.bat -p android :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
# When a device/emulator is available:
android/gradlew.bat -p android :app:connectedDebugAndroidTest
```

Completion means all existing feature flows have native implementations, retained
and ported regression checks pass, the debug APK builds without Flutter, and
Flutter production source/build dependencies are removed. Report any unavailable
device check explicitly. Physical wearable behavior still requires the existing
hardware acceptance steps; automated tests do not substitute for those checks.

Preserving app ID, database, and signing setup enables in-place upgrades where
Android accepts the installed version/signature. Never uninstall the app or erase
its records to make migration tests pass.
