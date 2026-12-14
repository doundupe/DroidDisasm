# AsmBench 1.3.0

Adds the export and inspection tools that turn a loaded library into something
you can use elsewhere: an IL2CPP API listing, C++ hook skeletons, a hex window,
and a GameGuardian patch script.

## New in this release

- **IL2CPP API dump.** The IL2CPP tab lists every class in the metadata with
  field offsets and method RVAs. **Export → Save .cs** writes the full listing
  as C#, grouped by assembly and namespace. Constructors are printed as
  `ClassName()`.
- **C++ hook generator.** Tap a method row to open a dialog with a complete
  hook skeleton: metadata-derived types, instance parameter, parameter names,
  typedef, original pointer, detour body, and a Dobby hook call with the
  library RVA. Copy the code or just the signature.
- **Hex window.** *Hex window (128 bytes)* in the context menu opens a quick
  modal around any address and highlights words changed by a patch.
- **GameGuardian script export.** **Export → Save .lua** writes the current
  patch list as a Lua script. Executable patches use rasm lines (`~A8` on
  ARM64, `~A4` on ARM32); data patches use little-endian values. Range lookup
  uses the 1-based `gg.getRangesList` index.
- **Metadata attach from the tab.** An empty IL2CPP tab now offers to open
  `global-metadata.dat` directly instead of sending you back to the start
  screen.
- **Layout fixes.** The hex modal uses a smaller monospace size so eight-byte
  rows fit; the C++ hook identifier for `.ctor` is `m_ctor` instead of a bare
  underscore.

## Under the hood

- Metadata methods now carry static flags, parameter types, and parameter
  names, which the hook generator and C# listing use.
- The patch list records before/after bytes per address; the hex window and the
  Lua export both read from that record.

## Requirements

- Android 8.0 (API 26) or newer.
- `arm64-v8a`, `armeabi-v7a`, or `x86_64`.
- GameGuardian, if you want to run the exported `.lua` script.

## Upgrading

Version code is 4. Installs over 1.0.0, 1.1.0, and 1.2.0 signed with the same
key. Notes, bookmarks, attached metadata, and patches are kept.

## Known limitations

- Disassembly supports ARM64 and ARM32 only.
- Pseudocode is a heuristic reading of the instructions, not a decompiler.
- Encrypted `global-metadata.dat` is not supported.
- Hook output is a skeleton: the body has to be filled in, and the hook kit
  (`DobbyHook`, `getAbsoluteAddress`) is supplied by your project.
- The Lua script assumes the library name is unique among loaded modules.
- IL2CPP paths are tested with a synthetic ELF + metadata pair; no game binary
  is bundled.

## Verification

SHA-256 of the release APK:

```
d843cbda0037e297bb357ef7d2ce15ecbe9b3e6281c7f9f037b28bac968d1c68
```

Signed with the same dedicated release key as 1.0.0–1.2.0 (certificate
SHA-256 `4324cff9b86eb921829004a9b9af5c5617d2ab378dd3961e19d34e2388e4ae89`).
The APK is also attached to the release as `AsmBench-1.3.0.apk`.
