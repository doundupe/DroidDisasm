# DroidDisasm 1.0.0

Initial release of **DroidDisasm** — an on-device workbench for Android native libraries.

## Features

- **Disassembly** — ARM64 and ARM32 through a vendored Capstone 5.0.9 build.
- **Functions & Xrefs** — symbols plus prologue scanning for stripped images, Itanium C++ demangling, and caller/callee cross-references.
- **Control-flow & Call Graphs** — interactive pan-and-zoom graphs.
- **Relocations & Signatures** — `.rel`/`.rela` browser and masked byte signatures.
- **Pseudocode & Hex View** — readable instruction reconstruction, hex/ASCII viewer, and hex window around patched addresses.
- **IL2CPP** — class/field/method inspection, assembly filter, dump dialog, C# listing, and C++ hook skeleton generator.
- **Patching & Package Rebuild** — NOP, branch invert/always, return values, raw bytes, undo, patched `.so` export, GameGuardian `.lua` script export, and APK rebuild with v2 signing.
- **Python Console** — embedded Python scripting via `import droiddisasm as dd`.
- **In-app Updates** — optional check against the public release feed.

## Package

- Application ID: `dev.droiddisasm`
- Version code: `1`
- Version name: `1.0.0`
