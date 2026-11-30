# Implementation status

Spec version: 2.5
Repository: https://github.com/Moltrax8/RelayTrax
Current `main` HEAD: `39b299a` (P11 squash merge, PR #9; later commits only record merge SHAs)
Last updated: 2026-11-30

| Phase | Software status | Hardware status | PR | Merge SHA | Evidence |
|---|---|---|---|---|---|
| P00 | SOFTWARE_VERIFIED | PASS | [#1](https://github.com/Moltrax8/RelayTrax/pull/1) | `d618cbb` | [P00](evidence/P00.md) |
| P01 | BLOCKED | NOT_RUN | [#2](https://github.com/Moltrax8/RelayTrax/pull/2) | `848a4af` | [P01](evidence/P01.md) |
| P02 | SOFTWARE_VERIFIED | NOT_RUN | [#2](https://github.com/Moltrax8/RelayTrax/pull/2) | `848a4af` | [P02](evidence/P02.md) |
| P03 | SOFTWARE_VERIFIED | NOT_RUN | [#2](https://github.com/Moltrax8/RelayTrax/pull/2) | `848a4af` | [P03](evidence/P03.md) |
| P04 | SOFTWARE_VERIFIED | NOT_RUN | [#2](https://github.com/Moltrax8/RelayTrax/pull/2) | `848a4af` | [P04](evidence/P04.md) |
| P05 | SOFTWARE_VERIFIED | NOT_RUN | [#3](https://github.com/Moltrax8/RelayTrax/pull/3) | `9df7a30` | [P05](evidence/P05.md) |
| P06 | SOFTWARE_VERIFIED | NOT_RUN | [#4](https://github.com/Moltrax8/RelayTrax/pull/4) | `dafdeb0` | [P06](evidence/P06.md) |
| P07 | SOFTWARE_VERIFIED | NOT_RUN | [#5](https://github.com/Moltrax8/RelayTrax/pull/5) | `91fe5e8` | [P07](evidence/P07.md) |
| P08 | SOFTWARE_VERIFIED | NOT_RUN | [#6](https://github.com/Moltrax8/RelayTrax/pull/6) | `15c93b3` | [P08](evidence/P08.md) |
| P09 | SOFTWARE_VERIFIED | NOT_RUN | [#7](https://github.com/Moltrax8/RelayTrax/pull/7) | `31185d2` | [P09](evidence/P09.md) |
| P10 | SOFTWARE_VERIFIED | NOT_RUN | [#8](https://github.com/Moltrax8/RelayTrax/pull/8) | `5fa0d76` | [P10](evidence/P10.md) |
| P11 | BLOCKED | BLOCKED | [#9](https://github.com/Moltrax8/RelayTrax/pull/9) | `39b299a` | [P11](evidence/P11.md) |

Status values: `NOT_STARTED`, `IN_PROGRESS`, `SOFTWARE_VERIFIED`, `BLOCKED`, `VERIFIED`. Hardware gates use `NOT_RUN`, `PASS`, `FAIL`, `BLOCKED`. A software pass never substitutes for a hardware gate.

## Current blockers

- No open P00 software or hardware blocker.
- **P00 merged:** squash-merged as `d618cbb` on `main` via [PR #1](https://github.com/Moltrax8/RelayTrax/pull/1).
- P00 restricted-permission go/no-go is **PASS** on the Redmi Note 9S: `RECEIVE_SMS`, `READ_CALL_LOG` and `READ_PHONE_STATE` were granted through the normal installer and standard runtime dialogs. No workaround was used. See [DEVICE_COMPATIBILITY.md](DEVICE_COMPATIBILITY.md).
- **P01 is BLOCKED on the device.** The Redmi was connected for part of the session and the instrumented tests ran, which found and fixed three real bugs (see [evidence/P01.md](evidence/P01.md)). The final rerun was refused by MIUI's on-screen install confirmation (`INSTALL_FAILED_USER_RESTRICTED`) because nobody could tap it, so the fixes are not yet confirmed on the device.
- **P11 is BLOCKED; no release was made.** `ReleaseGate` is implemented and tested, but 11 acceptance IDs need the phone or the owner's decisions. See [evidence/P11.md](evidence/P11.md) for the blocker list and next actions.
- **P10 software gate passes locally** (553 JVM tests, script tests, lint 0 errors); **GitHub-hosted CI has never run** (Actions refuse to start: account billing). See [evidence/P10.md](evidence/P10.md).
- **P09 software gate passes** (538 JVM tests, 7 script tests, lint 0 errors); **P09-06 (real update on the phone) is blocked** and production signing is not done. See [evidence/P09.md](evidence/P09.md).
- **P08 software gate passes** (468 JVM tests, lint 0 errors); **P08-05 and P08-06 are blocked on the phone** and nothing has run on a device. See [evidence/P08.md](evidence/P08.md).
- **P07 software gate passes** (399 JVM tests, lint 0 errors); found and fixed an exposed history cursor and a retention starvation bug. See [evidence/P07.md](evidence/P07.md).
- **P06 software gate passes** (338 JVM tests, lint 0 errors); the worker has never run. See [evidence/P06.md](evidence/P06.md).
- **P05 software gate passes** (266 JVM tests, lint 0 errors). See [evidence/P05.md](evidence/P05.md).
- **P04 software gate passes** (237 JVM tests, lint 0 errors). One P01 DataStore concurrency test failed once under load and is recorded as intermittent in [evidence/P04.md](evidence/P04.md). See also [evidence/P04.md](evidence/P04.md).
- **P03 software gate passes** (scripted Telegram only; no live call, nothing on the phone). See [evidence/P03.md](evidence/P03.md).
- **P02 software gate passes** (120 JVM tests, lint 0 errors); nothing from P02 has run on the phone. See [evidence/P02.md](evidence/P02.md).

## Definition of ready checklist

- [x] Phase file and prerequisites read.
- [x] Acceptance IDs and exact assertions identified.
- [x] Shared contracts and limits exist; no unresolved TBD.
- [x] Module is in the introduction order; DAG remains acyclic.
- [x] Permissions, manifest, foreground service, backup and notification impact identified.
- [x] Room schema, indexes, migration and deletion behavior specified (not applicable to P00; P01 owns Room).
- [x] Security/privacy review points identified.
- [x] Synthetic fixtures, fake clock/dispatchers/transport planned.
- [x] No duplicate architecture document or contradictory copy.

## Phase evidence entry

- Phase / spec version / start HEAD / finish HEAD: P00 / 2.5 / `baa1525` / `ccc8a94` on `phase/p00-feasibility`
- Actual changed files/modules: Gradle bootstrap, `:core:domain`, `:core:platform`, `:app` diagnostics, ADR 0001, compatibility and evidence docs; see [evidence/P00.md](evidence/P00.md)
- Commands, exit codes, test counts: `gradlew --no-daemon clean build lint` → success, 0 lint errors, 5 warnings; 23 unit tests (15 capability evaluator, 8 MIUI label), 0 failures; clean-copy build also succeeded
- Acceptance IDs and statuses: P00-01 PASS, P00-02 PASS, P00-03 PASS, P00-04 PASS, P00-05 PASS
- Security/privacy review and fixes: public `Build` fields only; no serial/IMEI/Android ID/advertising ID/root status; no communications read; restricted permission set; backup disabled; no secrets committed
- Hardware model/build and evidence (if actually tested): Xiaomi Redmi Note 9S, Android 10/API 29, MIUI 12.0.3 (`V12.0.3.0.QJWMIXM`); normal ADB installer, runtime grants, revoked/denied cases, notification, screen-off/on, reboot and reinstall all observed; see [DEVICE_COMPATIBILITY.md](DEVICE_COMPATIBILITY.md)
- PR URL, required checks and merge SHA: [PR #1](https://github.com/Moltrax8/RelayTrax/pull/1), squash-merged as `d618cbb`; `main` has no branch protection on this plan, so no required checks are enforced
- Outstanding limitations / next phase prerequisites: lint warnings are non-blocking; `POST_NOTIFICATIONS` on API 33+ and the `UNSUPPORTED` hardware state were not exercised on this API 29 device; the emulator UI smoke test was skipped by owner request and the UI was verified on the actual Redmi instead. P01 may start after the P00 software gate; no later feature inherits P00's hardware result.

### P01 entry

- Phase / spec version / start HEAD / finish HEAD: P01 / 2.5 / `0ca216c` / uncommitted working tree on `main`
- Actual changed files/modules: `:core:domain` P01 models and ports, `:core:data`, `:core:security`, `:app` composition root and startup gate, Room schema export, backup rules, ADR 0002; see [evidence/P01.md](evidence/P01.md)
- Commands, exit codes, test counts: `gradlew --no-daemon clean build lint` → success, 0 lint errors, 3 warnings; 59 JVM/Robolectric tests, 0 failures, 0 skipped; instrumented tests compile but are not run
- Acceptance IDs and statuses: P01-01 PASS, P01-02 PASS, P01-03 PASS, P01-04 BLOCKED, P01-05 PASS, P01-06 PASS
- Security/privacy review and fixes: keyed HMAC lookup columns, randomized ciphertext for display, AAD-bound AES-256-GCM, vault in `noBackupFilesDir`, backup excluded, no plaintext scan findings, no logging calls, domain kept platform-free
- Hardware model/build and evidence (if actually tested): **not tested** — Redmi Note 9S was unplugged; `adb devices` returned no device
- PR URL, required checks and merge SHA: none yet; no commit, push or PR
- Outstanding limitations / next phase prerequisites: run `:core:security:connectedDebugAndroidTest` and `:core:data:connectedDebugAndroidTest` on the Redmi, then change P01-04 and the P01 status if it passes. No P01 port may be widened without an ADR.
