# Cache Cleaner

An Android app that clears the cache of **every installed app** in one tap, with no
per-app clicking and no "select apps" screen.

**Download:** grab `CacheCleaner-1.2.apk` from the
[latest release](https://github.com/svimran46/CacheCleaner/releases/latest)
(signed, Android 7.0+, `targetSdk 34`). No root needed.

---

## Why an ordinary app cannot do this alone

Android sandboxes app storage. An installed app can delete only its own
`/data/data/<pkg>/cache`; the permission that would let it touch another app's cache
(`android.permission.CLEAR_APP_CACHE`) is `signature|privileged`. Every Play Store
"cache cleaner" that claims otherwise is either clearing only its own files, or asking
you to tap through Settings > Storage > Clear cache manually.

There are exactly three ways to get a real device-wide cache clear without a factory
image: root, an adb shell, or a privileged system app. This app implements the adb
shell **inside the APK** — no PC, no Shizuku app, no root.

## The channels, in order

| Engine | Requirement | What it does | Reporting |
|---|---|---|---|
| **Root** | Magisk / KernelSU / APatch | Deletes the contents of every `/data/data/*/cache`, `/data/user_de/*/*/cache`, optionally `/data/data/*/code_cache` and `/data/media/0/Android/data/*/cache`, then runs the framework trim as a sweep | per-app sizes, cache total before/after, free-space delta |
| **On-device ADB** | one-time 6-digit pairing over Wireless debugging | Runs `pm trim-caches` as the adb shell user through the phone's own adbd — the same daemon Shizuku and a USB cable use | free-space delta |
| **Shizuku** | Shizuku app running | Same command through Shizuku's binder | free-space delta |
| **None** | — | Opens the one-time setup sheet | — |

Root is preferred when present because it reaches external app caches
(`Android/data/*/cache`, often the largest) and can name what it freed.

Nothing else is touched: no `pm clear`, no app data, no media, no downloads folder.

## One-time setup (the whole point)

Wireless debugging is Android's own no-PC privilege channel. Shizuku walks you through
it in a separate app; this app does the handshake itself.

1. Phone connected to **Wi-Fi** (mobile data is not enough — Android disables wireless
   debugging without a Wi-Fi client link).
2. **Developer options → Debugging → Wireless debugging**.
3. **Pair device with pairing code** — leave that screen open.
4. In Cache Cleaner tap **Set up once**, enter the 6 digits.

What happens internally: the app generates an RSA key, performs the SPAKE2 pairing
handshake with adbd (this is what registers the key), then opens a TLS ADB connection and
runs `pm trim-caches`. adbd stores the key in `/data/misc/adb/adb_keys`.

After that:

* no code, no PC, no prompt — **every clear is one tap**;
* the key survives reboots and app updates; only a reinstall of the app requires pairing
  again;
* the only standing requirement is that the **Wireless debugging toggle stays on**
  (Android keeps it across reboots).

### If you already have a PC or Shizuku

* **PC, once:** `adb tcpip 5555` makes adbd listen in legacy TCP mode. The app detects it,
  and the usual “Allow debugging?” prompt (tick *Always allow*) enrols the same key —
  after that the app works with no PC. This mode is cleartext and disappears on reboot.
* **Shizuku:** works as before — the sheet has “Use Shizuku instead”.

## Install

Download the APK from [Releases](https://github.com/svimran46/CacheCleaner/releases/latest)
on your phone and open it (allow "Install unknown apps" for your browser when asked), or
from a PC:

```
adb install -r CacheCleaner-1.2.apk
```

If Play Protect warns, choose "Install anyway". The app has `INTERNET` only to open
localhost ADB sockets and discover adbd over mDNS; it contains no HTTP client and sends
nothing off the device.

## What is actually deleted

* internal cache — via `pm trim-caches` in ADB/Shizuku mode, or `/data/data/<pkg>/cache/*`
  directly with root (thumbnails, HTTP responses, temp files)
* `/data/user_de/<user>/<pkg>/cache/*` — device-encrypted cache (root)
* `/data/data/<pkg>/code_cache/*` — optional; ART/JIT profiles (root)
* `/data/media/0/Android/data/<pkg>/cache/*` — optional; external cache (root)

The `cache` directory itself is preserved, so ownership and SELinux labels stay intact.
Files that are currently open are unlinked, which is safe on Linux — the app simply
recreates what it needs.

## Verified on device

NothingOS / Android 17 (API 37), Nothing Phone (3a), no root:

* the app's own ADB channel connected, opened a shell and ran `pm trim-caches 999G`,
  freeing 235 MB on the first run (14.9 s) and 456 KB on the next, already-trimmed run;
* the measured delta matched `df`;
* a direct PC-side `pm trim-caches` immediately afterwards freed only 584 KB, confirming
  the app had done the actual work;
* no crash — `logcat` clean.

**Not yet exercised:** the 6-digit SPAKE2 pairing itself. The test phone is currently the
PC's internet hotspot, so it has no Wi-Fi client link and Android disables wireless
debugging (`Unavailable (Wi-Fi disconnected)`). The TLS/pairing code path can only run
when the phone is on a Wi-Fi network.

## Build

```
# JDK 17, Android SDK with platform 35 + build-tools 34
./gradlew :app:assembleRelease
```

or open the folder in Android Studio and press Build.

Signing: release builds read the key from a git-ignored `keystore.properties` (copy
`keystore.properties.example` and point it at your own `.jks`). Without that file the
release build falls back to the debug key, which is fine for testing on your own phone.
An APK you build is signed with a different key from the official releases, so uninstall
the official app before installing your own build (Android refuses signature changes on
upgrade).

## Contributing

Contributions are welcome! Read [CONTRIBUTING.md](CONTRIBUTING.md) to get set up, then pick an
issue labelled [`good first issue`](https://github.com/svimran46/CacheCleaner/labels/good%20first%20issue)
or [`help wanted`](https://github.com/svimran46/CacheCleaner/labels/help%20wanted). Questions and ideas go in
[Discussions](https://github.com/svimran46/CacheCleaner/discussions). Please follow the
[Code of Conduct](CODE_OF_CONDUCT.md); report security issues privately (see [SECURITY.md](SECURITY.md)).

## License

Copyright (C) 2026 The Cache Cleaner authors. GPL-3.0-or-later — see [LICENSE](LICENSE). Uses
[Shizuku API](https://github.com/RikkaApps/Shizuku-API) (Apache-2.0),
[libadb-android](https://github.com/MuntashirAkon/libadb-android) (GPL-3.0-or-later / Apache-2.0),
[sun-security-android](https://github.com/MuntashirAkon/sun-security-android) (GPL-2.0 with
classpath exception) and [Conscrypt](https://github.com/google/conscrypt) (Apache-2.0).

## Source layout

```
app/src/main/java/app/cachecleaner/
  MainActivity.java     UI, run state, status, result card
  Cleaner.java          engine ladder: root → on-device ADB → Shizuku
  AdbManager.java       app RSA identity + self-signed certificate, stored per install
  AdbEngine.java        pairing, mDNS discovery, reconnect, shell exec with timeout
  AdbSetupDialog.java   the one-time pairing sheet
  ShizukuBridge.java    binder state, permission request, shell execution
  Privilege.java        su probing (never prompts during detection)
  Cmd.java              ProcessBuilder + portable timeout
```

## Honest limitations

* Per-app sizes need root — `/data/data/*` is unreadable at uid 2000, so ADB/Shizuku mode
  reports the free-space delta only.
* `pm trim-caches` targets internal caches only; external `Android/data` caches need root.
* A few OEM ROMs (some MIUI/HyperOS builds) gate `trim-caches`; the app logs the shell
  output and retries through `/system/bin/cmd package trim-caches`, and says so if both
  attempts free nothing.
* Wireless debugging must be switched on, and it requires a Wi-Fi client link. Android
  gives no API to toggle either — the sheet deep-links to Developer options.
* Clearing a cache is not permanent: apps repopulate them as you use them. Run it before a
  large install rather than expecting a permanent win.
* The free-space number is measured with `StatFs` before and after, so unrelated system
  activity during the run can shift it slightly; the cache-total delta in root mode is the
  more precise figure.
