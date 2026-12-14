# Contributing

Thanks for taking a look at DroidDisasm.

## Before you open a pull request

- Open an issue first for large changes, so the design can be discussed.
- Keep the app offline. Do not add the `INTERNET` permission without a very
  good reason and a matching discussion.
- Do not add code, strings, icons, screenshots, or other assets copied from a
  proprietary application. Write new text and draw new assets.
- Keep the existing code style: Java 17, four-space indent, classic Views,
  one concern per class, no new third-party runtime dependencies without a
  license that is compatible with MIT.

## Building

See `README.md`. A debug build is enough for most changes:

```bash
./gradlew assembleDebug
```

## Pull requests

- Say what changed and why.
- Include a screenshot for UI changes.
- Test on at least one ARM64 device or emulator. An x86_64 emulator build is
  also produced by the default ABI list.
- By contributing you agree that your contribution is licensed under the MIT
  License used by this project.

## Reporting issues

Include the device or emulator, Android version, the exact steps, and the
library type (ELF class, machine, stripped or not). Do not attach binaries you
do not have permission to share.
