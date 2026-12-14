# AsmBench 1.4.0

Packages can now be rebuilt from inside the app. Patch a native library in an
APK, then export a signed copy of the whole package and hand it to the system
installer — no root, no separate signer, nothing leaves the device.

## New in this release

- **Save APK (rebuilt, re-signed).** The export menu gained a package target.
  The open archive is rebuilt with the patched `.so` in place, re-signed, and
  written through the system file picker as `<name>-patched.apk`.
- **Install prompt.** After a successful export the app offers to install the
  rebuilt package. If installing from AsmBench has not been allowed yet, the
  settings page opens once and the prompt resumes on return — the export does
  not have to be repeated.
- **Native library patcher.** The APK library picker feeds the same analysis,
  patching, and export pipeline used for standalone `.so` files, so every patch
  action applies to libraries loaded from an archive.

## How the rebuild works

- The ZIP is read through its central directory. Untouched entries keep their
  original compression method, CRC, timestamps, and compressed bytes; only the
  replaced library is written again.
- Native libraries are stored without compression and their data starts on a
  4096-byte boundary. `resources.arsc` stays stored and 4-byte aligned, which
  Android 11 and newer require at install time.
- First-generation signature files (`META-INF/MANIFEST.MF`, `.SF`, `.RSA`,
  `.DSA`, `.EC`) are dropped before signing so the package carries one
  consistent identity.
- Signing is APK Signature Scheme v2 with a 2048-bit RSA key generated into the
  Android keystore on first use (`CN=AsmBench`). The v2 content digest follows
  the platform layout: 1 MiB chunks per section, `0xa5` + length prefixes for
  chunk digests, and a `0x5a` + chunk count aggregate. The EOCD used for the
  digest has its central-directory offset normalized to the signing-block
  start, while the file keeps the real post-block offset.
- The rebuild runs through a cache file and streams the signed result to the
  output, so a 50 MB package is never held twice in memory.

## Verification

- `apksigner verify --min-sdk-version 26` reports `Verifies` with the v2 scheme
  on both a small test package and a 50.6 MB rebuilt APK.
- The rebuilt 50.6 MB package installs through the system package manager.
- The rebuilt app launches with the original version name and identity.

## Notes

- Signature scheme v3/v4 and source stamps are not emitted; v2 is what the
  Android 8.0 floor needs.
- Rebuilding does not touch the manifest or resources beyond keeping
  `resources.arsc` compliant.
- Android 11+ still asks the user to allow installs from AsmBench once. The new
  resume path means that is a single trip to settings.
