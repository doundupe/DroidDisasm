# AsmBench 1.1.0

Adds three analysis helpers on top of the 1.0.0 workbench. Still fully offline,
still no `INTERNET` permission, still no root.

## New in this release

- **C++ symbol demangling.** Function and import names written in the Itanium
  C++ ABI are shown in readable form, e.g.
  `std::__ndk1::basic_string<char, …>::append(char const*)`. Nested names,
  substitutions, templates, operators, constructors and destructors are
  handled. Names outside that grammar are shown unchanged.
- **Relocations tab.** Every entry from `.rel` and `.rela` sections: offset,
  relocation type, addend, target section, and the referenced symbol, with
  demangled names. Filter works like the other tabs.
- **Byte signature copy.** Edit → *Copy byte signature* builds a masked
  pattern for the current function. Opcode bytes stay literal; instructions
  whose encoding carries a PC-relative immediate (`b`, `bl`, `b.cond`,
  `cbz`/`cbnz`, `tbz`/`tbnz`, `adr`, `adrp`, literal loads, ARM32 `movw`/
  `movt`, Thumb 16-bit branches) become `??` so the pattern still matches
  after a rebuild at a different address.
- **File offset copy.** Edit → *Copy file offset* translates the selected
  virtual address to its position inside the file, ready to paste into a hex
  editor.
- **Info tab** now reports the relocation count.

## Requirements

- Android 8.0 (API 26) or newer.
- `arm64-v8a`, `armeabi-v7a`, or `x86_64`.

## Upgrading

Version code is 2, so 1.1.0 installs over 1.0.0 signed with the same key.
Notes, bookmarks, and patches are kept.

## Known limitations

- Disassembly supports ARM64 and ARM32 only.
- Pseudocode is a heuristic reading of the instructions, not a decompiler.
- Encrypted `global-metadata.dat` is not supported.
- The demangler covers the Itanium grammar Android toolchains emit; anything
  outside it is displayed as stored.
- English is the only shipped language in this release.

## Verification

SHA-256 of the release APK:

```
68a8dd7d907cd35a4ee2c7c34d362f6a25955ec5e529ecdc44c04c4de21fc8a8
```

Signed with the same dedicated release key as 1.0.0 (certificate SHA-256
`4324cff9b86eb921829004a9b9af5c5617d2ab378dd3961e19d34e2388e4ae89`).
The APK is also attached to the release as `AsmBench-1.1.0.apk`.
