# AsmBench 1.3.1

Parity update for the IL2CPP workflow: filter the class list by assembly, dump
only what you need, read a runtime-style listing, and preview a GameGuardian
script before saving it. Also fixes document names shown for files opened from
the system picker.

## New in this release

- **Image filter.** The IL2CPP chip cycles through `All` and every assembly in
  the metadata, so `Assembly-CSharp.dll` types can be listed on their own.
- **API dump dialog.** **Export → IL2CPP API dump…** (or the **Dump…** chip)
  opens a panel with type/image/method counts, an assembly spinner, and a
  maximum-method field (0 = all). Two exports: C# listing (`.cs`) and a
  runtime-style listing (`.c`).
- **Runtime-style listing.** One line per method in the shape produced by
  runtime dumpers: `//0x1000 Game.Player::public void Update() { }`, with
  constructors printed as `Player()` and a `// no code` marker when metadata
  has no address.
- **Hook instance guard.** Generated hooks start with
  `if (instance == nullptr)` and return a type-appropriate default, so a hook
  called before the object exists does not read through a null pointer. The
  dialog now offers **Copy code**, **Copy signature**, **Show code**, and
  **Close**; Show code jumps to the method in the disassembly tab.
- **Hex window sizes.** The context-menu hex window offers 16, 32, 64, 128,
  256, and 512 bytes, with **Copy hex** for the current selection.
- **Script preview.** **Export → GameGuardian script (.lua)…** shows the
  generated Lua before writing it: **Copy code**, **Save .lua**, **Close**.
- **Document names.** Files opened from a provider now use the display name
  from `OpenableColumns`, so the title bar shows `benchtest.so` instead of an
  opaque `msf:1000000167` identifier.

## Under the hood

- Metadata gained a table-wide method count for the dump panel.
- The dump writer takes an optional assembly filter and method cap, and shares
  its header between the C# and runtime outputs.
- Native code patches are disassembled from the patched bytes for the Lua
  preview; data patches are written in 4/2/1-byte little-endian chunks.

## Requirements

- Android 8.0 (API 26) or newer.
- `arm64-v8a`, `armeabi-v7a`, or `x86_64`.
- GameGuardian, if you want to run the exported `.lua` script.

## Upgrading

Version code is 5. Installs over 1.0.0–1.3.0 signed with the same key. Notes,
bookmarks, attached metadata, and patches are kept.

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
cd087b8b801b8059844ec91bf499113ec4113bf236575fb166cced2a948cc334
```

Signed with the same dedicated release key as 1.0.0–1.3.0 (certificate
SHA-256 `4324cff9b86eb921829004a9b9af5c5617d2ab378dd3961e19d34e2388e4ae89`).
The APK is also attached to the release as `AsmBench-1.3.1.apk`.
