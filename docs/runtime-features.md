# Runtime-style features, offline

AsmBench works on files. It opens an ELF or an installed APK, parses it, and
shows what is inside. Several features normally found in runtime tools still
make sense here; this page maps each one to the way AsmBench implements it.

Everything below runs on the device, without root, without a second app, and
without modifying a running process.

## 1. IL2CPP API dump

The **IL2CPP** tab reads `global-metadata.dat` (v24–v31) and pairs it with the
ELF symbol table to resolve method addresses.

- Attach metadata with **Open metadata** in the start screen, or tap the empty
  IL2CPP tab row.
- Classes are grouped by namespace and assembly.
- Each class shows field offsets and method RVAs.
- **Export → Save .cs (IL2CPP C# listing)** writes the whole dump as C#:
  namespaces, classes, fields with offsets, and method signatures. Constructors
  are printed as `ClassName()` and static constructors as `static ClassName()`.

The dump is generated from metadata, so it names every type in the file even
when code is stripped of symbols.

## 2. C++ hook generator

Tap any method row in the IL2CPP tab to open **C++ hook**.

- The dialog renders a complete skeleton for that method: return type, instance
  parameter for non-static methods, declared parameters, a `using` typedef, an
  `old_` pointer, the detour function, and a `DobbyHook` call with the library
  RVA.
- **Copy code** puts the whole skeleton on the clipboard; **Copy signature**
  gives just the metadata signature.
- Types are mapped from metadata to fixed-width C++ types (`int32_t`,
  `uint32_t`, `Il2CppString *`, `Il2CppArray *`, and so on).

Offsets are library RVAs, not absolute addresses. A hook kit resolves them
after the library is mapped, which is why the generated line calls
`getAbsoluteAddress("<library>", <rva>)`.

## 3. Hex viewer

Two ways to look at bytes:

- **HEX VIEW** tab: the whole library, 8 bytes per row, with address and ASCII
  columns, address navigation, and single-step cursor movement.
- **Hex window (128 bytes)** in the row context menu: a quick modal around any
  address. Words changed by a patch are highlighted next to the original bytes,
  so a patch is visible without leaving the disassembly.

## 4. GameGuardian patch script

**Export → Save .lua (GameGuardian patches)** turns the current patch list into
a Lua script.

- The target name is the library file name, e.g. `libil2cpp.so`.
- Ranges are merged PT_LOAD segments, in the same order GameGuardian reports
  them; the script indexes `gg.getRangesList(target)[n].start` with that 1-based
  number.
- Patches in executable ranges are emitted as rasm lines (`~A8` on ARM64,
  `~A4` on ARM32) disassembled from the patched bytes.
- Patches in data ranges are emitted as little-endian numeric values.
- If the library is not loaded, the script shows a toast and returns.

GameGuardian is a separate app. AsmBench does not talk to it; it only writes a
text script that you run there.

## 5. Live keyboard input

The filter fields are native `EditText` widgets and update the listing on each
keystroke, with no confirmation dialog: class filter, function filter, string
filter, byte-pattern search, and the jump box. On-screen and hardware keyboards
both work through the normal Android input path.

There is no injected input layer, because AsmBench is not attached to another
process.

## 6. No background touch

AsmBench never draws over another app and never sends input to one.

- No `SYSTEM_ALERT_WINDOW`, no accessibility service, no input injection.
- The only permissions are `INTERNET` (release feed) and
  `REQUEST_INSTALL_PACKAGES` (handing a downloaded update to the installer).
- All analysis, patching, and export happen on files inside the app sandbox or
  in a document you picked.

## 7. String viewer

**STRINGS** scans both `.rodata` and data segments, shows address, encoding,
and text, filters as you type, and follows a reference back to the code that
loads it. Copy and jump use the same context menu as the rest of the listing.

## 8. Unity game support (including MLBB-style builds)

The analyzer targets the file formats those games ship:

- AArch64 and ARM32 ELF, little-endian.
- Unity IL2CPP metadata versions 24–31, including the string-table layout used
  by current Unity releases.
- Symbol and stripped builds; function starts come from symbols first, then
  from prologue scanning.
- `libil2cpp.so` and `libunity.so` are both ordinary ELF files here; the app
  does not need a running game or a rooted device.

A real game binary is not bundled. The metadata and hook paths are verified
against a synthetic ELF + `global-metadata.dat` pair that follows Unity's
struct layout.

## What this is not

AsmBench does not inject code, does not attach to a running process, does not
modify another app's memory, and does not require root. The runtime-style
outputs are files: a listing, a hook skeleton, or a Lua script.
