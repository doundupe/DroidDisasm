# DroidDisasm 1.6.0

AsmBench is now **DroidDisasm**. Same workbench, same offline, no-root
workflow — a name that says what the app does.

## New in this release

- **New name and wordmark.** The launcher label, start screen, dialogs,
  update messages, exports, and documentation all read DroidDisasm.
- **New launcher icon.** The angular A is replaced by a D in the same dark
  navy and signal-green bench mark.
- **Python module renamed.** New scripts can use
  `import droiddisasm as dd`. The old `import asmbench` path still works as a
  compatibility alias, so existing scripts keep running.
- **Refreshed screenshots.** The README now shows the current interface:
  home, disassembly, functions, relocations, update dialog, hook skeleton,
  and hex window.

## Compatibility

- Package id stays `dev.asmbench`, so this build installs over 1.5.0 and the
  in-app update path keeps working.
- Libraries, history, settings, patches, notes, and saved scripts survive the
  update.
- Version code 8, version name 1.6.0.

## Checks

- Release APK verified with APK Signature Scheme v2.
- APK rebuild, re-sign, and install flows re-tested on Android with the new
  branding.
