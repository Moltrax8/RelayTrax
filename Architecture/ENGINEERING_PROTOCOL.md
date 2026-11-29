# Engineering and GitHub execution protocol

## Definition of ready (before writing phase code)

A phase is ready only when all of the following are true. If any item is missing, fix the specification and add the test expectation first; do not invent behavior in code.

- The phase file, its prerequisites and every acceptance ID have been read.
- Every type, port and function contract used by the phase exists in `ARCHITECTURE.md` or the phase file, with no unresolved TBD, and appears in the type introduction map at or before the phase.
- The phase's module is in the module-introduction order and the dependency DAG stays acyclic.
- Permission, manifest, foreground-service, backup and notification impacts are identified.
- Room schema, indexes, foreign keys, migration and deletion behavior are specified.
- Input bounds, retry/lease/expiry values and failure taxonomy are specified.
- Security/privacy review points are identified: secrets, HMAC lookup, redaction, token generation, authorization generations, destination policy.
- Test fixtures are synthetic, deterministic and use fake clocks/dispatchers/transports.
- The phase does not duplicate an existing architecture document or contradict a shared contract.

## Per-phase checklist (mandatory)

1. Read the phase, dependency contracts and acceptance IDs; inspect current HEAD/status, existing tests, CI, open PRs, branch protection and rules. Verify the correct owner/repo. Preserve unrelated changes.
2. Create `phase/pNN-short-name` from up-to-date `main`. Add or update an ADR for any deliberate contract deviation. Define exact files and tests before implementing.
3. Implement in phase step order: domain first, adapters second, UI last. No TODO placeholders or disabled tests in shipped paths; synthetic adapters are explicitly labeled test-only.
4. Run targeted tests, then the full applicable build/lint/unit checks. Device tests only when available; record the actual model/build and result. No production private data in test artifacts.
5. Review the actual diff for logic, concurrency, privacy, credentials, migrations, dependency boundaries, input bounds, backup rules and tests. Fix and rerun failures. Update status and acceptance matrix with evidence.
6. Commit logical changes, push, create PR, inspect checks and reviews. Resolve permitted conflicts; squash merge only if authorized and all required checks/approvals are satisfied. Delete the merged branch if allowed. Verify `main` HEAD and rerun required post-merge checks. Do not bypass protections, fake reviews, force-push shared history, or weaken required approvals.
7. Move to the next phase only after the software gate; record any independent external blocker. No public release until the final gate. Use autonomous operations through authorized GitHub tools/CLI; do not ask the owner to perform routine Git operations.

## Review checklist for every PR

- Domain has no Android, Room, HTTP or Compose types.
- No cyclic module dependency; `:core:delivery` uses the domain transport and repository ports, not `:core:telegram` or `:core:data`.
- No plaintext token, chat ID, phone number, sender key or SMS content in Room, DataStore, logs, test output or crash text.
- Encrypted equality/uniqueness uses a keyed HMAC, never randomized ciphertext.
- Token and token generation are written atomically; stale generations are cancelled or made ambiguous at startup.
- Consent, approval, token and policy generations are re-checked at dequeue and immediately before dispatch.
- Multi-recipient fan-out is transactional and all-or-nothing; queue cap is enforced; ambiguity is distinct from `SENT`.
- Retry, lease, expiry and attempt bounds are enforced; no busy loop; cancellation propagates.
- Permissions are standard, declared, requested explicitly and denied safely; no fallback to default SMS/dialer, accessibility, notification scraping, root or hidden APIs.
- Updater checks hash, package, version, size, redirect origin and expected signer; no trust-on-first-use; no silent install.
- Backup exclusion and log redaction are tested.
- Architecture docs are updated in place; no duplicate `docs/ARCHITECTURE.md` or phase copy.

## Verification commands (adapt to actual module names)

Windows `gradlew.bat`; Linux/macOS `./gradlew`. Record wrapper version, exact command and result. Typical: `:app:assembleDebug`, `testDebugUnitTest`, `lintDebug`, `:core:domain:test`, `connectedDebugAndroidTest`. Discover actual task names with `gradlew tasks`; do not assume.

- Clean CI: `./gradlew --no-daemon clean build lint test` (or the discovered equivalent) on a pinned JDK/SDK.
- Room schema: export schemas, run migration tests, and fail CI if the exported schema changes without a committed migration.
- Secret scan: run a repository working-tree and history scan before release; redact diagnostics.
- Do not run live Telegram or personal-device tests in public CI. Use fixtures/mock server.
- Check dependency licenses and required notices; no incompatible dependency.
- No screenshots or artifacts with real data.

## External blockers

If GitHub access, signing key, independent review, device USB authorization, permission approval, install confirmation or real hardware is missing, record what is missing and the minimum human action. Do not solicit secrets in chat. Continue unrelated work without claiming blocked work passed. Never change repository visibility without confirmed permission; private-to-public is intended only after all release gates pass. No weakening platform permissions, stealth behavior, root/accessibility workarounds, or remote control.

Android 10 restricted-permission denial is a product feasibility blocker, not a reason to bypass the platform. Record the exact capability, target build, installer path and observed result. If SMS or call-log permission cannot be granted through the normal user-approved path, mark the feature unsupported and stop that production scope.

## Evidence template

Store in `docs/evidence/Pnn.md` with sanitized logs or links. Include: phase / spec version / start HEAD / finish HEAD / PR / merge SHA / status / date; changed modules; acceptance IDs; exact commands and result counts; negative test evidence; physical device OS and MIUI if actually tested; failures and limitations; security/privacy review; next phase prerequisites. Distinguish PASS, FAIL, BLOCKED, NOT_RUN. A skipped test is not PASS. Record an actual release artifact digest and signing fingerprint only after verification.

## Coding standards

Kotlin immutable data types, structured concurrency, cancellation propagation, no main-thread I/O, no token logging, no broad exception swallowing, bounded inputs and retries. Injectable clocks, dispatchers and transports. Room transactions for coupled writes, explicit migrations and schema export. UI state via `StateFlow`; one-shot navigation/errors separated from durable state. No disabled tests to obtain green CI. Treat external network and installer responses as untrusted. Pin dependency versions and record the toolchain. Document public API and failure semantics.

## Repository bootstrap

The repository is private under the authenticated owner namespace, with `main` as the integration branch. Enable branch protection when the repository plan supports it; if it does not, record the limitation and still use phase branches, required checks and review by convention. The initial commit contains this architecture package, a minimal root README and ignore rules only. Do not commit signing keys, tokens, device data, build outputs or local IDE files. Enable least-privilege Actions permissions; release jobs use a protected environment and owner-authorized signing secrets. Do not create duplicate architecture copies during bootstrap, and do not reintroduce the superseded v1 brief; it remains only in git history at baseline commit `0be27d4`.
