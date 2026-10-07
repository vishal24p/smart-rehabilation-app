# Native Kotlin Migration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace Flutter with native Android UI while preserving every current real sensor, reference, workout, settings, and gait flow.

**Architecture:** Convert the existing Android project in place. Compose screens observe focused Kotlin state holders and call the existing wearable/Python and SQLite services directly. Keep current payload contracts, processing, and storage; remove Flutter once equivalent native flows and tests exist.

**Tech Stack:** Kotlin 2.2.20, Compose Material 3, Android SDK 24/36/36, Java 17, AGP 8.11.1, Gradle 8.14.1, Chaquopy 17.0.0/Python 3.11, existing SQLite.

**Spec:** `docs/superpowers/specs/2026-10-07-kotlin-migration-design.md` (approved).

## Global Constraints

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

## Review Focus

1. Duplicate terminal analytics and failed saves must preserve one attempt ID and block continuation until saved (Task 3).
2. Permission rejection/background/disconnect must not let stale callbacks restore readings; retain final interruption results (Tasks 1, 3, 4).
3. Existing database upgrades and process restart must retain saved records without resuming live counting (Tasks 1, 3, 6).
4. Invalid/nullable sensor metrics and invalid reference/settings/gait values must remain unavailable or rejected, never displayed as measured zeros (Tasks 1, 2, 4, 5).
5. Large text, narrow/wide screens, Android Back, and keyboard/system insets must leave actions reachable and preserve session/save barriers (Tasks 1–5).

## Execution and file boundaries

Reuse the existing exploration subagent for related questions. Assign one implementer per task and reuse it for corrections; do not close agents. Shared build/MainActivity/shell edits belong to the active task implementer only. Review completed tasks before proceeding; review the complete migration after Task 6.

Paths below use these literal roots to avoid repetition:

- **K:** `android/app/src/main/kotlin/com/example/rehab_monitor/`
- **U:** `android/app/src/test/kotlin/com/example/rehab_monitor/`
- **D:** `android/app/src/androidTest/java/com/example/rehab_monitor/`

Feature screens and their local state stay under `K/ui/`; shared transport/model/store state stays under K. Keep existing native services and Python modules unchanged unless a demonstrated integration issue requires a focused fix. Use CodeGraph before locating code; follow actual Dart behavior and tests, not stale PRODUCT text.

## Existing direct contracts

`WearableConnection(activity: Activity, event: (String) -> Unit)` exposes `connect(scaleConfirmed: Boolean)`, `permissionResult()`, `sessionCommand(arguments: Any?, completion: (Result<String>) -> Unit)`, and `disconnect(origin: String = "manual", completion: (String?) -> Unit = {})`. Its permission request constant is `6401`.

`ExerciseReferenceStore(context: Context, name: String = "exercise_references.db")` exposes `load(): List<Map<String, Any>>`, `save(value: Any?): Map<String, Any>`, `loadGait(): Map<String, Any>?`, `saveGait(value: Any?): Map<String, Any>`, `loadSettings(): Map<String, Any?>`, `saveSettings(value: Any?): Map<String, Any?>`, `loadSessions(): List<Map<String, Any?>>`, and `saveSession(value: Any?): Map<String, Any?>`.

Use existing `ExerciseReferencePayload`, `AppSettingsPayload`, `GaitReferencePayload`, and `WorkoutSessionPayload` validators at storage boundaries. Preserve all current wire keys. Commands remain `{action, config}`; supported actions are defined by `RehabProcessing.validateCommand` and the Python modules.

## Task 1: Standalone native build, shared state, and app shell

**Files:** Modify `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/app/build.gradle.kts`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/values/styles.xml`, `android/app/src/main/res/values-night/styles.xml`, `K/MainActivity.kt`. Create `K/WearableModels.kt`, `K/WearableController.kt`, `K/RehabStore.kt`, `K/ExerciseReference.kt`, `K/AppSettings.kt`, `K/WorkoutSession.kt`, `K/GaitAnalysis.kt`, `K/ui/RehabApp.kt`, `K/ui/RehabTheme.kt`, and `android/app/src/main/res/font/manrope.ttf` from the existing font. Test: `U/WearableControllerTest.kt`, `U/NativeModelsTest.kt`, `D/NativeAppTest.kt`; retain existing native/device tests.

**Interfaces:**
- `WearableState` contains typed nullable `latest: SensorSample?`, `analytics: RehabAnalytics?`, `history: List<HeelPoint>`, `status: WearableStatus`, `message: String`, `commandPending: Boolean`, and `commandError: String?`; derived thigh/gait/active match Dart.
- `WearableController(scope: CoroutineScope, connectNative: (Boolean) -> Unit, disconnectNative: suspend () -> String?, commandNative: suspend (Map<String, Any?>) -> String, openWifiSettingsNative: () -> Unit, nowMillis: () -> Long)` exposes `state: StateFlow<WearableState>`, `acceptEvent(json: String): Unit`, `connect(scaleConfirmed: Boolean = false): Unit`, `suspend sendSessionCommand(action: String, config: Map<String, Any?>? = null): Unit`, `suspend disconnect(): Unit`, and `openWifiSettings(): Unit`.
- `RehabStore(native: ExerciseReferenceStore)` exposes suspend `loadReferences(): List<ExerciseReference>`, `saveReference(value: ExerciseReference): ExerciseReference`, `loadSettings(): AppSettings`, `saveSettings(value: AppSettings): AppSettings`, `loadSessions(): List<WorkoutSession>`, `saveSession(value: WorkoutSession): WorkoutSession`, `loadGait(): GaitReference?`, `saveGait(value: GaitReference): GaitReference`, and `close(): Unit`. Serialize database operations on a single worker; drain it before closure.
- Port the existing Dart model fields and validation into the named Kotlin model files. Model companion `fromJson(value: Map<String, Any?>)` and instance `toJson(): Map<String, Any?>` preserve current schemas. `WearableModels.kt` owns sensor/Rehab/thigh snapshots; `GaitAnalysis.kt` owns gait snapshots/references; `ExerciseReference.kt` owns reference and thigh result; `WorkoutSession.kt` owns record/attempt.
- `@Composable RehabApp(connection: WearableController, store: RehabStore)` and `@Composable RehabTheme(content: @Composable () -> Unit)` own shell/theme. MainActivity owns actual service wiring, coroutine scope, permission forwarding, and lifecycle cleanup.

- [ ] Write model/event tests using current Dart test fixtures, including null metrics, malformed/nonfinite values, summary retention, receiving-before-sample, timestamp restart, 100-point/10-second history, stale-generation events, and command exclusion. Assertion examples:
  ```kotlin
  assertNull(controller.state.value.latest) // nonlive event
  assertTrue(controller.state.value.history.isEmpty())
  assertEquals(WearableStatus.receiving, controller.state.value.status) // live before sample
  assertEquals(previousSummary, controller.state.value.analytics?.summary) // snapshot lacks summary
  ```
- [ ] Run `android/gradlew.bat -p android :app:testDebugUnitTest`; confirm new tests fail for missing native models/controller.
- [ ] Remove Flutter Gradle loader/plugin/blocks and manifest placeholders/metadata. Pin SDK 24/36/36, NDK `28.2.13676358`, version `1.2.0`/`3`, and retain signing/ABIs. Use normal `android/build/` outputs instead of Flutter root redirection.
- [ ] Add Compose compiler plugin `2.2.20`, BOM `2025.09.01` (UI/runtime 1.9.2, Material3 1.4.0), activity-compose `1.11.0`, coroutines-android/test `1.10.2`, Compose UI test dependencies, and AndroidX test runner `1.7.0`/ext JUnit `1.3.0`. Add JVM `org.json:json:20240303` only for event-decoding tests. Set AndroidJUnitRunner; verify existing legacy device suites are still discovered. Do not add navigation/DI/chart libraries. Sources: [compiler setup](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler), [BOM POM](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2025.09.01/compose-bom-2025.09.01.pom), [Activity](https://developer.android.com/jetpack/androidx/releases/activity), [Test](https://developer.android.com/jetpack/androidx/releases/test), [Coroutines](https://github.com/Kotlin/kotlinx.coroutines/releases/tag/1.10.2).
- [ ] Enable core-library desugaring for `java.time` on API 24/25 using `com.android.tools:desugar_jdk_libs:2.0.3`; keep Java 17 compilation. Use `Instant` for stored UTC times and the device timezone for displayed calendar dates. Verify API 24 coverage where available. [Android API desugaring](https://developer.android.com/studio/write/java8-support).
- [ ] Implement the interfaces, native JSON decoding, off-main storage, and callback-to-suspend adapters. Preserve generation/summary guards; consume final disconnect snapshot before discarding live readings. Do not swallow cancellation or storage errors. Retain the existing explicit activity config-change handling and background interruption behavior.
- [ ] Implement phone bottom navigation/wide rail at 600 dp, palette/font, accessible insets and Android Back using Compose/Activity APIs. Later tasks fill feature destinations; temporary shell destinations do not satisfy final parity.
- [ ] Run unit tests, `:app:assembleDebug`, and `:app:compileDebugAndroidTestKotlin`; add device assertions for four destination labels, first-launch empty data, and reload of an existing version-4 database. Run connected checks when a device is available; report absence, do not fabricate a pass.
- [ ] Commit Task 1 files only: `feat: establish native Compose app and shared state`.

## Task 2: Real Register and Settings flows

**Files:** Create `K/ui/ExerciseReferenceScreen.kt`, `K/ui/ThighSessionPanel.kt`, `K/ui/SettingsScreen.kt`; modify `K/ui/RehabApp.kt`. Test: `U/ReferenceSettingsTest.kt`, `D/ReferenceSettingsScreenTest.kt`. Behavior sources: `lib/exercise_reference_screen.dart`, `lib/thigh_session_panel.dart`, `lib/settings_screen.dart`, their models and corresponding Dart tests.

**Interfaces:** Consume Task 1 models/store/controller. Produce `@Composable ExerciseReferenceScreen(connection: WearableController, store: RehabStore)`, `@Composable SettingsScreen(connection: WearableController, store: RehabStore)`, and `@Composable ThighSessionPanel(connection: WearableController, exerciseId: String, reference: ExerciseReference?, repTarget: Int?, onStart: (suspend () -> Boolean)?, onEnd: (suspend () -> Boolean)?)`. Keep feature-only form/save state in its screen file; expose the reusable panel for Task 3.

- [ ] Port reference/settings assertions before implementation: target `0`, `1001`, fractions, blank input rejected; `1`/`1000` valid; defaults `10`; heel zero version `1`/ADC `1023`; cancelled/rejected re-record preserves prior reference. In unit tests assert `assertEquals(oldReference, savedReference)` after cancellation and `assertFalse(saveEnabled)` for invalid target input. Add device assertions for zeroing/record/finish/preview/save and failed-save retry controls from existing Dart cases.
- [ ] Run unit/Android-test compilation and confirm missing screens/form logic fail.
- [ ] Implement all current commands, zero countdown, measured peak preview, explicit reference save, target/leg settings, and heel zero capture. Reference uses `thigh_tilt_v1`, `front_thigh`, measured peak as bend threshold, upright band `10.0`, UTC recorded timestamp. Show validation/errors and preserve old saved values until a successful save.
- [ ] Wire both destinations and route-owned connection cleanup. Check Back/tab exit and keyboard/large-font scrolling; controls must remain reachable.
- [ ] Run `:app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin`; run device tests if available. Confirm UI never invents sensor readings while disconnected.
- [ ] Commit: `feat: port exercise references and settings to Compose`.

## Task 3: Grouped workouts, Home calendar, and saved results

**Files:** Create `K/WorkoutController.kt`, `K/ui/SessionHomeScreen.kt`, `K/ui/WorkoutSessionScreen.kt`; modify shell/panel wiring. Keep result detail composable in `SessionHomeScreen.kt`. Test: `U/WorkoutControllerTest.kt`, `U/SessionHistoryTest.kt`, `D/WorkoutScreenTest.kt`; extend `D/ExerciseReferenceStoreDeviceTest.kt` only where native persistence parity lacks coverage. Sources: Dart workout/home files and four related test files.

**Interfaces:** `WorkoutController(connection: WearableController, targets: Map<String, Int>, save: suspend (WorkoutSession) -> WorkoutSession, scope: CoroutineScope, now: () -> Instant, newId: () -> String)` exposes `state: StateFlow<WorkoutState>` with `record: WorkoutSession?`, `preview: WorkoutSession?`, `hasAttempt: Boolean`, `needsRetry: Boolean`, `canChoose: Boolean`, `busy: Boolean`, `error: String?`; matching read-only controller getters keep test/action code clear. It exposes suspend `start(): Boolean`, `retry(): Boolean`, `beginExercise(exerciseId: String, reference: ExerciseReference): Boolean`, `endExercise(): Boolean`, `interrupt(): Unit`, `finish(): Boolean`. Define `WorkoutState` in the controller file. Produce `@Composable SessionHomeScreen(connection: WearableController, store: RehabStore, onWorkout: (WorkoutController) -> Unit, onGait: () -> Unit)` and `@Composable WorkoutSessionScreen(controller: WorkoutController, store: RehabStore, onFinished: () -> Unit)`.

- [ ] Port controller tests for target completion, ended-early/interrupted results, duplicate terminal events, initial save failure, retry failure/success, zero cancel, and process-restart history. Assert:
  ```kotlin
  assertEquals(1, controller.preview!!.exercises.count { it.id == attemptId })
  assertFalse(controller.canChoose) // unsaved terminal result
  assertTrue(controller.needsRetry)
  assertEquals(attemptId, controller.preview!!.exercises.single().id) // after retry
  assertTrue(controller.record!!.exercises.isEmpty()) // cancelled before active
  ```
- [ ] Run `:app:testDebugUnitTest` to confirm failures for missing controller/history behavior.
- [ ] Implement attempt IDs, serialized save barrier and event consumption as in Dart. Load saved targets at new workout start; preserve pending snapshot/id through failures, avoid duplicate saves, and await final interruption before disconnect/scope cleanup. Returning between exercises keeps the workout-owned connection.
- [ ] Implement Home/calendar/local-date grouping, month/date navigation, history loading/retry, workout selection/reference loading, active exercise panel, autosave/retry/result review, return/end-session controls, and unfinished-session close. Preserve current text/metrics; saved records restore after restart, live counting does not.
- [ ] Add history assertions spanning UTC/local midnight and leap-day/month boundaries; result nulls render `—`. Device assertions cover Back during pending save, session-end retries, narrow/large-font calendar fallback, and database reload without automatic connect/counting.
- [ ] Run `:app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin` and available device tests. Commit: `feat: port grouped workouts and session history`.

## Task 4: Live sensors and legacy calibration/session panel

**Files:** Create `K/ui/LiveSensorScreen.kt`, `K/ui/RehabSessionPanel.kt`; modify shell. Test: `U/LiveSensorStateTest.kt`, `D/LiveSensorScreenTest.kt`. Sources: `lib/live_sensor_screen.dart`, `lib/rehab_session_panel.dart`, related Dart tests.

**Interfaces:** Produce `@Composable LiveSensorScreen(connection: WearableController, store: RehabStore)` and `@Composable RehabSessionPanel(connection: WearableController)`. Consume existing `RehabAnalytics`/`RehabSummary` and Task 1 history; screen owns signed-axis/range confirmation form state.

- [ ] Port tests for raw versus scaled readings, null/stale metrics, independently labelled heel values, signed axis/range/mounting confirmation, capture progress, and frozen legacy summaries. Assert `assertNull(state.latest)` and empty graph after disconnect; assert prior summary survives a summary-less snapshot and clears only successful new legacy start.
- [ ] Run unit tests/Android test compilation to confirm missing panel/screen behavior fails.
- [ ] Implement sensor details, Connect/Disconnect/Wi-Fi actions, diagnostics, canvas heel graph, full calibration/setup UI, unloaded/loaded heel captures, standing/movement checks, start/end sessions, active/frozen summaries, quality reasons and unavailable metrics. Retain sensor side mapping, saturation/contact caveats, and exact existing command/config contracts.
- [ ] Wire route exit/background disconnect; disconnect or interruption must retain frozen summary before clearing graph/readings. Ensure unconfirmed setup cannot enable calibrated motion/session actions; no automatic permission-prompt loop.
- [ ] Run `:app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin`, available device checks, and Python suite once if processing integration changed. Verify large text and scrolling through every calibration action.
- [ ] Commit: `feat: port live sensor diagnostics and calibration`.

## Task 5: Gait baseline and comparison UI

**Files:** Create `K/ui/GaitSessionScreen.kt`; modify Home/shell navigation and `K/GaitAnalysis.kt` only for feature state/helpers. Test: `U/GaitStateTest.kt`, `D/GaitScreenTest.kt`. Sources: `lib/gait_session_panel.dart`, `lib/gait_analysis.dart`, and corresponding Dart tests.

**Interfaces:** Produce `@Composable GaitSessionScreen(connection: WearableController, store: RehabStore, onBack: () -> Unit)`. Consume Task 1 `GaitAnalytics`, `GaitReference`, `GaitMetrics`, `GaitSummary`, `GaitDeviation`; baseline persistence uses existing `loadGait`/`saveGait` facade. Feature state stays in this screen file unless its size warrants one focused local controller.

- [ ] Port validation/state tests for positive finite distance, tolerance, ten same-foot strides per side, UTC reference timestamp, failed/explicit baseline replacement, short/interrupted trials, nullable metrics, and triggered metric labels. Assert `assertEquals(oldBaseline, savedBaseline)` after failed/cancelled replacement; assert `assertFalse(startEnabled)` for zero/NaN/infinite distance. Retain strict `> tolerance` comparison tests in Python.
- [ ] Run unit tests/Android test compilation to confirm missing UI/state behavior fails.
- [ ] Implement right-leg/signed-axis/range/forefoot confirmations, independent unloaded/loaded captures, standing calibration, manual baseline/comparison start/stop, distance/tolerance forms, preview/explicit baseline save, result metrics/deviations and insufficient-data reasons. Preserve `gait_forefoot_timing_v1` and `right_thigh_shin_bilateral_forefeet`; ignore incompatible old heel references without deleting them.
- [ ] Wire Home → gait and Back cleanup. Setup completion must not start walking; failure/cancellation must retain the saved baseline. Preserve approximate/proxy metric labels and unavailable anatomical metrics.
- [ ] Run `:app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin`, Python tests, and available device checks. Commit: `feat: port gait baseline and comparison flows`.

## Task 6: Remove Flutter and complete migration verification

**Files:** Delete `lib/`, Dart tests/goldens only, `pubspec.yaml`, `pubspec.lock`, `analysis_options.yaml`, `.metadata`, `rehab_monitor.iml`, Flutter-only `android/rehab_monitor_android.iml`, `ios/`, `macos/`, `linux/`, `windows/`, `web/`, unused `shaders/`, and obsolete Flutter-only assets after native font/icon parity. Modify `.gitignore`, Android ignore rules, `README.md`, `PRODUCT.md`, `DESIGN.md`, `AGENTS.md`, and local Flutter property/generated registration files where present. Preserve Python/firmware tests and unrelated assets/files.

**Interfaces:** All preceding screens are connected and tested; standalone `android/gradlew.bat -p android` is the only application build entry point. No production Flutter/Dart/channel/shader dependency remains. MainActivity supplies only real native services.

- [ ] Review each existing Dart test against its native replacement before deletion. Keep a compact mapping in this plan under completion notes identifying the native suite covering each retired suite. Verify all spec feature rows against connected native screens; incomplete routes block cleanup.
- [ ] Before every recursive deletion, resolve/verify exact absolute targets are inside this repository. Use PowerShell native literal-path operations only. Remove approved Flutter targets and generated caches; do not remove `test/python/`, `test/firmware/`, Android native tests, firmware, user data, or unrelated ignored files.
- [ ] Remove `flutter.sdk` and Flutter version settings from local Android properties without changing SDK location; remove generated `io.flutter` plugin registration and stale launch resources. Remove dead GrainSurface/shader: exploration found no current screen imports/instances, so no effect needs replacement.
- [ ] Update active docs/project rules to real Kotlin/Compose/Python/SQLite behavior and native commands, retaining existing hardware acceptance instructions. Preserve signing identity/package/database and state the device/hardware checks actually run. Update ignore/build output paths; historical Flutter logs/designs need no rewrite.
- [ ] Run `py -3.11 -m unittest discover -s test/python -v` and `py -3.11 -m unittest discover -s test/firmware -v`; expect all retained tests to pass.
- [ ] Run `android/gradlew.bat -p android :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin`; expect BUILD SUCCESSFUL. Verify APK/output under `android/app/build/outputs/apk/debug/` and native build succeeds without Flutter local properties/plugins.
- [ ] Run `:app:connectedDebugAndroidTest` if device/emulator available; confirm retained legacy/device and new Compose tests execute. Check API 24 and API 36 lifecycle/permissions/insets where available. Never uninstall/wipe existing app records to obtain a pass. Report unavailable coverage explicitly.
- [ ] Inspect active source/build files for `io.flutter`, `dev.flutter`, MethodChannel/EventChannel, and `flutter.sdk`; expect no production matches. Inspect tracked Dart files; expect none. Run `git diff --check`, review the final diff and feature parity, then whole-migration independent review; fix findings and rerun affected checks.
- [ ] Commit reviewed cleanup: `chore: remove Flutter and document native Android workflow`. Report APK path, passed checks, remaining physical wearable checks, and any unavailable device verification.

## Plan self-review

Spec coverage: native build/identity/storage/DTOs/lifecycle → Task 1; Register/Settings → Task 2; workout/history/results/save barriers → Task 3; live sensors/legacy calibration → Task 4; gait → Task 5; Flutter removal/docs/full validation → Task 6. Python, firmware, storage schema, signing, unavailable values and accessibility are global constraints, with owning-task checks above.

All cross-task models and shared signatures are defined in Task 1; screens/controllers name the APIs they consume and produce. Review Focus items have explicit test owners. Each task ends with runnable native checks; fixture data is test-only. No product code changes are authorized until the user reviews this plan.
