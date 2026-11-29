# P10 — Integration, security review, CI and documentation

Depends on P09 software gate. Owns release-quality automated verification and documentation. Do not weaken any previous gates.

## Files

`.github/workflows/{ci,release}.yml`, `docs/{THREAT_MODEL,PRIVACY,SETUP,DEVICE_COMPATIBILITY,TELEGRAM_SETUP,MIUI_GUIDE,UPDATE_FORMAT,RELEASE_CHECKLIST,ACCEPTANCE_EVIDENCE,IMPLEMENTATION_STATUS}.md`, `docs/evidence/Pnn.md`, `README.md`, `LICENSE`, `COMMERCIAL_LICENSE.md`, `SECURITY.md`, `CONTRIBUTING.md`, `CHANGELOG.md`, `AGENTS.md`, `scripts/{generate-release-manifest.py,verify-release-artifact.py}`, `core/domain/.../diagnostics/{DiagnosticSanitizer,SafeDiagnostic}.kt`, `core/delivery/src/test/.../scenario/{SyntheticScenarioHarness,SyntheticCase,ScenarioResult}.kt`.

`DiagnosticSanitizer` and `SafeDiagnostic` are runtime domain types in `:core:domain`. `SyntheticScenarioHarness`, `SyntheticCase` and `ScenarioResult` are test-only and never ship. `ReleaseMetadata`, `ReleaseManifestGenerator` and `ReleaseArtifactVerifier` are build-time tool contracts implemented by the two Python scripts; P09 creates the scripts and P10 hardens, tests and wires them into CI. Their Python signatures mirror the table and emit/validate the same JSON schema. They are not runtime modules, and the app must never trust a downloaded manifest or APK merely because a script accepted it.

Do not create `docs/ARCHITECTURE.md`, any copy of `Architecture/`, or reintroduce the superseded v1 brief. `README.md` and implementation docs link to `Architecture/START_HERE.md`, `Architecture/ARCHITECTURE.md` and the phase files. `docs/ACCEPTANCE_EVIDENCE.md` is only a thin index that links each acceptance ID to its phase evidence file under `docs/evidence/Pnn.md`; it is not a second evidence store and must not copy results.

## Ordered steps

1. Run a clean build and the complete module unit/lint/instrumented suites where available. Add synthetic end-to-end flows: onboarding -> approved recipient -> permitted notice -> offline queue -> acknowledged send -> history; revoke and stop negative path; updater negative path.
2. Review actual code and merged phase diffs for permission bypass, secret leaks, unsafe destinations, stale authorization, concurrency, data loss, unbounded queues, URI scope, signer trust and privacy. Fix defects; regressions need tests. No real communications in fixtures.
3. Verify the dependency graph, pinned wrapper/catalog, licenses and required notices. Run a secret scan over the working tree and repository history within the authorized repo. Redact diagnostic output. Ensure backup exclusions and no raw SMS/OTP storage/transport.
4. Implement CI with least privilege. `ci.yml`: `contents: read`, pinned JDK/SDK, Gradle cache, clean build/test/lint, Room schema export diff check, pinned `gitleaks` working-tree and history scan, report/artifact retention. `release.yml`: `contents: write`, protected `release` environment, tag or manual dispatch, owner-authorized signing secrets, release build, signer verification with `RELAY_RELEASE_CERT_SHA256`, manifest generation, artifact verification and GitHub release upload. Release build fails if signing or expected signer hash is missing. No real bot token in CI.
5. Write docs with exact installation and limitations. Use the exact official PolyForm Noncommercial License 1.0.0 text (do not modify it); SPDX `PolyForm-Noncommercial-1.0.0`. Source-available, not OSI open source. Add owner copyright attribution and `COMMERCIAL_LICENSE.md` describing commercial licensing by separate written agreement, without inventing a price or payment contact. Review dependency and contribution terms; no promise of automatic royalties.
6. Produce acceptance evidence and a blocker report. Resolve mandatory software failures before P11. Verify P10-07: canonical docs are not duplicated and all links resolve.

## CI and release contract

| Item | Contract |
|---|---|
| CI trigger | push to `main`, pull request; no secrets on pull requests from forks |
| CI commands | checkout with `fetch-depth: 0` for the history scan; discovered Gradle tasks for clean build, unit tests, lint, Room schema check, secret scan |
| CI artifacts | test reports and debug APK only; retention 7 days; no personal data |
| Release trigger | tag `v*` or manual dispatch on protected `release` environment |
| Release permissions | `contents: write` only in release job; least privilege elsewhere |
| Signing secrets | `RELAY_KEYSTORE_BASE64`, `RELAY_KEYSTORE_PASSWORD`, `RELAY_KEY_ALIAS`, `RELAY_KEY_PASSWORD`, `RELAY_RELEASE_CERT_SHA256`; never printed or committed |
| Release assets | signed APK, `relaytrax-release.json`, SHA-256 checksums, release notes |
| Signing key | outside repository, owner-controlled encrypted backup; missing key blocks release |
| Public updater | only after repository is public and P11-06/07 authorize publication |

## Function / verification contracts

| Symbol | Contract |
|---|---|
| `SyntheticScenarioHarness.run(case: SyntheticCase): ScenarioResult` | deterministic fake clock, mock transport, sanitized evidence; test-only |
| `ReleaseManifestGenerator.generate(apk: Path, metadata: ReleaseMetadata): ReleaseManifest` | actual size/hash/package/version/minSdk; reject mismatched metadata or package; build tool, not runtime trust |
| `ReleaseArtifactVerifier.verify(apk: Path, manifest: ReleaseManifest, trust: SignerTrust): VerificationReport` | fail closed on mismatched version/package/size/signer/hash; actual artifact evidence |
| `ReleaseArtifactVerifier.verifyPublished(asset: Path, expected: ReleaseManifest, trust: SignerTrust): VerificationReport` | recheck the exact release asset bytes/size/hash/version/package/signing identity before publication and after upload; block update readiness on mismatch; build tool, used by P11 release evidence |
| `DiagnosticSanitizer.sanitize(failure: Failure): SafeDiagnostic` | allowlisted fields only, bounded values, no token/raw communications |

```kotlin
data class SyntheticCase(val id: String, val feature: Feature, val scenario: String) // id/scenario 1..128 characters
data class ScenarioResult(val caseId: String, val passed: Boolean, val safeDetail: String?) // safeDetail 1..256 characters
data class ReleaseMetadata(
  val versionCode: Int, // > 0
  val versionName: String, // 1..64 characters
  val minSdk: Int, // >= 29
  val changelog: String, // 1..4,000 characters
  val releasedAt: Instant
)
data class SafeDiagnostic(val code: String, val message: String) // 1..64 / 1..256 characters, allowlisted
```

## Tests and exit

P10-01 full clean CI; P10-02 synthetic end-to-end and negative paths; P10-03 threat-model review and regression tests; P10-04 license/secret/backup checks; P10-05 release workflow permission/signing checks; P10-06 docs and evidence verified; P10-07 canonical architecture docs not duplicated, links resolve, no conflicting spec copy, and every phase's referenced type/port resolves in the introduction order with no unresolved TBD. All software gates pass; no unverified production claim.
