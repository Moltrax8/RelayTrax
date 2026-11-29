# RelayTrax — Implementation Plan

> **SUPERSEDED — PROVENANCE ONLY.** This v1.0 brief is retained for history. `START_HERE.md`, `ARCHITECTURE.md`, `ENGINEERING_PROTOCOL.md`, `ACCEPTANCE_MATRIX.md` and the phase files are the governing specification. Where this brief differs, the modular package wins. Known superseded points include: one app module versus the governed module DAG; metadata-only SMS and no OTP forwarding; the added ambiguity/expiry delivery states; keyed-hash lookup for encrypted fields; atomic token-generation storage; the fixed updater signer trust anchor; and the no-duplicate-docs rule. Do not implement from this file.

**Status:** Implementation brief v1.0 | **Language:** English | **Delivery:** Native Android APK, source-available repository

## 0. Instructions to the implementing agent

Act as the autonomous lead engineer. Implement the product, not merely a scaffold or a plan. Read this document completely, inspect the actual repository and available tooling, and maintain `AGENTS.md`, `docs/IMPLEMENTATION_STATUS.md`, and a traceable acceptance matrix. Work in bounded phases; commit logically; use real test results. Do not claim an integration or physical-device test passed unless it was executed. Use synthetic messages, contacts, and call fixtures in development and CI. Never use real private communications as test fixtures.

GitHub workflow: use the owner's authorized GitHub access. Find the intended RelayTrax repository by exact name and verify ownership; if absent, create a private repository in the authenticated owner's namespace. Do not modify unrelated repositories. Inspect existing branch protection and rules. Perform branch creation, commits, pushes, PR creation, review of actual diffs, CI checks, conflict resolution, and permitted squash merges yourself. Do not delegate these routine tasks to the owner. Respect branch protections and required independent approvals; never impersonate a reviewer or weaken protections to force a merge. If an essential credential, permission, or physical-device action is genuinely unavailable, document the precise blocker and continue independent work. Do not fabricate access or tests. Do not publish secrets, local histories, personal phone data, or signing material. The intended lifecycle is private development followed by public source release only once release and privacy gates pass and repository publication is authorized. If authorization to change visibility is missing, leave it private and record the blocker. No automatic public release of an unverified build.

## 1. Product scope

RelayTrax is a visible, user-controlled Android utility for relaying permitted new communication notifications and call activity from an owner's own device to explicitly approved private Telegram recipients. It communicates directly with Telegram; no VPS, relay service, analytics, or remote management server. It must not be used for undisclosed monitoring, credential forwarding, or monitoring third-party devices without their owner's informed consent.

### Confirmed requirements

- Primary target: Xiaomi Redmi Note 9S, Android 10/API 29, MIUI 12.0.3, unlocked bootloader, **not rooted**.
- Minimum supported OS: Android 10. No root dependency, bootloader requirement, device-admin or accessibility workaround. Use current supported compile/target SDKs compatible with the implementation and document exact versions.
- Manually installed APK; stable-only in-app GitHub release updater with user-confirmed installation.
- Configurable exact sender rules for numbers and alphanumeric sender IDs; only new events, no historical SMS/call import.
- Call categories: answered incoming, outgoing, missed, rejected, blocked where actually available, and unknown/withheld where available. No call audio recording.
- Multi-device support with one shared bot possible; multiple separately approved private recipients per device. No groups, channels, or public recipient discovery.
- Offline queue, retry, readable English UI, local delivery history, configurable retention (proposed 30 days), optional autostart default off, optional local PIN/biometric lock, default off.
- Device name included in notifications. Dual-SIM attribution where available, clearly mark unknown rather than guessing.
- Stable update channel only; no beta channel, settings export/import, or web dashboard in v1.

### Privacy and scope boundary

Before enabling monitoring, explain precisely what information leaves the device, each destination, and the absence of end-to-end encryption in Telegram bot chats. Default to disabled, require explicit local opt-in per feature and per recipient, and maintain a persistent visible monitoring indicator with stop action. Do not hide the app, notification, installation, permissions, or monitoring state. Do not implement remote enabling, remote recipient changes, bulk historical collection, or extraction from protected apps. Authentication codes, password-reset credentials, recovery secrets and similar sensitive authentication material must not be transmitted; use conservative content minimization, redact or suppress uncertain sensitive content, and default to metadata-only notices. Full raw SMS/OTP forwarding is excluded from this plan; do not claim that automated redaction guarantees every secret is detected. Call information should be minimized by default, with explicit consent for additional permitted metadata. Warn about third-party privacy and Telegram retention. No production testing with private communications without explicit owner consent.

## 2. Technical foundation

Use Kotlin, Jetpack Compose Material 3, MVVM with unidirectional state, coroutines/Flow, Hilt (or document a justified equivalent), Room, DataStore for nonsecret settings, Keystore-backed authenticated encryption for secrets and sensitive local payloads, OkHttp, and WorkManager for supported durable background work. Use Gradle Kotlin DSL and a version catalog; choose a coherent stable toolchain from official docs at implementation time, pin versions and commit the Gradle wrapper. Use Java toolchain supported by AGP. No unsupported root or MIUI hacks. Use mockable platform and transport interfaces, fake clocks, injectable dispatchers, and pure domain policy tests.

Proposed namespace/application ID: `com.moltrax.relaytrax`. Confirm availability before first public release; do not change after signing/distribution. Debug app ID suffix and separate signing. One app module initially, package boundaries rather than unnecessary multi-module complexity.

```
app/src/main/java/com/moltrax/relaytrax/
  core/                 # clock, typed failures, interfaces
  domain/               # consent, policy, models, use cases
  data/                 # database, preferences, secure storage
  platform/             # supported platform adapters, diagnostics
  feature/              # onboarding, dashboard, rules, calls, telegram,
                        # history, settings, updates
  security/             # redaction, lock, destination policy
  worker/               # delivery and retention scheduling
  ui/                   # theme, navigation, shared components
app/src/test/
app/src/androidTest/
docs/                   # architecture, threat model, privacy, setup, tests
.github/workflows/      # CI, release
```

## 3. Phase 0 — feasibility, before implementing capture

Android 10 hard-restricts SMS/call-log permissions; the installer of record may need to allowlist them. Runtime permission dialogs alone do not establish compatibility. Build a visible permission diagnostics prototype and verify the normal user-approved manual installer path on the target phone. Test install/update, permission denial and revocation, system battery restrictions, notification visibility and supported background execution. Use the documented Android platform permission flow only. Do not bypass a restriction by switching to root, accessibility, hidden APIs, notification scraping, or forcing permission grants. If an essential permission is unavailable, report the feature as unsupported on that installation and retain the rest of the product. Do not promise support on every OEM or Android version.

Device access is not guaranteed to the coding agent. Distinguish emulator/synthetic evidence from actual Redmi hardware evidence. Do not require the owner to run routine Git operations; physical USB authorization, device installation confirmation and local permission approvals may still need the device owner.

## 4. User interface and state

Use Material 3, English, dark/light/system theme, accessible labels, readable contrast and touch targets. No misleading success indicators. All navigation and user-visible error messages must be tested.

- Onboarding: privacy disclosure, device name, permission diagnostics, bot and recipient setup, feature consent, synthetic test notification, start disabled until readiness checks pass.
- Dashboard: current monitoring status, permission health, last successful delivery, pending/failure counts, stop/start, offline status and last update check.
- SMS Rules: create/edit/remove/enable sender rule, friendly label, optional SIM filter; exact matching only, empty rules match nothing. Present metadata-only preview and explain redaction policy.
- Calls: enable each available category; choose permitted fields and optional contact lookup. Mark unsupported categories and missing SIM fields explicitly.
- Telegram: masked token, bot identity, multiple approved private recipients, device label, test connection with non-sensitive synthetic data, revoke recipient and rotate token locally. Never log the token.
- History: paginated metadata, device-local delivery states, search/filter, safe retry, delete/clear actions, configurable retention. No raw authentication material stored or displayed.
- Settings: startup toggle (off by default), optional app lock, retention, themes, diagnostics, privacy and about/license, stable updates.

PIN/biometric is an optional UI security boundary, not a guarantee against a compromised OS. Prefer platform credential/biometric APIs, avoid storing plaintext PINs. Define fallback and recovery without weakening permissions or sending secrets. Lock settings, destination changes and history when enabled. Keep explicit stop available.

## 5. Telegram and multi-device design

The token is user-provided at runtime; no token in source, build config, APK resources, logs, telemetry, crash output, URLs shown to user, or backups. Use a dedicated bot rather than a shared general-purpose bot. Bot tokens grant control over the bot, so protect them and document rotation. Validate bot identity and report connectivity failures without exposing secrets. HTTPS with normal platform trust; do not disable certificate validation.

Recipients must be verified private chats, explicitly approved on the originating phone. The recipient must initiate interaction with the bot and consent. Reject groups/channels, reject unapproved destinations, and require local confirmation for additions or changes. Use immutable Telegram numeric identifiers rather than usernames as authority. Each device independently manages its own approved recipient list and shows the list prominently. No remote recipient enrollment or remote rule changes. Revocation must stop future delivery and invalidate queued deliveries for that recipient. A removed destination must not receive old events after re-enrollment without new consent.

A shared token can be used by several sender devices, but Telegram incoming updates are a bot-wide queue. Never run a continuous independent polling loop on every phone. V1 is send-oriented; limit incoming interaction to an explicitly initiated local pairing session with one designated pairing device at a time. Detect conflicts and report them clearly; do not silently delete a webhook or consume another application's updates. If simultaneous pairing cannot be supported safely with no server, document the limitation and provide a locally confirmed sequential setup workflow. Do not claim automatic cross-device synchronization or global enforcement without a coordinator. Each device needs its own local approvals. Rate limits apply to the shared bot; back off when Telegram asks. No group support.

Commands deferred to a later release: `/help`, `/status`, `/stats`, `/ping`, `/version`, `/devices`. They would require a single authorized command receiver and a reliable device routing design. No server was requested, so do not build a server or pretend a device that is offline can answer. `/start` is only a pairing interaction in v1. No remote start/stop, SMS retrieval, call history query or configuration commands.

## 6. Event policy and delivery semantics

Implement domain-level data minimization and consent policy independently of Android and Telegram adapters. Use synthetic fixtures for matching numeric and alphanumeric senders, Unicode, multipart handling, unknown caller, call categories and dual SIM. Numeric normalization must use a documented region context, preserve significant prefixes, and never silently match by a short suffix. Unknown/ambiguous senders do not match. Keep a clear activation boundary; no historical import. New call events may be reported once platform records become available; this is best-effort rather than a hard real-time promise. Report only call metadata exposed with user permission. Do not infer a contact or SIM label that the platform did not provide.

Example safe messages (fictional):

```
NEW SMS NOTICE
Device: Redmi Note 9S
Sender label: Delivery service
SIM: SIM 1
Received: 2026-11-28 18:32 +03:00
Content: withheld by privacy policy

CALL ACTIVITY
Device: Redmi Note 9S
Type: Incoming
Contact: [approved display field]
Duration: 2m 34s
SIM: SIM 2
Time: 2026-11-28 18:35 +03:00
```

Escape untrusted text for the chosen Telegram rendering mode or use plain text; prevent message-format injection. Use stable device labels, explicit timezone, and clear unknown values. Never include credentials, token or hidden identifiers in notification templates. No historical backfill or forwarding while inactive. A local stop, consent revocation or permission loss must stop new collection and prevent further delivery of disallowed queued data. Explain that already-delivered Telegram messages cannot reliably be recalled.

## 7. Persistence and reliability

Room entities (logical model; refine schema in phase 1):

- `sms_rules`: rule identity, normalized match, label, enabled flag, optional SIM constraint.
- `recipient_approvals`: immutable local approval ID, private recipient identity, approval/revocation state, consent generation.
- `events`: minimized approved event metadata, event identity, device ID, creation time, policy version.
- `deliveries`: event/approval identity, state, attempt count, due time, safe failure classification, timestamps, optional remote message ID.
- `audit_events`: nonsecret local configuration changes and permission status, retention policy.
- `update_history`: version and safe result metadata.

Store encrypted sensitive fields with authenticated encryption and a Keystore-backed key. No raw secret in Room or DataStore. Exclude sensitive data from cloud/ADB backups where supported; verify backup rules for supported versions. Fail closed on key loss, expose reset/recovery UI, no fallback to plaintext. Define database migrations and test upgrades; no destructive migration for production. Retention and queue limits must be explicit, bounded, and visible. Do not silently discard pending entries. Proposed default history 30 days, adjustable with bounded choices; define separate pending-event expiry and size caps in settings/docs.

Delivery states: PENDING, SENDING, SENT, RETRYING, FAILED, CANCELLED. Track destination-specific outcomes and preserve local status through process death. Use unique local event/destination identities and transactional state transitions. Re-evaluate consent, recipient approval, current token generation, permission and monitoring state before delivery; cancel stale pending work when destination or consent changes. Classify transient connectivity/5xx/rate limit failures separately from permanent invalid token, blocked bot, invalid recipient and privacy rejection. Honor server retry instructions and bounded backoff; no infinite hot loops. An ambiguous network acknowledgement may cause a duplicate; do not claim exactly-once delivery. Explicitly surface ambiguous outcomes rather than falsely marking sent. Use safe synthetic tests to validate persistence, replays and concurrent workers.

Use supported background APIs and WorkManager with network constraints for durable delivery. Keep monitoring visible and user-controllable. Autostart is off by default; even when enabled, require current consent and OS permission, honor OS restrictions, and never bypass force-stop. MIUI may stop background work; provide normal settings guidance, diagnostics and best-effort status. No stealth persistence. Test actual screen-off, process death, reboot, permission revocation and long-run operation on target hardware before claiming reliable support.

## 8. Stable-only secure in-app updates

GitHub Releases is the distribution source. During private development unauthenticated release checks cannot access private assets; use an explicitly documented development flow or mock endpoint, not a personal GitHub token embedded in the APK. Public release updating becomes available after the repository/release is public. Check on launch with a short cache; manual check bypasses cache. Network errors are nonblocking. Ignore draft/prerelease versions; compare integer versionCode rather than lexicographic tags. Show installed/new version, changelog, date, size, download progress and cancel option. Defer installation until user consents.

Trust boundary: fixed authorized repository; HTTPS with default trust; strict metadata/asset validation; bounded streaming download and size limits; app-private temporary storage; expected package name, strictly increasing versionCode, trusted signing certificate identity, SHA-256 integrity check. Use release metadata bound to the asset and authenticated by the trusted release process; hash alone is not authenticity if attacker can alter both APK and manifest. Verify candidate APK via supported platform mechanisms and let Android package installer perform cryptographic APK and signing compatibility enforcement. Treat pre-install metadata as untrusted until verified. Do not permit unsigned or debug-signed builds to replace production. Reject invalid certificate, wrong package, downgrade, tampered file, unexpected asset, or expired/cancelled download. Restrict redirect handling to documented trusted GitHub distribution origins. Use FileProvider or supported PackageInstaller with narrow URI access; require per-source install permission and standard Android user confirmation. No silent install. Clean temporary files; preserve app data through normal update; test migration and update cancellation. Keep the signing key outside the repository with an encrypted owner-controlled backup; configure protected CI secrets only when authorized. Never print signing secrets. If signing infrastructure is missing, build test APKs but block production publication.

## 9. License and public distribution

Use the exact official PolyForm Noncommercial License 1.0.0 text (do not modify it); SPDX identifier `PolyForm-Noncommercial-1.0.0`. Add owner copyright attribution and a separate `COMMERCIAL_LICENSE.md` describing commercial licensing availability by separate written agreement, without inventing a price or payment contact. The license restricts commercial use and is source-available, not OSI open source. Do not imply that a commercial license automatically collects royalties. Verify third-party dependency license compatibility and retain required notices. Document that contributions must be legally compatible with the owner's planned separate commercial licensing; do not claim copyright ownership of external contributions without an appropriate agreement. If the project will accept third-party contributions, settle the contribution terms before accepting them. Do not misrepresent legal protections as guaranteed.

Public README: features, limitations, screenshots with synthetic data, install/update instructions, permissions, privacy disclosure, abuse-prevention boundaries, supported Android version, known MIUI limits, licensing and security reporting. Include SECURITY.md, privacy notice, changelog, and contribution policy. No real phone numbers, chats, tokens or personal contact names in screenshots.

## 10. Phases and exit gates

| Phase | Deliverable | Exit gate |
|---|---|---|
| P0 | Permission/installer/background feasibility | Normal permission path verified or exact unsupported status documented; actual hardware evidence separate from emulator |
| P1 | Build/toolchain, CI, domain models, Room, migrations | Clean build, unit tests, reproducible dependency setup |
| P2 | Compose screens, onboarding, state, consent and local lock | UI tests; no monitoring before opt-in |
| P3 | Telegram settings, private recipient approval, synthetic notification transport | Unauthorized/group destinations rejected; no credential logging; shared-bot limitation documented |
| P4 | SMS policy and permitted notice adapter | New-only, deny by default, normalization, privacy tests |
| P5 | Call activity policy and permitted platform adapter | Categories, unknown/SIM, activation and permission tests |
| P6 | Durable delivery and retention | Offline/restart/concurrency/revocation tests; no disallowed retry |
| P7 | History, settings and diagnostics | Search, retention, failure status, lock and accessibility tests |
| P8 | Supported background operation, optional reboot startup | Default off; visible stop; hardware tests or explicitly blocked |
| P9 | Secure stable updater | Reject bad signature/package/hash/version; installer consent; update preserves data |
| P10 | Hardening, CI and release documentation | Review findings resolved, license/secret scans, evidence matrix |
| P11 | Physical-device validation and stable release readiness | 24h and 72h tests and all mandatory gates; no invented results |

Each phase: implement, test, review actual diff, update status, commit, PR, verify CI and merge where authorized. Do not introduce optional bot commands, beta channel, export/import or remote administration into the first release. No hidden telemetry. Do not substitute a demo for functionality or mark physical tests passed based on mocks.

## 11. Acceptance matrix (minimum)

- Clean fresh checkout builds using committed wrapper and documented SDK setup; lint and tests pass. No secrets in git history, CI logs or artifacts.
- Onboarding starts disabled; requires explicit consent and approved private recipients. User can inspect and revoke each destination, stop monitoring, delete history.
- Numeric/alphanumeric matching: exact matching, normalization, nonmatching inputs, empty rules, Unicode, synthetic multipart fixtures; protected/authentication content never intentionally relayed. Metadata-only is the safe default; no promise of perfect secret classification.
- New-only call records; every supported category, unknown number, no contact permission, absent SIM, activation boundary. Unsupported types labeled rather than invented.
- Group/channel rejection, unapproved private destination rejection, token invalidation and rotation, multiple approvals, shared bot with sequential pairing. Revoke during queue/retry and verify no later unauthorized send.
- Offline delivery, crash/restart, network ambiguity, rate limit, bounded retries, queue cap, retention and permission loss. No claim of exactly-once delivery.
- Local lock optional and off; settings/history protected when enabled; secrets encrypted, backup exclusions verified; logs do not contain token or raw private content.
- Reboot setting off/on, notification remains visible while active, force-stop respected, MIUI normal battery restrictions documented, screen-off tests. Physical Redmi 24h and 72h tests with synthetic data.
- Updater: no update, stable release, beta ignored, private repository unavailable, interrupted download, wrong package/version/certificate/hash, install permission denied, user cancel, valid update with data migration. Never silently install.
- GitHub: private development, CI green, actual diff reviewed, PR/merge automated within granted permissions, signing and public release gates satisfied before publication.

## 12. Final deliverables

Working source and Gradle project; debug APK for validation; signed production APK only with authorized release signing; release checksums and notes; CI and release workflows; README, architecture, privacy/threat model, setup, security policy, licensing, acceptance matrix; final report listing actual commands, test counts/results, PRs/merges, known limitations, physical tests not run and release blockers. Do not ask the owner to perform routine PR/merge steps. Do not request secrets through a chat transcript. If a human-only operation is unavoidable, document the minimum required action without pretending it happened.

## 13. Official references

- Android runtime permissions: https://source.android.com/docs/core/permissions/runtime_perms
- Android permission reference: https://developer.android.com/reference/android/Manifest.permission
- WorkManager: https://developer.android.com/topic/libraries/architecture/workmanager
- Android app signing: https://developer.android.com/studio/publish/app-signing
- Android Keystore: https://developer.android.com/privacy-and-security/keystore
- Telegram Bot API: https://core.telegram.org/bots/api
- Telegram bot FAQ: https://core.telegram.org/bots/faq
- GitHub releases REST API: https://docs.github.com/en/rest/releases/releases
- PolyForm Noncommercial: https://polyformproject.org/licenses/noncommercial/1.0.0

Verify current API contracts and platform requirements at implementation time. This document is a specification, not evidence that code was built, permissions were granted, or hardware tests passed.
