# Settings Registration and Typography Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move exercise registration beneath Settings and improve readability with heavier Android sans-serif typography.

**Architecture:** Keep the existing Compose shell and one outer scroll. Settings owns its registration child and retains its form/lifecycle owner; notify the shell when the child is open. Reuse reference form/content and cancellation barriers. Replace typography centrally.

**Tech Stack:** Existing Kotlin, Compose Material 3, Android sans-serif, native SQLite/transport/Python; no added dependencies.

**Approved spec:** `docs/superpowers/specs/2026-10-08-settings-register-typography-design.md`.

## Global Constraints

- Main destinations are Home, Sensors, Settings on phone and wide layouts.
- Register exercise is a separate Settings child; hide main navigation while open and return to Settings with visible/system Back.
- Preserve existing reference commands, saved data, Python processing and workout inline registration.
- Preserve Settings state and one connection lifecycle owner across child transitions. Entry is disabled during Settings load/save/capture or pending command.
- Loading, saving, returning or pending commands block child return. Failed residual recording cancellation stays on the child with an actionable error.
- Use Android system sans-serif, medium body/labels, semibold titles/headings; retain sizes, palette and accessibility/insets.
- Reuse the approved migration worktree/branch. User already requests subagent execution; use that preference without another execution-choice prompt.

## Task 1: Integrate Settings child navigation and readable typography

**Files:** Modify `android/app/src/main/kotlin/com/example/rehab_monitor/ui/RehabApp.kt`, `SettingsScreen.kt`, `RehabTheme.kt`; reuse unchanged `ExerciseReferenceScreen.kt` and `ThighSessionPanel.kt` helpers. Update `android/app/src/androidTest/java/com/example/rehab_monitor/NativeAppTest.kt`, `ReferenceSettingsScreenTest.kt` where shared shell expectations require it, and focused navigation/theme assertions in existing relevant suites. Update active `README.md`, `PRODUCT.md`, `DESIGN.md` references to four tabs/Manrope. Keep the bundled font/license source unless removing it is necessary; no unrelated asset cleanup.

**Interfaces:** SettingsScreen gains optional `onRegistrationChanged: (Boolean) -> Unit = {}` and `onRouteChanged: () -> Unit = {}`. Shell observes the first to hide navigation/root Back/header, and uses the second to reset its scroll on actual child entry/return. Retain required `(connection: WearableController, store: RehabStore)` callers. Settings form is remembered outside the child branch. Child uses existing `ReferenceScreenState`, `ReferenceContent`, and `InlineReferenceReturnState`; no new router or generic controller.

- [ ] Add focused native assertions before implementation for three destinations, Settings entry, no standalone Register tab, child return and retained Settings form. Replace existing four-destination/standalone-registration resize assertions.

  ```kotlin
  for (label in listOf("Home", "Sensors", "Settings")) {
      compose.onNode(hasText(label) and isSelectable()).assertExists()
  }
  compose.onNode(hasText("Register") and isSelectable()).assertDoesNotExist()
  compose.onNode(hasText("Settings") and isSelectable()).performClick()
  compose.onNodeWithText("Register exercise").performScrollTo().performClick()
  compose.onNodeWithText("Back to Settings").assertExists()
  compose.onNode(hasText("Home") and isSelectable()).assertDoesNotExist()
  ```

  Extend the existing controlled native connection/save seams to check pending begin/finish/save, failed cancel and retry, successful return, and active child retention across wide/phone resize without extra begin/disconnect. Use isolated UUID test databases, never clear the installed app's database.

- [ ] Capture a focused RED where executable; distinguish missing API/compile RED from behavior and device tests not executed. Keep existing JVM cancellation guard coverage meaningful. Read-only device inventory does not authorize replacing the user's installed APK; connected execution which requires installing the changed app is deferred until the user requests that update.

- [ ] Implement minimal shell changes and Settings child composition.

  ```kotlin
  val labels = listOf("Home", "Sensors", "Settings")
  val icons = listOf(Icons.Default.Home, Icons.Default.Info, Icons.Default.Settings)
  // Settings: remember its form and RouteConnectionEffect outside the child branch.
  // Child: remember/load ReferenceScreenState once; reuse ReferenceContent.
  // Back and visible return invoke the same InlineReferenceReturnState.leave guard.
  ```

  Update destination indices, main navigation visibility/selection and root Back guard together. Keep SaveableStateProvider route stable for Settings while resizing. Entry/return resets outer scroll without resetting for sensor/form updates. Closing a failed cancellation must not occur; returning does not implicitly save a preview. Do not modify standalone/workout reference defaults.

- [ ] Replace the central family and weights, without changing text sizes or adding dependencies.

  ```kotlin
  val family = FontFamily.SansSerif
  val body = defaults.bodyLarge.copy(fontFamily = family, fontWeight = FontWeight.Medium)
  val heading = defaults.headlineMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold)
  ```

  Apply equivalent family/weights to all Typography roles. Add a focused Compose assertion using MaterialTheme.typography (body Medium, heading SemiBold, SansSerif) to verify the shipped theme, rather than testing duplicated constants.

- [ ] Update affected shell tests and active docs; preserve unrelated workout/gait/Sensors behavior. Check callers with `rg` before changing any API. Avoid nested route scrolling.
- [ ] Run `android/gradlew.bat -p android :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --max-workers=2 '-Pkotlin.compiler.execution.strategy=in-process'`. Report actual warnings, build/test evidence, and connected/visual coverage not executed. No Python/firmware changes means those suites need no new run.
- [ ] Run `git diff --check`, self-review scoped changes, commit owned files, write the implementation report. Review the integration once; fix concrete findings and scope re-review. Deliver the new debug APK path. Do not install the updated APK without a user request.

## Plan self-review

One integration task covers the approved navigation, state/cleanup barriers, typography, docs and validation. Optional callbacks preserve existing callers; all reference/cancellation helpers already exist. No schema, processing, library or permission changes. The user has approved the written design and selected subagent execution in project instructions.
