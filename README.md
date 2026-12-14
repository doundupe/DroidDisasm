# DroidDisasm

DroidDisasm (formerly AsmBench) is an on-device workbench for Android native
libraries. It disassembles ARM64 and ARM32 code, builds function graphs, reads
IL2CPP metadata, applies byte patches, and compares two builds of the same
library. No root, no desktop, no account.

![DroidDisasm start screen](docs/home.png)

![DroidDisasm disassembly view](docs/screenshot.png)

![Function list with demangled C++ names](docs/functions.png)

![Relocation browser](docs/relocations.png)

![Update dialog with release notes](docs/update.png)

![C++ hook skeleton for an IL2CPP method](docs/hook.png)

![Hex window around a patched address](docs/hex.png)

## Features

- **Disassembly** — ARM64 and ARM32 through a vendored Capstone 5.0.9 build.
- **Functions** — symbols plus prologue scanning for stripped images, with
  Itanium C++ names demangled for display.
- **Relocations** — `.rel`/`.rela` entries with type, addend, target section,
  and the symbol each slot points at.
- **Byte signatures** — copy a masked pattern for the current function; bytes
  that carry a PC-relative immediate become `??` so the pattern survives a
  different link address.
- **Pseudocode** — a readable reconstruction of common instruction patterns.
- **Graph** — control-flow graph (flow) and call graph (calls), pan and zoom.
- **Hex view** — bytes, ASCII, and direct address navigation.
- **Strings and imports** — scan, filter, and follow references.
- **Xrefs** — who calls a function and what it calls.
- **Search** — names, code text, strings, and byte patterns with `??` wildcards.
- **IL2CPP** — classes, field offsets, method addresses, an assembly filter, a
  dump dialog with an optional method cap, a C# listing, a runtime-style
  listing, and a C++ hook skeleton for any method. Metadata can be attached
  from the start screen or from an empty IL2CPP tab.
- **Patching** — NOP, branch invert/always, return true/false/int/float, raw
  bytes, undo, and export of the patched `.so`.
- **Hex window** — 16 to 512 bytes around any address, with patched words
  highlighted next to the original bytes.
- **Notes** — bookmarks, comments, renamed functions, and patches persist per
  library and survive a cold start.
- **Interface** — a fixed toolbar with one action sheet, a dark navy palette
  with a single green accent, card-style start screen, 48 dp touch targets, and
  a dimmed busy overlay for long loads.
- **Diff** — compare the open library with an older file or installed app.
- **Export** — `.lst`, `.c`, `.cs`, `.info`, comparison text, a patched `.so`,
  and a GameGuardian `.lua` patch script shown in a preview before saving.
- **Package rebuild** — save a rebuilt APK with the patched library inside.
  Untouched entries keep their compressed bytes, native libraries are stored
  page-aligned, `resources.arsc` stays stored and aligned, stale first-generation
  signature files are dropped, and the package is re-signed (v2) with a key
  generated on this device. The export offers to install the result when done.
- **Copy helpers** — address, listing line, byte signature, and file offset.
- **Updates** — the start screen offers a newer published release with its
  notes, downloads the APK, and hands it to the system installer. Checks run at
  most every six hours and can be turned off.
- **Python console** — run scripts against the open library with a small API.

The app asks for `INTERNET` for one thing only: reading the public release feed
to offer a newer version. That request sends nothing about the library or the
device. Everything else happens locally, and automatic checks can be switched
off from the start screen.

The app does not inject input, attach to another process, draw over other apps,
or require root. See [docs/runtime-features.md](docs/runtime-features.md) for
how the runtime-style tools (API dump, hook generator, hex window, patch
script) work on files.

## Requirements

- JDK 17 or newer
- Android SDK 37 (compile/target), minSdk 26
- Android NDK `29.0.14206865`
- CMake `3.22.1`
- Python 3.10 on `PATH` for Chaquopy's host-side build step

## Build

```bash
./gradlew assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

If your Python 3.10 is not named `python`/`python3` on `PATH`, point the build
at it:

```bash
./gradlew assembleDebug -PbuildPython=/absolute/path/to/python3.10
```

### Release build

Copy `keystore.properties.example` to `keystore.properties`, fill in your own
keystore values, then:

```bash
./gradlew assembleRelease
```

The signed APK lands in `app/build/outputs/apk/release/app-release.apk`.
`keystore.properties` and `release/*.jks` are gitignored. Back up your keystore
and passwords: Android will not install an update signed with a different key.

## Python API

Open a library, then open **Python** from the menu or the start page.

```python
import droiddisasm as dd

print(dd.name(), dd.arch())
print("functions:", len(dd.functions()))

for f in dd.functions()[:10]:
    print("%08X  %6d  %s" % (f.address, f.size, f.name))

dd.help()
```

The API covers library metadata, functions, strings, disassembly, pseudocode,
xrefs, byte search, reading and patching bytes, renaming, comments,
bookmarks, and undo. Scripts are local files; the editor can open and save
`.py` files through the system file picker.

## Project layout

```
app/src/main/java/dev/asmbench/
  analysis/   ELF-backed library model, disassembly, pseudocode, patches
  core/       JNI bridge to Capstone
  elf/        ELF32/ELF64 parser
  export/     C# API listing, C++ hook skeleton, GameGuardian Lua
  il2cpp/     metadata and registration tables
  pkg/        ZIP repack, v2 signing, package rebuild
  script/     Java surface for the Python module
  ui/         listing adapter, graph view, navigation band, theme helpers
app/src/main/cpp/
  capstone/   vendored Capstone 5.0.9
  asmbench_jni.c
app/src/main/python/
  droiddisasm.py scripting API
  asmbench.py compatibility alias
  asmrun.py   script runner with stop support
app/src/main/assets/scripts/  example scripts
```

## Limitations

- Disassembly supports ARM64 and ARM32 only.
- Pseudocode is a heuristic reading of the instructions, not a decompiler.
- Encrypted `global-metadata.dat` files are rejected.
- The C++ demangler covers the Itanium grammar Android toolchains emit; names
  outside that subset are shown exactly as stored in the symbol table.
- IL2CPP address resolution is tested against a synthetic ELF + metadata pair
  that follows Unity's struct layout; a real Unity title is not bundled.
- Hook output is a skeleton. The hook kit (`DobbyHook`, `getAbsoluteAddress`)
  comes from your own project.
- The exported Lua script assumes one loaded module matches the library name.
- Rebuilt packages carry a v2 signature only, which matches the app's Android
  8.0 floor. The signing key is generated on the device and is not exportable;
  a package rebuilt on another install has a different identity.
- English is the only shipped language in this release. New translations can
  be added under `app/src/main/res/values-xx/strings.xml` and registered in
  `MainActivity` (`LANGUAGES` and `LANGUAGE_NAMES`).

## License

MIT for the project's original code and resources; see `LICENSE`.
Third-party components and their licenses are listed in `NOTICE`.

DroidDisasm is an independent project and is not affiliated with, endorsed by, or
sponsored by any commercial disassembler vendor.
