# AsmBench 1.0.0

First public release.

## Highlights

- Offline ARM64 / ARM32 disassembly with Capstone 5.0.9.
- Functions, pseudocode, control-flow and call graphs, hex view, strings,
  imports, segments, and cross-references.
- IL2CPP class browser with field offsets, method addresses, and a C# listing.
- Patch engine with undo and patched `.so` export.
- Notes and patches persist per library across restarts.
- Diff against an older file or an installed app.
- Python scripting console with a documented API and example scripts.

## Requirements

- Android 8.0 (API 26) or newer.
- `arm64-v8a`, `armeabi-v7a`, or `x86_64`.

## Known limitations

- Encrypted `global-metadata.dat` is not supported.
- Pseudocode is heuristic.
- English is the only shipped language in this release.

## Verification

SHA-256 of the release APK:

```
f580442e8813f6edec6f38a1b44d21e2cab91c85f04698d85dc849446e4da7e8
```

Signed with a dedicated release key (certificate SHA-256
`4324cff9b86eb921829004a9b9af5c5617d2ab378dd3961e19d34e2388e4ae89`).
The APK is also attached to the release as `AsmBench-1.0.0.apk`.
