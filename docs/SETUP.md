# Setup

There is no public release yet and the repository is private, so the app is built and installed by hand.

## Build

Requirements: JDK 21, the Android SDK (compileSdk 37), and a clone of this repository.

```text
./gradlew build lint
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk` (package `com.moltrax.relaytrax.debug`).
A release APK additionally needs the signing key and `RELAY_RELEASE_CERT_SHA256`; see
[RELEASE_CHECKLIST.md](RELEASE_CHECKLIST.md). Packaging a release without that hash fails on purpose.

## Install on the phone

1. Enable developer options and USB debugging (Redmi: tap the MIUI version seven times, then also enable
   "Install via USB" and "USB debugging (security settings)").
2. `adb install -r app/build/outputs/apk/debug/app-debug.apk` and **tap Install on the phone** if MIUI asks.
3. Open RelayTrax and follow onboarding.

## First use

1. Read and accept the disclosure; nothing runs before that.
2. Create a Telegram bot and pair it: [TELEGRAM_SETUP.md](TELEGRAM_SETUP.md).
3. Approve a private chat, add a sender rule, and send the test notice.
4. Grant the SMS permission, then start monitoring; the persistent indicator appears.
5. On MIUI, allow autostart and set battery to "No restrictions": [MIUI_GUIDE.md](MIUI_GUIDE.md).

## Limitations

Only the Redmi Note 9S on Android 10 / MIUI 12.0.3 is a target, and only P00 has been run on it. Background
delivery on MIUI is best effort. Updates are unavailable while the repository is private. See
[DEVICE_COMPATIBILITY.md](DEVICE_COMPATIBILITY.md) and [PRIVACY.md](PRIVACY.md).
