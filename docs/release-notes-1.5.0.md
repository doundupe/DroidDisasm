# AsmBench 1.5.0

The workbench got a new coat: a dark, high-contrast interface built around the
things this app does most — open a file, pick a library, read the listing, and
act on a line without hunting through a horizontal menu.

## New in this release

- **New colour system.** Deep navy surfaces, one signal-green accent, a three
  step text ramp, and syntax colours retuned to the same family. Status bar and
  navigation bar follow the theme.
- **Start screen.** The wordmark, an offline/no-root/MIT badge row, a primary
  "Open a file" card, secondary cards for installed apps, metadata, and Python,
  then settings and recents as full-width cards. Each card is a single 52–76 dp
  target with a ripple.
- **Fixed toolbar.** Back, the current file name, and an overflow button stay
  in place. Every library action — open, apps, go to, edit, references, graph,
  pseudocode, Python, search, export, help — is listed in one sheet instead of
  a menu strip that had to be swiped twice.
- **Search row.** The filter field and its go/step/all buttons now share a
  52 dp row, with chips below in a single scroll line. Chip selection is a
  green outline instead of a flat fill.
- **Output panel.** A labelled header with a real collapse state, monospace
  body text, and a clear expand/collapse label.
- **Busy overlay.** Long loads show a dimmed screen, a green spinner, and a
  "Working…" label, so the app no longer looks idle while it parses.
- **App picker.** Matching header, search inset, section label that switches
  between PACKAGES and LIBRARIES, larger rows, and ellipsised package names.
- **Dialogs.** Dark dialog surface, monospace green buttons with 44 dp targets,
  and readable list items.
- **Launcher icon.** The bench mark now uses the accent green.

## Accessibility and touch

- Every interactive element is at least 44–48 dp tall.
- Text contrast is at least 4.5:1 for body copy; muted text is reserved for
  hints and metadata.
- Buttons keep a visible ripple; icons have content descriptions.
- The output body is selectable; the listing keeps the existing long-press
  actions.

## Behaviour

- No feature was removed. All previous tabs, exports, patch actions, the
  metadata attach flow, scripting, updates, and the APK rebuild/sign/install
  path are unchanged.
- Version code 7, version name 1.5.0.
