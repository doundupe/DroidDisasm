# AsmBench 1.2.0

Adds the update flow: the app now notices a newer published release, shows its
notes, and installs it without leaving the workbench.

## New in this release

- **Update check.** On start (at most once every six hours) the app reads the
  project's public release feed. When a newer version is published, a dialog
  shows the release notes and offers *Download and install*, *Later*, and
  *Release page*.
- **Download and install.** The APK is fetched by the system download manager
  into the app's own folder, then handed to the platform package installer.
  Android asks once for permission to install from this source.
- **Controls on the start screen.** *Automatic update check: On/Off* and a
  *Check for updates* row for a manual check. When the installed build is the
  newest, a short message confirms it.
- **Readable notes.** Markdown headings, bullets, and inline code are flattened
  so the dialog text reads as plain prose.

## Permission change

1.2.0 adds `INTERNET`, used only for the release check against
`api.github.com`. The request carries no library data, no device identifiers,
and no usage information. Automatic checks can be switched off; with them off,
the app makes no network request unless *Check for updates* is tapped.

`REQUEST_INSTALL_PACKAGES` is declared so the downloaded APK can be passed to
the package installer.

## Requirements

- Android 8.0 (API 26) or newer.
- `arm64-v8a`, `armeabi-v7a`, or `x86_64`.

## Upgrading

Version code is 3. Installs over 1.0.0 and 1.1.0 signed with the same key.
Notes, bookmarks, and patches are kept.

## Known limitations

- Disassembly supports ARM64 and ARM32 only.
- Pseudocode is a heuristic reading of the instructions, not a decompiler.
- Encrypted `global-metadata.dat` is not supported.
- The update check needs a reachable `api.github.com`; on a network that blocks
  it, the manual check reports the failure and the app keeps working offline.

## Verification

SHA-256 of the release APK:

```
712be8a118af6884792f8484efbf7405b91c55613de8808c2677baa9714a6b82
```

Signed with the same dedicated release key as 1.0.0 and 1.1.0 (certificate
SHA-256 `4324cff9b86eb921829004a9b9af5c5617d2ab378dd3961e19d34e2388e4ae89`).
The APK is also attached to the release as `AsmBench-1.2.0.apk`.
