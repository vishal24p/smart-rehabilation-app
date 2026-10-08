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

## Completion notes — native migration

Tasks 1–5 implement the approved feature rows and have independent task reviews.
Task 1 storage-drainage/command-exclusion and Task 3 reconnect/frozen-result findings
were fixed and reviewed. Task 6 retires Flutter after the assertion mapping below.
The user explicitly approved keeping `AGENTS.md` deleted; that decision supersedes
the planned rewrite of that file. Historical documents remain historical.

### Retired Dart regression mapping

`U` means `android/app/src/test/kotlin/com/example/rehab_monitor/`; `D` means
`android/app/src/androidTest/java/com/example/rehab_monitor/`. This records actual
assertions, not equivalence based only on suite names. JVM checks are runnable on
the host. Android/Compose assertions are compiled coverage until a device runs
them; compilation does not establish visual, interaction, or lifecycle success.

| Retired suite under `test/` | Native critical assertions |
| --- | --- |
| `dashboard_render_test.dart` | `D/NativeAppTest.firstLaunchShowsFourDestinationsAndEmptyStorage` asserts no references/workouts/gait baseline, all four labels, and "No sessions yet". `D/WorkoutScreenTest.calendarFallbackAtLargeTextAndDateActionsRemainReachable` checks narrow 2x text/date controls. `RehabTheme` bundles `R.font.manrope`; empty Home has real Start/gait actions, no sample percentage. Original Flutter raster goldens are retired, not claimed as native visual verification. |
| `widget_test.dart` | `D/NativeAppTest.exclusiveTabsRetainActiveRegisterAcrossRailAndBottomResize` asserts Register/Sensors exclusivity, vertical rail versus horizontal phone tab positions, retained sit-to-stand zeroing/Cancel after resize, one begin/no disconnect before tab exit, and disconnected Sensors transition. `D/GaitScreenTest.homeOpensGaitAndBackReturnsWithConnectionCleanup` asserts separate Home→gait→Home navigation/cleanup. `D/WorkoutScreenTest` asserts exercise selection/child return and hidden shell navigation during details. First-launch empty storage guards fabricated history. |
| `session_home_screen_test.dart` | `U/SessionHistoryTest.localMidnightGroupingUsesSessionStartNotUtcOrEnd` asserts local midnight/start grouping, multiple records and newest order; `leapDayAndMonthNavigationCrossYearBoundaries` checks leap day and December/January; `historyFailureRetriesSavedRecordsWithoutAcquisition` asserts failed load then real reload. `D/WorkoutScreenTest.calendarLeapDayExposesSelectedScreenReaderTapAction`, `calendarFallbackAtLargeTextAndDateActionsRemainReachable`, and `savedUnfinishedSessionReloadsClosesWithoutCountingAndNullResultsShowDashes` assert day semantics, fallback, actual database reopen, failed-close retry/Back barrier, frozen metrics/dashes and zero connection starts. |
| `workout_session_test.dart` | `U/NativeModelsTest.storedRecordsRoundTripAndDuplicateAttemptsRejected`, `invalidUtcCalendarDatesAndSessionOrderRejected`, and `U/WorkoutSessionPayloadTest` assert roundtrip, invalid dates/targets/status/order/duplicate attempts/difference/duration contracts. `U/WorkoutControllerTest.failedCreationRetriesExactIdentityAndBlocksSelection`, `rapidTransitionsAndSequentialTargetsSaveExactlyOnce`, `resultFailureAndRetryFailureKeepFrozenAttemptAndPayload`, `zeroCancelAndNaturalZeroLossNeverInventResults`, `pendingBeginAckBlocksEndAndFailedCancelRetainsAttempt`, `earlyEndAndInterruptSaveActualCompletedRepsOnce`, and `terminalSaveEnqueuesBeforeDisconnectCompletesAndWaitsForWrite` assert stable identity, frozen exact retry, selection barriers, duplicate suppression, zero cancellation, and final reps/save drainage. Native storage device tests assert session upsert/reopen identity. |
| `workout_session_screen_test.dart` | `D/WorkoutScreenTest.activeBackConfirmsFailedEndStaysAndSuccessfulEndSavesBeforeReturn`, `pendingAndSavedChildStayFrozenThroughReconnectUntilReturn`, `failedSessionEndBlocksBackUntilRetrySavesEndedRecord`, `largeTargetZeroRestartAndBackgroundInterruptionSaveOnceWithoutResume` assert confirmation, failed-end/pending-save route barriers, frozen completion/retry/Return/no Start after reconnect, failed grouped end, target1000, zero restart and background save once/no resume. `U/WorkoutControllerTest.shortGapAndInterruptedZeroAllowSamePageRestartWithoutFakeHistory` asserts short gap/no stop or fake result and terminal interruption with actual reps. |
| `exercise_reference_test.dart` | `U/ExerciseReferencePayloadTest`, `U/NativeModelsTest.savedReferencesPreserveEveryWireField` and stored-result checks assert wire roundtrip, invalid number/version/date/exercise/threshold rejection and result consistency. `U/RehabStoreTest.storageErrorsReachLiveCaller` asserts native error propagation; `D/ExerciseReferenceStoreDeviceTest.testReferencesSurviveReopenAndInvalidReplacement` checks persistent replacement safety. `U/ReferenceSettingsTest.zeroCountdownDependsOnlyOnProcessorProgress` asserts 3/2/1/reset from processor progress. Retained Python thigh tests check interruption/live-null/count/result and reference calculation contracts. |
| `exercise_reference_screen_test.dart` | `U/ReferenceSettingsTest.cancelledRejectedAndFailedRerecordKeepOldReferenceUntilExplicitSave` asserts old reference equality on rejected/failed save and measured peak/threshold/UTC on success. `D/ReferenceSettingsScreenTest.referenceCommandsPreviewAndFailedSaveRetryPreserveSavedReference` asserts begin→zero→recording, Finish disabled until actual captured return/peak, explicit preview/save/retry/cancel and old saved peak preservation. `U/ReferenceSettingsTest` and `D/WorkoutScreenTest.inlineRecorderPendingBackAndFailedCancelRemainInsideExercise` assert pending begin/finish/Back/save barriers and failed cancel retry; managed recorder reload is wired to the same real store. Shared controller/processor tests cover zero reset/loss, no invented timer progression, and unavailable sensors. |
| `settings_screen_test.dart` | `U/NativeModelsTest.settingsDefaultsAndBoundaries`, `parsedHeelBaselineCannotBeChangedThroughNestedMaps`, `U/WorkoutSessionPayloadTest.settings_default_old_payloads_and_validate_each_target`, and `U/RehabProcessingTest.settings_validate_baselines_and_reject_invalid_replacements` assert defaults10, targets1..1000, leg/baseline validation and immutable payload. `U/ReferenceSettingsTest.invalidTargetsDisableSaveAndNeverWrite` asserts blank/fraction/0/1001/no writes; `targetAndLegSavesPreserveBaselineAndRetryExactCandidate` checks both targets, leg, baseline and exact retry. Capture checks assert fresh heel_zero→setup/progress1, version1/ADC1023, one save and disconnect invalidation. `D/ReferenceSettingsScreenTest.targetValidationAndSavedLegRetryControls` checks actual disabled/error/leg retry UI; `D/WearableRestoreDeviceTest.testSavedBaselineRestoresThroughActualPythonParser` verifies restore. |
| `wearable_connection_test.dart` | `U/NativeModelsTest.nullableReadingsAndMetricsStayUnavailable`, `invalidMotionAndAnalyticsRejected`, `parsedSummaryListsAreImmutable` assert missing shin, dual heel, finite/paired vectors, share/null/summary contracts. `U/WearableControllerTest` asserts receiving until valid sample, malformed/stopped clearing, history100/10seconds/timestamp restart, retained summary until successful start, one native command until completion even after waiter cancellation, coalesced disconnect/final summary, and late-generation rejection. `U/RehabProcessingTest` checks queued commands/frames and callbacks across generations; `U/WearableStreamTest` checks bounded framing, timeout, retry1/2/5, stop and old-generation events. `D/WearableRestoreDeviceTest` asserts stale Wi-Fi callbacks/retries/selection rejection. Flutter channel subscription/disposal cases retire with direct native callback lifetime equivalents, not unsupported-platform stubs. |
| `live_sensor_screen_test.dart` | `U/LiveSensorStateTest.pressureUsesUnroundedBoundaryAndNeverClassifiesMissingOrZeroLoad` asserts both exact10% boundaries and next outside shares, no calibration/zero/stale classification. `displayKeepsRawAndScaledValuesAndUnavailableMeaning` and `lateAnalyticsNeverThawStoppedMetricsOrHideFrozenSummary` assert exact units/precision/nulls/frozen summary. `D/LiveSensorScreenTest.rawDetailsPressureAndLossStayHonestWithCollapsedCalibration`, `permissionErrorNeedsExplicitRetryAndConfirmedRangesProduceScaledSemanticAxes`, and managed-child checks assert independently labelled axes/heels/graphs, missing shin, outside-details pressure at2x, explicit permission retry and actual raw/scaled connect. Background/route tests assert cleared readings/graph, frozen summary, no reconnect, and tab-exit retention. |
| `rehab_session_panel_test.dart` | `U/LiveSensorStateTest.explicitSignedSetupIsRequiredAndConfigurationUsesExactContract`, `heelCapturesStayEnabledWithoutRangesAxesOrShin`, delayed/disposed-config and retry tests assert range/signed-axis/mounting gates, heel independence, exclusion and invalidation. `D/LiveSensorScreenTest.fullLegacyFlowCommandsAndFrozenSummaryWithNarrowLargeText` asserts exact configure→unloaded→loaded→standing→movement→finish→start→end command order and frozen counts/cycle times at320dp/2x; `missingShinAllowsHeelCaptureAndPendingFailureCanRetry` asserts disabled motion but enabled capture and failed command retry. Interrupted background test asserts Start disabled/no resume. |
| `gait_analysis_test.dart` | `U/GaitReferencePayloadTest`, `U/NativeModelsTest.savedReferencesPreserveEveryWireField`, `gaitCompleteMetricsAndClassificationValidation`, and `U/GaitStateTest.forefootReferencesRequireUTCExactlyFivePositiveTimingsAndTenStridesPerFoot` assert forefoot/version/placement, UTC/exact five finite positive timing fields, >=10 each side, null/malformed/classification consistency. `D/ExerciseReferenceStoreDeviceTest` asserts ignored old heel reference retained until explicit forefoot replacement and failed replacement preservation. `U/GaitStateTest.disconnectFreezesSummaryAndOnlySuccessfulManualStartClearsIt` asserts final summary before live clearing/new-start reset. Retained Python gait tests assert consistent deviation lists and strict greater-than tolerance. |
| `gait_session_panel_test.dart` | `U/GaitStateTest` asserts exact forefoot/signed setup payload, independent captures/cancel invalidation, no automatic walk, finite positive distance/tolerance/no-baseline gates, load barrier, failed/cancelled old-baseline equality, exact reference comparison payload, explicit retry, duplicate start/stop/save exclusion and stale-config guards. `D/GaitScreenTest.realScreenManualCalibrationBaselineSaveAndComparisonCarryExactReference`, failed-load/replacement/pending-Back/classification tests assert real commands, SQLite baseline save, manual Stop, named deviation/Insufficient data, no automatic replacement, After Stop distance averages and forefoot4095 diagnostics. Offline320dp/2x and background/exit tests assert unavailable measurements, frozen summary/no resume and route cleanup. |

Reduced-motion behavior now uses ordinary Material controls/processor countdown;
the unused decorative shader has no native effect to replace. Original Flutter
screen sizes and golden pixels do not establish native visual parity. Native
320dp/2x text interaction checks and the added shell resize check remain compiled
coverage until execution on Android; API24/API36 runtime, screen reader, keyboard,
real Wi-Fi permissions and physical wearable acceptance remain explicit checks.

### Connected feature rows

`RehabApp` routes Home to `SessionHomeScreen`, Register to
`ExerciseReferenceScreen`, Sensors to `LiveSensorScreen`, Settings to
`SettingsScreen`, grouped children to `WorkoutSessionScreen`/`ThighSessionPanel`,
and Home gait to `GaitSessionScreen`. Saved detail/unfinished closure belongs to
`SessionHomeScreen`; workout pending results block navigation/selection/ending.
All use the real `WearableController` and `RehabStore` supplied by `MainActivity`.
There is no placeholder feature destination or production synthetic sensor source.

### Task 6 verification and cleanup exception

- Full native command: `android/gradlew.bat -p android :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --max-workers=2 '-Pkotlin.compiler.execution.strategy=in-process'` — BUILD SUCCESSFUL in 1m46s; 108 JVM tests, 0 failures/errors. Android tests compiled; debug APK at `android/app/build/outputs/apk/debug/app-debug.apk` (45,973,635 bytes). After the final first-launch Start/no-sample-percentage/gait-no-workout assertions were added, the affected `:app:compileDebugAndroidTestKotlin` check alone passed in17s. No production behavior changed after the full check.
- Lint: 0 errors, 17 warnings: AndroidGradlePluginVersion1, GradleDependency4, NewerVersionAvailable3, IconLauncherShape5, ObsoleteSdkInt1, UnusedAttribute1, UseKtx2. No baseline or warning suppression added. Inherited network/device-test API and Gradle deprecations remain; dependencies were not upgraded for cleanup.
- Retained Python: `py -3.11 -m unittest discover -s test/python -v` — 129 tests, OK. Firmware: `py -3.11 -m unittest discover -s test/firmware -v` — 1 test, OK, including compiled/executed host C++ assertions.
- Device probe: `adb devices` has no device; `emulator -list-avds` has no AVD. Connected tests, API24/API36 runtime, visual/accessibility and physical wearable acceptance were not run. README preserves hardware protocol, calibration and physical acceptance requirements.
- All tracked Flutter/Dart/platform/golden files retired through exact text-file patches and contained nonrecursive Git binary removals. Native font/launcher, brand source/license, firmware/Python/native suites, wrapper, identity/signing/schema/version and current native build outputs remain. Android local properties contain only `sdk.dir`; production source/build coupling scan has no Flutter imports/plugins/channels/SDK matches.
- Exception: recursive cleanup of ignored `.dart_tool/` and old root `build/` was automatically rejected twice with only "blocked by policy" supplied. These generated local caches remain ignored; they are not required or used by the native build. No alternate recursive filesystem deletion or policy bypass attempted. Empty untracked platform/resource directories may remain locally; no tracked Flutter application targets remain. This exception does not block native runtime or parity.
- Task 6 self-review covers owned cleanup/docs/assertion mapping. Task review and whole-migration independent review are the parent agent's next checkpoints; this note does not claim they are complete.

### Final review recovery correction

- Final review finding #1: legacy/gait configure requests no longer invalidate themselves when command bookkeeping republishes an unchanged interrupted processor state. Each form compares connection status, required channel availability, and processor state with its previous conditions; actual loss, setup edits, and disposal still reject delayed acknowledgements.
- `U/LiveSensorStateTest.oneConfigureRestoresMotionCalibrationAfterInterrupted`, `oneConfigureRestoresMotionCalibrationAfterNeedsCalibration`, and `U/GaitStateTest.oneConfigureRestoresCalibrationAfterInterruptedWithUsableLiveChannels` independently failed before the fix and passed afterward. Each asserts one configure command returning actual `setup`, confirmed configuration, and enabled calibration. Existing delayed-loss tests also cover requests beginning in interrupted recovery, including channel/connection loss while the processor is already interrupted.
- Focused RED: 23 JVM tests, 3 expected recovery failures. Focused GREEN: 23 tests, 0 failures/errors. Fresh full native command above: BUILD SUCCESSFUL in 58s; **111 JVM tests**, 0 failures/errors/skips; lint 0 errors and the same 17 warnings; debug APK assembled and Android tests compiled. This later run supersedes the earlier 108-test count without changing that historical evidence.
- Fresh retained checks after the native run: 129 Python tests, OK (13.254s); one firmware suite, OK (5.868s), including executed host C++ assertions. Python, firmware, native controller, storage/schema, package, SDK and dependency versions remain unchanged by this correction.
- No connected device or AVD is available; this correction adds host-executed state/controller regressions. Device UI/lifecycle/accessibility and physical wearable acceptance remain unexecuted. The parent performs one scoped re-review of this correction.
