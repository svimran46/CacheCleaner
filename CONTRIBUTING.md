# Contributing to CacheCleaner

Thanks for your interest in improving CacheCleaner! Bug reports, ideas, docs fixes and
code are all welcome.

## Ways to help

- **Report a bug:** open an [issue](https://github.com/svimran46/CacheCleaner/issues/new/choose) using the bug template.
- **Suggest a feature:** use the feature request template, or start a
  [discussion](https://github.com/svimran46/CacheCleaner/discussions) if it's still a rough idea.
- **Pick up an issue:** look for [`good first issue`](https://github.com/svimran46/CacheCleaner/labels/good%20first%20issue)
  or [`help wanted`](https://github.com/svimran46/CacheCleaner/labels/help%20wanted). Comment on it first so
  two people don't work on the same thing.

## Getting set up

1. Install **Android Studio** with **JDK 17** and Android SDK platform 35.
2. Fork this repo and clone your fork.
3. Open the folder in Android Studio, or build from the command line:
   ```
   ./gradlew assembleDebug        # gradlew.bat on Windows
   ```
4. Install on a phone: `adb install -r app/build/outputs/apk/debug/app-debug.apk`

You don't need a signing key. Without `keystore.properties` the build uses the debug
key. Your build is signed with a different key from the official release, so uninstall
the official app first.

## Where things live

`app/src/main/java/app/cachecleaner/` (see "Source layout" in the README):
- `Cleaner.java`: engine ladder (root → on-device ADB → Shizuku)
- `AdbEngine.java`, `AdbManager.java`, `AdbSetupDialog.java`: Wireless debugging pairing and shell
- `ShizukuBridge.java`, `Privilege.java`, `Cmd.java`: Shizuku, root and process helpers

## Testing your change

There are no automated tests yet. Please run a clear on a real phone and say in your
PR which engine you tested (Root / ADB / Shizuku), the Android version and how much
space was freed. Reports from **OEM ROMs** (MIUI/HyperOS, One UI, ColorOS) and of the
**6-digit pairing flow** are especially welcome.

**Safety rule:** the app must never delete anything outside app cache directories
(no `pm clear`, no app data, no media). PRs that widen what gets deleted need a very
clear explanation.

## Making a pull request

1. Create a branch from `main` (`fix/short-description` or `feature/short-description`).
2. Keep each PR focused on one change. Small PRs get reviewed faster.
3. Match the style of the code around you. Don't reformat files you aren't changing.
4. Fill in the PR template: what changed, why, and how you tested it. Add screenshots for UI changes.
5. For a big change, open an issue first so we can agree on the approach.

## Licence

CacheCleaner is licensed under **GPL-3.0-or-later** (see [LICENSE](LICENSE)). By submitting a
pull request you agree that your contribution is released under the same licence.

## Code of Conduct

Please be kind and respectful. This project follows the
[Contributor Covenant](CODE_OF_CONDUCT.md).
