---
name: Rehab monitor
description: Calm white native Android exercise, sensor and gait screens.
colors:
  white: "#FFFFFF"
  ink: "#252B29"
  muted: "#656C68"
  border: "#E8EBE8"
  sage: "#47664F"
  pale-sage: "#EAF1EB"
typography:
  family: Android system sans-serif
  body-label-weight: medium
  title-heading-weight: semibold
  scale: Material 3
layout:
  maximum-content-width: 480dp
  content-padding: 24dp
  section-spacing: 16dp
  wide-navigation-breakpoint: 600dp
---

# Design system: Rehab monitor

## Appearance

`ui/RehabTheme.kt` supplies a fixed light Material 3 palette, white backgrounds
and surfaces, ink text, muted secondary text, sage primary actions and pale-sage
selected containers. Borders use the light neutral line color. Theme remains
white under Android dark-mode settings. Sensor/results content uses real data
or an em dash/reason for unavailable values.

## Typography and assets

Android system sans-serif applies to all Material typography roles: medium body/labels
and semibold titles/headings. Existing Material sizes and Android font scaling remain.
Use those roles rather than hard-coded text sizes. Bundled Manrope and its source/license
remain as unused assets in `android/app/src/main/res/font/` and `assets/fonts/`.
SDK Material icons label Home, Sensors and Settings; Android mipmap
resources supply the launcher icon.

`assets/brand/rehab-mark.svg` remains the original single-color vector source
(open movement path, stride and sensor dot). The current native shell uses
destination text; no header SVG rendering or animated mark is implemented.

## Layout and controls

`ui/RehabApp.kt` owns one vertical content scroll, constrained to 480dp, with 24dp
padding and 16dp section spacing. It consumes safe drawing insets and provides
keyboard padding. Phones use Material bottom navigation; widths at least 600dp
use a navigation rail. Settings opens Register exercise as a child and retains its
form and connection owner. Workout, gait, registration and saved-detail routes hide shell navigation
while their own Back/save barriers apply. Actual child/detail entry resets scroll.

Material buttons, outlined fields, dropdowns and checkboxes carry native semantics
and touch targets. Main recording/connection controls use at least 52dp height.
Keep actions reachable by scrolling at large text. Home uses a labelled calendar
with selected day actions and a native date chooser when narrow/large-text layout
cannot support the grid. Sensor details/setup start collapsed; heel comparison
remains outside diagnostics. Canvas ADC graphs use bounded real history and
explicit accessible descriptions, breaking missing-channel segments.

## Feedback and accessibility

Pending actions disable incompatible controls. Visible status/error text uses
polite live regions; values include units and unavailable descriptions. Countdowns
follow processor progress, not a presentation timer. Frozen summaries stay distinct
from live readings, and successful saves precede route continuation.

Use flat white surfaces, quiet borders and sage selection. The old unused grain
shader and Flutter golden images have no native decorative counterpart. No new
shadow, animation or gradient treatment is required.

Native Compose assertions cover selected narrow/2x text layouts, navigation,
labels, disabled controls and lifecycle actions, but device execution and visual
review remain necessary. No native screenshot or screen-reader review is claimed
from Android-test compilation alone.
