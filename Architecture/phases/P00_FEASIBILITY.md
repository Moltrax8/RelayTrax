# P00 — Device feasibility and bootstrap

Depends on: none. Owns initial Gradle conventions, diagnostics prototype, capability report and the restricted-permission go/no-go. No communication collection or network forwarding in this phase.

## Files

`settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, wrapper, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/.../diagnostics/{FeasibilityScreen,FeasibilityViewModel}.kt`, `core/domain/.../{Feature,PermissionKind,CapabilityStatus,CapabilityResult,CapabilitySnapshot,DeviceInfo,Outcome,Failure,FailureKind}.kt`, `core/domain/.../ports/{Clock,IdFactory,PermissionProbe,DeviceInfoProvider}.kt`, `core/domain/.../policy/CapabilityEvaluator.kt`, `core/platform/.../{AndroidPermissionProbe,AndroidDeviceInfoProvider}.kt`, `docs/IMPLEMENTATION_STATUS.md`, `docs/DEVICE_COMPATIBILITY.md`, `docs/adr/0001-toolchain.md`.

## Modules introduced

`:app`, `:core:domain` (minimal types listed above) and `:core:platform`. Do not create the later modules yet. `:core:platform` depends on `:core:domain`; `:app` depends on both. Port interfaces such as `PermissionProbe` and `DeviceInfoProvider` live in `:core:domain`; the `core/platform` files listed here are Android implementations.

## Ordered steps

1. Verify the authorized owner/repository and existing state. Create the private repository if absent. Create `docs/IMPLEMENTATION_STATUS.md` from `Architecture/STATUS_TEMPLATE.md` before writing code. Pin a compatible current stable toolchain from official Android documentation, `minSdk 29`, and `compileSdk`/`targetSdk` to a stable level supported by the chosen AGP (reference default 35; a newer stable level is allowed when ADR 0001 records it). Record the exact SDK/AGP/Kotlin/JDK/Gradle versions in ADR 0001. If a lower `targetSdk` is chosen, record why the Android 14+/15 foreground-service path is not exercised and never report it as verified. Add clean build and lint tasks. Commit the wrapper and version catalog. Do not commit secrets or local SDK paths.
2. Implement diagnostics displaying OS/API, manufacturer/model/build, MIUI version only if reliably exposed, permission states and notification readiness. Use standard platform APIs and user-approved permission flows only. No serial, IMEI, Android ID, advertising ID or invented root status. Do not read actual communications during the probe. Derive the optional MIUI label only from public `Build.DISPLAY` or `Build.VERSION.INCREMENTAL` text matching a documented `MIUI <version>` pattern; otherwise report `null`. Never read `SystemProperties`, hidden APIs or OEM back doors.
3. Declare only the permissions P00 actually exercises: `RECEIVE_SMS`, `READ_CALL_LOG`, `READ_PHONE_STATE`, optional `READ_CONTACTS`, and `POST_NOTIFICATIONS` on API 33+. Later phases add `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `RECEIVE_BOOT_COMPLETED` and `REQUEST_INSTALL_PACKAGES` when they introduce the service, boot receiver and updater. Never request `READ_SMS`, `RECORD_AUDIO`, accessibility, notification-listener access, `QUERY_ALL_PACKAGES` or `MANAGE_EXTERNAL_STORAGE`.
4. Build the debug APK and test the ordinary manual installation path. Record installer restrictions and runtime grant results separately. Test permission denied, revoked and unsupported. Do not assume sideload grants hard-restricted permissions. On Android 10, `RECEIVE_SMS` and `READ_CALL_LOG` are hard-restricted; test the normal user-approved path and record the exact observed result.
5. Verify on emulator and actual Redmi where available: install, screen-on/off diagnostics, visible notification, ordinary reboot and a manual APK reinstall. The in-app updater does not exist in P00; do not simulate it. For absent hardware record `BLOCKED`. No root, bootloader or OEM bypass.
6. Write the capability matrix and user-visible instructions for standard settings. Capture synthetic-only screenshots. Build/test/review/PR per protocol.
7. Record the P00-05 go/no-go. If `RECEIVE_SMS` or `READ_CALL_LOG` is denied through the normal path, mark the affected feature `UNSUPPORTED`, document the scope decision, and do not build a workaround. The product may continue software work, but no production claim is allowed for that feature.

## Function contracts

| Symbol | Contract |
|---|---|
| `DeviceInfoProvider.read(): DeviceInfo` | API, manufacturer, model, OS build; optional MIUI label; no serial, IMEI or invented root status |
| `PermissionProbe.snapshot(): CapabilitySnapshot` | independent permission and notification states; missing/unknown reported explicitly |
| `PermissionProbe.requiredFor(feature): Set<PermissionKind>` | pure feature-to-capability map; optional contact capability not a mandatory gate; call feature requires `READ_CALL_LOG` and `READ_PHONE_STATE`; SMS feature requires `RECEIVE_SMS` |
| `CapabilityEvaluator.evaluate(snapshot, feature): CapabilityResult` | `Ready`, `Denied`, `Unsupported`, `Unknown`; precedence `Unsupported` > `Denied` > `Unknown` > `Ready`; an empty required set or a missing required permission entry is `Unknown`; fail closed for required unknown |
| `FeasibilityViewModel.refresh()` | refresh on resume and manual action; no implicit permission request |
| `FeasibilityViewModel.onRequestPermission(feature)` | explicit local UI action, standard platform flow; report result, never bypass |

## Test cases and exit

- P00-01 clean checkout debug build, lint and wrapper; exact toolchain and target SDK recorded; `docs/IMPLEMENTATION_STATUS.md` created from the template.
- P00-02 capability evaluator tests all statuses and optional capability cases.
- P00-03 actual Redmi normal installer and permission proof for each feature; absent device = BLOCKED, not a software failure.
- P00-04 visible notification and normal OS lifecycle feasibility; actual device evidence separate.
- P00-05 restricted-permission go/no-go recorded: SMS/call-log grant works through the normal installer path, or the feature is explicitly unsupported and the scope decision documented; no workaround.

Software gate: P00-01/02 pass, capability UI works on emulator. Hardware gate P00-03/04/05 must pass before claiming support or enabling production features on the target. If unsupported, document the feature as disabled; do not bypass.
