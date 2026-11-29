# P02 — Compose UI, onboarding, consent and local lock

Depends on P01. Owns theme/navigation, onboarding and readiness; later phase screens integrate via navigation contracts. No live communication access yet.

## Files

`core/ui/.../{Theme,StatusChip,ErrorPanel,ConfirmationDialog}.kt`, `app/.../navigation/RelayNavHost.kt`, `app/.../feature/onboarding/{OnboardingScreen,OnboardingViewModel,OnboardingState}.kt`, `app/.../feature/dashboard/`, `core/domain/.../ports/{AppLockController,MonitoringController}.kt`, `core/domain/.../model/{LockState,LockSession,GuardedArea,MonitoringStatus}.kt`, `core/security/.../AndroidAppLockController.kt`, `app/.../security/LockGate.kt`, `app/.../monitoring/UnavailableMonitoringController.kt`, `app/src/main/AndroidManifest.xml`, `core/domain/.../policy/ReadinessPolicy.kt`. `ReadinessReason`, `Readiness` and `ReadinessInput` live in `ReadinessPolicy.kt`; `ThemeMode`, `LockMethod` and `LockTimeout` are the P01 settings enums.

## Modules introduced

`:core:ui`, depending only on `:core:domain`. `AppLockController` is defined in `:core:domain` as a port and implemented in `:core:security`; the Compose lock gate stays in `:app`.

## Ordered steps

1. Define the Material 3 theme, system/light/dark mode, accessible typography, navigation routes and state models. Implement the dashboard with an explicitly inactive state.
2. Onboarding: disclose data categories/destinations, the absence of end-to-end encryption in Telegram bot chats, permission choices, device label and local consent prerequisites. No consent bundled with install or assumed from granting permission. Setup completion is distinct from monitoring enabled: completion requires the recorded disclosure and a valid device label only, not feature consent, permissions, token, recipient or monitoring. The same consent controls remain reachable after onboarding for re-consent or revocation; there is no second consent implementation.
3. Implement `ReadinessPolicy` and the `MonitoringController` port. In P02, the production implementation is an explicit `UnavailableMonitoringController` whose `startLocally()` returns `Outcome.Failure(Failure(FailureKind.UNSUPPORTED, ...))` and whose `observe()` reports `MonitoringStatus(BLOCKED, null)`; tests use a fake. Start remains unavailable until P08 wiring and the verified permission/consent gate. No mock success in production. Readiness must block an enabled feature whose consent `policyVersion` differs from `PolicyVersions` and must return `Blocked(setOf(POLICY_OUTDATED))` rather than treating it as consent. `MonitoringStatus` is introduced here and carries runtime state plus `startedAt`.
4. Optional local app lock via supported `BiometricPrompt`/device-credential mechanisms. v1 does not implement an app-specific PIN; `LockMethod` is `BIOMETRIC` or `DEVICE_CREDENTIAL`, and the OS credential is the fallback. Declare `USE_BIOMETRIC` in the manifest; the device-credential fallback uses the platform prompt. Default off. Stop is always reachable. Lock state fails closed after process recreation. No plaintext PIN or secret.
5. Add lifecycle lock behavior. When enabled, apply the route matrix in `ARCHITECTURE.md`; keep emergency stop reachable from the dashboard and notification. Test every guarded and unguarded route, including deep links.
6. Test navigation, accessibility, denial, local revocation and device-label bounds. Screen previews use synthetic data only.

## Function contracts

| Symbol | Contract |
|---|---|
| `ReadinessPolicy.evaluate(input: ReadinessInput, feature): Readiness` | list unmet consent, policy-version, permission, recipient, token, notification and monitoring prerequisites; deny unknown |
| `OnboardingViewModel.acceptDisclosure(version)` | accept only `PolicyVersions.DISCLOSURE`; reject stale or future versions; record the displayed version; does not activate monitoring |
| `OnboardingViewModel.setDeviceLabel(label)` | normalize and validate 1-64 characters; no hardware identifiers |
| `OnboardingViewModel.setPhoneRegion(region)` | validate ISO 3166-1 alpha-2; required before numeric SMS rules when SIM/locale region is unavailable |
| `OnboardingViewModel.setFeatureConsent(feature, enabled)` | explicit local decision; requires `settings.disclosureVersion == PolicyVersions.DISCLOSURE`; store generation and the current `PolicyVersions` value for that feature |
| `OnboardingViewModel.completeOnboarding()` | explicit local completion; sets `onboardingCompletedAt` only when `settings.disclosureVersion == PolicyVersions.DISCLOSURE` and the device label is valid; feature consent, permissions, token, recipient and monitoring are not required to complete onboarding; never enables monitoring |
| `DashboardViewModel.requestStart()` | check readiness; use `MonitoringController` only; the P02 implementation returns `Outcome.Failure` with `FailureKind.UNSUPPORTED` |
| `DashboardViewModel.stop()` | always reachable; call `MonitoringController.stopLocally()` and show the resulting state |
| `MonitoringController.startLocally(): Outcome<MonitoringState>` (suspend) | P02 fake/unavailable only; real Android implementation arrives in P08 |
| `MonitoringController.stopLocally(): Outcome<Unit>` (suspend) | invalidate intent, emit `AuthorityChange.MonitoringStopped` on the P01 bus, and close sources; P06's `DeliveryCoordinator` consumes the change and cancels queued work |
| `MonitoringController.observe(): Flow<MonitoringStatus>` | runtime state plus `startedAt`; never a stored intention |
| `AppLockController.enable(method): Outcome<Unit>` (suspend) | local verified credential; persists enabled state and method through `SettingsStore`; no unsafe fallback |
| `AppLockController.disable(): Outcome<Unit>` (suspend) | explicit local disable; clears the lock session and persists disabled state with a null method through `SettingsStore`; no insecure fallback |
| `AppLockController.authenticate(): Outcome<LockSession>` (suspend) | platform-approved interaction; cancellation leaves locked |
| `AppLockController.onBackground()` | expire session per configured timeout; default immediate lock |
| `AppLockController.canAccess(area: GuardedArea): Boolean` | history/settings/destination changes guarded; emergency stop accessible |
| `AppLockController.state: StateFlow<LockState>` | locked/unlocked runtime state; fails closed after process recreation |

## Tests and exit

P02-01 fresh install disabled, onboarding completion does not require consent or permissions; P02-02 disclosure/consent/permission separately tested; P02-03 invalid readiness blocks start; P02-04 optional lock, cancellation, process recreation and stop access; P02-05 Compose accessibility/navigation/theme tests; P02-06 device-label/settings bounds and lock route matrix, with emergency stop reachable. Screen previews synthetic only. Pass all before P03.
