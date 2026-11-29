# Device compatibility — P00 capability matrix

Spec version: 2.5. This file records P00 feasibility evidence for the target device and the
standard user-facing setup path. It does not claim support for any later feature.

## Tested device

| Item | Observed value |
|---|---|
| Manufacturer | Xiaomi |
| Model | Redmi Note 9S (`curtana`) |
| Android release | 10 |
| API level | 29 |
| Public build (`Build.DISPLAY`) | `QKQ1.191215.002 test-keys` |
| Incremental (`Build.VERSION.INCREMENTAL`) | `V12.0.3.0.QJWMIXM` |
| MIUI | 12.0.3 (vendor property `ro.miui.ui.version.name=V12`, code `10`) |
| App-visible MIUI label | `null` — the public build strings contain no documented `MIUI <version>` token |
| Installer | ADB / manual APK install |
| Debug package | `com.moltrax.relaytrax.debug` (`versionName=0.1.0-debug`) |

The app intentionally does not read `SystemProperties`, hidden APIs or vendor properties. The
MIUI version above was read with `adb shell getprop` for this evidence file only; the in-app
diagnostics correctly show “Not exposed by public build strings”.

## Capability matrix

| Capability | Required permission(s) | Observed result | Status |
|---|---|---|---|
| SMS notice | `RECEIVE_SMS` | Runtime dialog shown; granted through the standard system flow; app reports `Ready` | PASS |
| Call summary | `READ_CALL_LOG` + `READ_PHONE_STATE` | Two runtime dialogs shown; granted through the standard system flow; app reports `Ready` | PASS |
| Optional contact label | `READ_CONTACTS` | Requested, deliberately denied; SMS and call features stayed `Ready` | PASS (optional denied) |
| Notification visibility | `POST_NOTIFICATIONS` on API 33+; app toggle + channel on API 29 | Test notification posted on channel `p00-feasibility`; visible while screen off/on | PASS |
| Permission revoked | — | `adb shell pm revoke … RECEIVE_SMS` → app reported `Denied`; re-granted through the normal dialog → `Ready` | PASS |
| Unsupported hardware | — | Not observed on this device (telephony hardware present); covered by unit tests only | NOT_RUN on hardware |

## Installer restriction (recorded separately from runtime grants)

1. First `adb install -r app-debug.apk` failed with:

   ```text
   Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]
   ```

   This is MIUI’s “Install via USB” developer-option guard, not an Android runtime permission
   result.
2. The device owner enabled **Settings → Additional settings → Developer options → Install via
   USB**.
3. `adb install -r app-debug.apk` then succeeded. A second reinstall after reboot also
   succeeded, and the granted runtime permissions persisted.

No installer or permission bypass was used. `pm grant` was never used to obtain a capability.

## Standard settings instructions

Grant or review permissions:

1. Open **Settings → Apps → Manage apps → RelayTrax**.
2. Open **Permissions**.
3. Set **SMS** and **Calls** (call log) as required, and **Phone** for call state.
4. **Contacts** is optional and never required for SMS or call readiness.
5. Revoke by setting the same entries to **Deny**, or uninstall the app.

Notifications:

1. Open **Settings → Apps → Manage apps → RelayTrax → Notifications**.
2. Enable the app toggle and the **Feasibility check** channel.
3. On Android 13+ also grant the notification runtime permission when prompted.

Installation from a computer:

1. Enable **Developer options → USB debugging** and **Install via USB**.
2. Install with `adb install -r app-debug.apk`.
3. If MIUI shows an installer confirmation, approve it on the device.

## P00-05 restricted-permission go/no-go

**PASS on the target device.** `RECEIVE_SMS`, `READ_CALL_LOG` and `READ_PHONE_STATE` were
granted through the normal installer and standard runtime dialogs. No `UNSUPPORTED` scope
decision is required for SMS or call features at this stage.

This result is specific to the tested device/build and does not replace later-phase device
gates. `POST_NOTIFICATIONS` runtime behavior on API 33+ and telephony-less hardware remain
unverified on hardware and are recorded as such.
