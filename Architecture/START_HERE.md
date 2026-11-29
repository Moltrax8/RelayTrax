# RelayTrax — executable modular engineering plan

Version 2.5 | English | Specification, not implemented code

## Agent entry point

Read this file, `ARCHITECTURE.md`, `ENGINEERING_PROTOCOL.md`, and `ACCEPTANCE_MATRIX.md`. Read the next phase file in full before changing code. Implement and verify one phase at a time.

`Architecture/` is the canonical specification. Keep exactly one copy: edit these files in place, and make implementation docs link here. Do not create `docs/ARCHITECTURE.md`, versioned copies, duplicate phase files, or reintroduce the superseded v1 brief; that brief is preserved only in git history at baseline commit `0be27d4`. Function names and paths below are proposed implementation contracts; changes require an ADR, updated tests and a documented rationale. Do not produce empty stubs and call a phase complete.

## Target

Redmi Note 9S, Android 10/API 29, MIUI 12.0.3, unlocked bootloader, non-rooted. Native Kotlin, Compose Material 3, English UI, direct Telegram Bot API, no backend, manually installed APK, stable GitHub updater. Multiple locally approved private recipients and multiple devices with a shared bot are supported, subject to sequential pairing and local-only authority. No historical import. Monitoring disabled and boot startup disabled by default. Optional app lock. Retention 30 days by default, adjustable. No beta channel, import/export or remote administration in v1. Source-available PolyForm Noncommercial 1.0.0 plus separate commercial licensing.

Privacy boundary inherited from the original plan: owner-controlled, explicit local consent, visible monitoring and stop, approved destinations, metadata-only SMS notices (no raw SMS, OTP or recovery credentials), minimized call summaries with opt-in additional permitted fields. No hidden collection or permission bypass. The owner's original preference to include OTPs is not implemented. Synthetic fixtures only for automated tests.

## Code-readiness decision

This package is ready to start P00, but it is not evidence that the product is feasible on the target device. The critical go/no-go is Android 10's hard restriction on `RECEIVE_SMS` and `READ_CALL_LOG`: a sideloaded app may be denied those permissions even after a runtime dialog. P00 must prove the normal user-approved installation and permission path on the actual Redmi. If either capability is denied, record the feature as `UNSUPPORTED`, stop that production scope, and re-scope or stop the release; do not hijack the default SMS/dialer role, scrape notifications, use accessibility, root, hidden APIs, or OEM back doors. Software phases may continue while the hardware gate is blocked, but no phase may claim production support without the gate.

Version 2.5 closes the implementation-readiness gaps found in the full architecture review. It makes every blocking persistence, network and security port `suspend`, removes the `:core:delivery` dependency on `:core:data`, fixes recipient-approval generation ownership with `RecipientApprovalDraft`, makes the call-log watermark a single `SettingsStore`-backed value, adds explicit `AMBIGUOUS` resolution, bounds external metadata, removes duplicated diagnostic state, and types the P11 release gate with `AcceptanceStatus`, `AcceptanceRecord` and `ReleaseRequirements`. Version 2.4 closed the remaining cross-phase contract gaps: P01 owns the settings enums (`ThemeMode`, `LockMethod`, `LockTimeout`) because `Settings` needs them; P03 introduces the canonical `NoticeFormatter` with the transport port so synthetic delivery and the P04/P05 previews share one formatter; P01 owns the shared repository interfaces, P05 adds the watermark store, P06 adds the authority provider, and P07 implements the retention store and worker; P04 introduces the platform event stream with the SMS variant and P05 adds the call variant; P06 owns explicit manual retry and single cancellation; P09 checks the device API level and a comma-separated signer set; and P10/P11 have concrete verification and release-gate types. Version 2.3 completed the per-phase readiness audit; version 2.2 closed the earlier contract gaps and removed the superseded v1 brief so there is exactly one specification.

If a coding agent finds an unresolved ambiguity, missing contract, contradictory default, or unbounded input, fix the specification and add a test expectation before writing the implementation. Do not invent a silent third behavior.

## Phase order

| Phase | File | Main outcome | Prerequisites |
|---|---|---|---|
| P00 | phases/P00_FEASIBILITY.md | SDK/bootstrap and device feasibility | none |
| P01 | phases/P01_FOUNDATION.md | Modules, types, persistence, secret vault | P00 software gate |
| P02 | phases/P02_CONSENT_UI.md | Onboarding, consent, app lock | P01 |
| P03 | phases/P03_TELEGRAM.md | Bot validation, local pairing, synthetic test | P02 |
| P04 | phases/P04_SMS_POLICY.md | Sender rules and safe new-event notices | P03 |
| P05 | phases/P05_CALL_POLICY.md | Call policy and minimized summaries | P04 |
| P06 | phases/P06_DELIVERY.md | Durable queue, retries, authorization | P05 |
| P07 | phases/P07_HISTORY_SETTINGS.md | History, settings, retention | P06 |
| P08 | phases/P08_BACKGROUND.md | Visible lifecycle, boot option, diagnostics | P07 |
| P09 | phases/P09_UPDATER.md | Secure stable-only updater | P08 |
| P10 | phases/P10_HARDENING.md | Integration, security, CI, docs | P09 |
| P11 | phases/P11_RELEASE.md | Real-device evidence and release | P10 |

P04/P05 implement pure policy and synthetic adapter contracts; production event intake remains disabled until P08 wiring and a verified permission/consent gate. If a real-device gate is blocked, record it separately from software gates. Continue independent safe engineering; never mark the hardware gate passed or publish a production release with an unresolved mandatory gate. No phase may merge with a failing applicable software gate.

## Repository and documentation rules

- The private repository is owned by the authenticated owner namespace and starts private. Do not change visibility without explicit owner authorization after P11 gates.
- Use `main` as the integration branch. Enable branch protection where the repository plan supports it; otherwise record the limitation and still use phase branches, required checks and review by convention. Work on `phase/pNN-short-name`; never force-push shared history.
- `Architecture/` is canonical. `docs/` holds implementation evidence, privacy/threat-model, setup, compatibility and release notes. Link to `Architecture/`; never fork its content.
- Create `docs/IMPLEMENTATION_STATUS.md` from `STATUS_TEMPLATE.md` before P00. It records actual repository state, not agent memory.
- Every phase writes `docs/evidence/Pnn.md` using the evidence template in `ENGINEERING_PROTOCOL.md`. A phase is not complete without its evidence file.
- Commit the Gradle wrapper and version catalog. Keep signing keys and tokens out of the repository and CI logs.

## Status protocol

Each phase has status NOT_STARTED, IN_PROGRESS, SOFTWARE_VERIFIED, BLOCKED or VERIFIED, plus separately tracked hardware gate status. Record baseline HEAD, PR, merge SHA, commands, test counts, failures, unresolved limitations and evidence location. Resume from actual repository state, not an agent's memory. Read the acceptance matrix before each PR. P11 requires all applicable release gates verified.

## Start prompt to coding agent

You are the autonomous lead engineer for RelayTrax. Read this entire package, follow the phase order and implement actual working code. Inspect GitHub identity and repository before changes. Use authorized access to create a private repository if absent, branches, commits, pushes, PRs, CI review, and permitted squash merges yourself. Do not ask the owner to perform routine Git operations. Respect permissions and independent approvals. Follow ENGINEERING_PROTOCOL.md, write evidence for every gate, never invent test results, and continue independent work if external prerequisites block a specific gate. No raw SMS or authentication-secret forwarding, stealth, root workarounds or historical collection. At completion, deliver source, test evidence, APK artifacts as authorized, documentation, and a precise blocker report.
