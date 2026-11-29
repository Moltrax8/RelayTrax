# RelayTrax

Private, pre-implementation repository for RelayTrax.

The canonical specification is [Architecture/START_HERE.md](Architecture/START_HERE.md). Read it before any code change. The phase order, shared contracts, engineering protocol and acceptance matrix live in the same folder; implementation evidence will live in `docs/`.

Status: architecture review complete at specification v2.3; implementation has not started. The package is ready to begin P00 and every later phase has its types, ports and gates defined before use. Do not create duplicate architecture documents or reintroduce the superseded v1 brief; edit `Architecture/` in place.

Target: Redmi Note 9S, Android 10/API 29, MIUI 12.0.3, non-rooted. Native Kotlin, Compose Material 3, direct Telegram Bot API, no backend, manually installed APK, stable-only GitHub updater. Monitoring and boot startup are off by default; SMS notices are metadata-only; no raw SMS, OTP or recovery credentials are forwarded.

License: source-available PolyForm Noncommercial 1.0.0 plus separate commercial licensing. License files are added in P10; see the specification for the exact requirements.
