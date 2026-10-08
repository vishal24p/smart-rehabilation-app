# Settings registration and readable typography

User approved this design on 2026-10-08: separate registration page under Settings, three main destinations, and a clearer heavier Android font.

## Navigation

- Main navigation contains Home, Sensors, Settings on both phone bottom bar and wide navigation rail.
- Settings has a clearly labelled Register exercise entry with a short explanation that it records healthy-leg exercise references.
- The entry opens the existing registration flow as a Settings child page. Hide root navigation while the child is open; a visible Back to Settings action and Android Back return to Settings, not Home.
- Preserve the Settings form and its connection owner across child entry/return. Disable entry while loading, saving, capturing, or a sensor command is pending.
- Child Back and visible return share existing reference loading/save/command guards. Cancel residual recording before returning; a failed cancellation retains the page and an actionable retry error. Returning does not save a preview automatically or replace a saved reference.
- Preserve exercise choices, recording/zeroing/finish/preview/save behavior, existing workout inline registration, real sensor commands, Python processing, and stored data.
- Child entry/return begins at the top. Resizing between rail and bottom layouts retains the current child and reference progress. One outer scrolling/insets owner keeps actions reachable with large text and keyboard.

## Typography

- Replace global bundled Manrope usage with Android system sans-serif, without adding a dependency or downloading fonts.
- Use medium body/label weights and semibold titles/headings throughout the Material theme. Keep existing accessible text sizes and dark high-contrast palette.
- Apply the change centrally so Home, Settings, Sensors, workouts, registration, and gait use the same readable typography.

## Verification and delivery

- Update native navigation assertions for three root destinations, Settings entry, child Back, resize retention, and pending/failed-cancellation barriers. Preserve existing workout/gait/Sensors route tests.
- Verify typography family/weights through a focused theme assertion and device inspection where available.
- Run affected native checks, lint and APK build; run relevant connected tests on the authorized USB Motorola if still available, preserving existing app data. Do not execute storage/device suites that wipe records to obtain a pass.
- Build a new debug APK. Installation is a separate action unless the user requests updating the phone.

Keep edits focused in existing shell, Settings/reference components, theme, relevant tests and active navigation/design documentation. No new navigation framework or processing changes.
