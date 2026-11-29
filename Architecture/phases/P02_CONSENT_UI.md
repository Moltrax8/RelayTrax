# P02 — Compose UI, onboarding, consent and local lock

Depends on P01. Owns theme/navigation, onboarding and readiness; later phase screens integrate via navigation contracts. No live communication access yet.

## Files

`core/ui/.../{Theme,StatusChip,ErrorPanel,ConfirmationDialog}.kt`, `app/.../navigation/RelayNavHost.kt`, `app/.../feature/onboarding/{OnboardingScreen,OnboardingViewModel,OnboardingState}.kt`, `app/.../feature/dashboard/`, `core/domain/.../ports/AppLockController.kt`, `core/domain/.../model/LockState.kt`, `core/security/.../AndroidAppLockController.kt`, `app/.../security/LockGate.kt`, `core/domain/.../policy/ReadinessPolicy.kt`.

## Modules introduced

`:core:ui`, depending only on `:core:domain`. `AppLockController` is defined in `:core:domain` as a port and implemented in `:core:security`; the Compose lock gate stays in `:app`.

## Ordered steps

1. Define the Material 3 theme, system/light/dark mode, accessible typography, navigation routes and state models. Implement the dashboard with an explicitly inactive state.
2. Onboarding: disclose data categories/destinations, the absence of end-to-end encryption in Telegram bot chats, permission choices, device label and local consent prerequisites. No consent bundled with install or assumed from granting permission. Setup completion is distinct from monitoring enabled.
3. Implement `ReadinessPolicy` and start/stop intent contracts. In P02, production start remains unavailable until P08 wiring and the verified permission/consent gate; tests use a fake monitoring port. No mock success in production.
4. Optional local app lock via supported `BiometricPrompt`/device-credential mechanisms. If a separate PIN is implemented, use a vetted KDF, salt, rate limit and documented recovery. Default off. Stop is always reachable. No plaintext PIN. Lock state fails closed after process recreation.
5. Add lifecycle lock behavior. When enabled, guard history, settings and destination changes; keep emergency stop reachable. Define the route matrix explicitly and test it.
6. Test navigation, accessibility, denial, local revocation and device-label bounds. Screen previews use synthetic data only.

## Function contracts

| Symbol | Contract |
|---|---|
| `ReadinessPolicy.evaluate(input: ReadinessInput, feature): Readiness` | list unmet consent, permission, recipient, token, notification and monitoring prerequisites; deny unknown |
| `OnboardingViewModel.acceptDisclosure(version)` | record displayed version; does not activate monitoring |
| `OnboardingViewModel.setDeviceLabel(label)` | normalize and validate 1-64 characters; no hardware identifiers |
| `OnboardingViewModel.setPhoneRegion(region)` | validate ISO 3166-1 alpha-2; required before numeric SMS rules when SIM/locale region is unavailable |
| `OnboardingViewModel.setFeatureConsent(feature, enabled)` | explicit local decision; store generation |
| `DashboardViewModel.requestStart()` | check readiness; use the monitoring port only; unavailable implementation reports disabled |
| `DashboardViewModel.stop()` | always reachable; mark inactive and invoke the cancellation port |
| `AppLockController.enable(method): Outcome<Unit>` | local verified credential; no unsafe fallback |
| `AppLockController.authenticate(): Outcome<LockSession>` | platform-approved interaction; cancellation leaves locked |
| `AppLockController.onBackground()` | expire session per configured timeout; default immediate lock |
| `AppLockController.canAccess(area: GuardedArea): Boolean` | history/settings/destination changes guarded; emergency stop accessible |
| `AppLockController.state: StateFlow<LockState>` | locked/unlocked runtime state; fails closed after process recreation |

## Tests and exit

P02-01 fresh install disabled; P02-02 disclosure/consent/permission separately tested; P02-03 invalid readiness blocks start; P02-04 optional lock, cancellation, process recreation and stop access; P02-05 Compose accessibility/navigation/theme tests; P02-06 device-label/settings bounds and lock route matrix, with emergency stop reachable. Screen previews synthetic only. Pass all before P03.
