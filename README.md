# DroidDisasm

**Offline Android Native Library Disassembler, ELF Workbench & IL2CPP Explorer (No Root)**

[![Release](https://img.shields.io/github/v/release/mdtawhidislamtg/DroidDisasm?style=flat-square&color=2ea043)](https://github.com/mdtawhidislamtg/DroidDisasm/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-3ddc84?style=flat-square)](https://developer.android.com/about/versions/oreo)
[![Architecture](https://img.shields.io/badge/Arch-ARM64%20%7C%20ARM32-orange.svg?style=flat-square)](#features)
[![Capstone](https://img.shields.io/badge/Capstone-5.0.9-lightgrey.svg?style=flat-square)](app/src/main/cpp/capstone/LICENSE.TXT)

**DroidDisasm** is an on-device reverse-engineering workbench for Android native libraries (`.so` / ELF32 & ELF64) and APKs. It disassembles ARM64 and ARM32 machine code, builds control-flow and call graphs, resolves Unity IL2CPP metadata, applies binary patches, rebuilds and re-signs APKs, and compares builds — all offline on your phone with **no root, no desktop PC, and no account**.

---

## Screenshots

![DroidDisasm start screen](docs/home.png)

![DroidDisasm ARM64/ARM32 disassembly view](docs/screenshot.png)

![Function list with demangled C++ names](docs/functions.png)

![ELF relocation browser](docs/relocations.png)

![In-app update dialog with release notes](docs/update.png)

![C++ hook skeleton generator for an IL2CPP method](docs/hook.png)

![Hex window around a patched address](docs/hex.png)

---

## Features

- **ARM64 & ARM32 Disassembly** — Powered by a vendored Capstone 5.0.9 engine for fast, offline native code analysis.
- **Function Recovery & C++ Demangling** — Parses ELF symbol tables plus prologue scanning for stripped `.so` binaries, with Itanium C++ name demangling.
- **Relocations & Cross-References (Xrefs)** — Browse `.rel`/`.rela` entries with type, addend, target section, and resolved symbols; trace callers and callees for any function.
- **Masked Byte Signatures** — Generate copyable byte patterns for functions where PC-relative immediates are masked as `??` to survive link-address changes.
- **Pseudocode & Interactive Graphs** — Heuristic pseudocode reconstruction alongside pan-and-zoom control-flow graphs (CFG) and call graphs.
- **Hex View & Binary Diff** — Inspect raw bytes and ASCII, jump directly to any address, and compare two library builds or installed APKs.
- **Strings, Imports & Wildcard Search** — Scan and filter strings/imports, follow references, and search names, disassembly text, or `??` wildcard byte patterns.
- **Unity IL2CPP Explorer & Hook Generator** — Inspect classes, field offsets, and method addresses from `global-metadata.dat`, filter by assembly, dump C# / runtime-style listings, and generate C++ hook skeletons.
- **Binary Patching & Hex Window** — Apply NOP, branch invert/always, return `true`/`false`/`int`/`float`, or raw byte patches with undo support, and inspect 16–512 bytes around any patched address.
- **APK Rebuild & v2 Re-Signing** — Export patched `.so` files, GameGuardian `.lua` scripts (with preview), `.lst`/`.c`/`.cs`/`.info` listings, or a rebuilt, page-aligned, APK Signature Scheme v2 re-signed APK ready to install.
- **Embedded Python Scripting Console** — Automate analysis and patching directly on-device via `import droiddisasm as dd`.
- **Persistent Notes** — Bookmarks, comments, renamed functions, and patches are saved per library across cold starts.
- **Optional Update Check** — The only `INTERNET` permission usage is an optional check against the public GitHub Releases feed (every 6 hours at most, toggleable from the start screen).

DroidDisasm never injects input, attaches to another process, draws over other apps, or requires root. See [docs/runtime-features.md](docs/runtime-features.md) for how the runtime-style tools work purely on files.

---

## Requirements

- JDK 17 or newer
- Android SDK 37 (compile/target), `minSdk` 26 (Android 8.0+)
- Android NDK `29.0.14206865`
- CMake `3.22.1`
- Python 3.10 on `PATH` for Chaquopy's host-side build step

---

## Build from Source

```bash
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

If your Python 3.10 binary is not named `python`/`python3` on `PATH`:

```bash
./gradlew assembleDebug -PbuildPython=/absolute/path/to/python3.10
```

### Release Build

Copy `keystore.properties.example` to `keystore.properties`, fill in your own keystore values, then run:

```bash
./gradlew assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`. `keystore.properties` and `release/*.jks` are gitignored. Back up your keystore and passwords — Android will not install an update signed with a different key.

---

## Python Scripting API

Open a library, then launch **Python** from the menu or the start screen:

```python
import droiddisasm as dd

print(dd.name(), dd.arch())
print("functions:", len(dd.functions()))

for f in dd.functions()[:10]:
    print("%08X  %6d  %s" % (f.address, f.size, f.name))

dd.help()
```

The API exposes library metadata, functions, strings, disassembly, pseudocode, xrefs, byte search, reading and patching bytes, renaming, comments, bookmarks, and undo. Scripts can be opened and saved as `.py` files through the system file picker.

---

## Project Layout

```text
app/src/main/java/dev/droiddisasm/
  analysis/   ELF-backed library model, disassembly, pseudocode, patches
  core/       JNI bridge to Capstone
  elf/        ELF32/ELF64 parser
  export/     C# API listing, C++ hook skeleton, GameGuardian Lua
  il2cpp/     metadata and registration tables
  pkg/        ZIP repack, v2 signing, package rebuild
  script/     Java surface for the Python module
  ui/         listing adapter, graph view, navigation band, theme helpers
  update/     optional GitHub release checker & APK installer
app/src/main/cpp/
  capstone/   vendored Capstone 5.0.9
  droiddisasm_jni.c
app/src/main/python/
  droiddisasm.py scripting API
  asmrun.py   script runner with stop support
app/src/main/assets/scripts/  example scripts
```

---

## Limitations

- Disassembly supports **ARM64** and **ARM32** only.
- Pseudocode is a heuristic reading of the instructions, not a full decompiler.
- Encrypted `global-metadata.dat` files are rejected.
- The C++ demangler covers the Itanium grammar emitted by Android toolchains; names outside that subset are displayed verbatim from the symbol table.
- IL2CPP address resolution is tested against a synthetic ELF + metadata pair matching Unity's struct layout; no real Unity title is bundled.
- Hook output is a skeleton; the hook kit (`DobbyHook`, `getAbsoluteAddress`) comes from your own project.
- The exported GameGuardian Lua script assumes one loaded module matches the library name.
- Rebuilt packages carry a v2 signature only (matching Android 8.0+). The signing key is generated on-device and is not exportable.
- English is the only shipped language in this release. Translations can be added under `app/src/main/res/values-xx/strings.xml` and registered in `MainActivity` (`LANGUAGES` and `LANGUAGE_NAMES`).

---

## License

MIT for the project's original code and resources; see [LICENSE](LICENSE).
Third-party components and their licenses are listed in [NOTICE](NOTICE).

DroidDisasm is an independent project. It is not affiliated with, endorsed by, or sponsored by any commercial disassembler vendor.
