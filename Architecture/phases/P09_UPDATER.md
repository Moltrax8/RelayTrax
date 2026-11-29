# P09 — Secure stable-only GitHub APK updater

Depends on P08 software gate. Owns release manifest, update UI, download, verification and Android user-confirmed install. No silent installation, no beta, no embedded GitHub token.

## Files

`core/domain/.../model/{ReleaseManifest,ReleaseCandidate,InstalledIdentity,VerifiedApk,InstallHandoff,DownloadedApk,UpdateDecision,SignerTrust,VerificationReport}.kt`, `core/domain/.../ports/{ReleaseSource,PackageVerifier,InstallLauncher}.kt`, `core/domain/.../policy/UpdatePolicy.kt`, `core/update/.../{GitHubReleaseSource,ReleaseManifestParser,ApkDownloader,AndroidPackageVerifier,UpdateCoordinator}.kt`, `core/data/.../repository/RoomUpdateHistoryStore.kt`, `app/.../feature/updates/{UpdateViewModel,UpdateDialog}.kt`, `app/.../install/AndroidInstallLauncher.kt`, `app/src/main/AndroidManifest.xml`, FileProvider config, `docs/UPDATE_FORMAT.md`, `scripts/generate-release-manifest.py`, `scripts/verify-release-artifact.py`.

## Modules introduced

`:core:update`, depending only on `:core:domain`. `ReleaseSource`, `PackageVerifier` and `InstallLauncher` are domain ports; the `core/update` files are implementations. `InstallLauncher` is implemented with Android APIs in `:app`; no Android type crosses into the domain contract. The two `scripts/` files are build-time release tooling, not runtime modules: `generate-release-manifest.py` writes the manifest and `verify-release-artifact.py` rechecks the published bytes. P10 owns their contracts and wires them into CI; the app never invokes or trusts them.

## Ordered steps

1. Define the stable release manifest as a JSON asset named `relaytrax-release.json`:
   ```json
   {
     "schema": 1,
     "packageName": "com.moltrax.relaytrax",
     "versionCode": 10000,
     "versionName": "1.0.0",
     "minSdk": 29,
     "assetName": "relaytrax-1.0.0.apk",
     "sizeBytes": 12345678,
     "sha256": "64 lowercase hex characters",
     "releasedAt": "2026-11-29T12:00:00Z",
     "changelog": "bounded plain text"
   }
   ```
   The manifest is bound to the fixed owner/repo and trusted release process. The APK signing identity is the authenticity anchor; a hash alone is not sufficient. The manifest is strict: required fields, no unknown top-level fields, `schema=1`, size 1..150 MiB, changelog 1..4,000 characters, `packageName` 1..255 characters matching a dotted Java package name and equal to the installed package during verification, `versionName` 1..64 characters, `minSdk >= 29`, asset name matching `^relaytrax-[0-9A-Za-z._-]+\.apk$` with no path separators, `releasedAt` ISO-8601 UTC.
2. Implement release lookup on app open (6-hour cache) and manual bypass. Use `GET https://api.github.com/repos/<owner>/RelayTrax/releases?per_page=20` with `Accept: application/vnd.github+json`, `X-GitHub-Api-Version: 2022-11-28`, no auth. Ignore drafts and prereleases; compare integer `versionCode`, not tag strings. For the newest stable release, download `relaytrax-release.json`, enforce the 64 KiB cap and parse it with `ReleaseManifestParser`; reject malformed/oversized metadata and ambiguous assets. Build `ReleaseCandidate` with `packageName` and `minSdk` copied from the parsed manifest, and `downloadUrl` only from the validated GitHub asset URL whose name matches the manifest, never from a manifest-supplied URL. HTTPS only; restrict redirects to `api.github.com`, `github.com`, `objects.githubusercontent.com` and `release-assets.githubusercontent.com`, maximum 5. A private-repository 403/404 is "updates unavailable", not a crash.
3. Implement streaming download to an app-private temporary file, maximum 150 MiB, byte-count and SHA-256 verification, progress/cancel, free-space check (size + 50 MiB), and partial-file cleanup on failure. Do not open the downloaded APK before verification.
4. Implement independent verification: expected asset/hash/size, package name, strictly higher version, `minSdk` compatibility against the device API level, and trusted signing identity. Read the APK signer set with `PackageManager` signing APIs and compare every certificate SHA-256 to the injected `SignerTrust.expectedSha256`; the candidate signer set must also equal the installed signer set. Release builds fail if the expected signer hash is absent; debug builds use the debug signer set and `allowDebugSigner = true`. No debug-signed release replacement, no downgrade, no trust-on-first-use from downloaded metadata. v1 rejects an unexpected signer; document that key loss requires uninstall/reinstall and data loss. Certificate rotation is out of scope for v1.
5. Implement the update dialog with version, changelog, size, date, download progress, dismiss and manual retry. Declare `REQUEST_INSTALL_PACKAGES`. Check `canRequestPackageInstalls()` and open the standard unknown-apps settings if needed. Launch the normal user-confirmation installer with a narrow FileProvider URI and `FLAG_GRANT_READ_URI_PERMISSION`. Distinguish launched, cancelled and denied through `InstallHandoff`; confirm installed only by reconciling the actual installed version on next start.
6. Test interrupted download, cleanup, tamper, wrong repo, redirect, size cap, malformed metadata, wrong package/version/hash/signer, install denial/cancel, and a successful debug-to-debug test update preserving data. Production signing must be authorized; never commit a key or print a secret. No public update claim while the repository is private.
7. Document the signer source and rotation policy. The release build reads `RELAY_RELEASE_CERT_SHA256` from Gradle/CI as a comma-separated set of lowercase 64-character SHA-256 values (one to eight certificates), normalizes and validates every entry, and injects `SignerTrust(expectedSha256, allowDebugSigner = false)`; a missing or malformed value fails the release build. The debug variant injects the debug certificate set with `allowDebugSigner = true`. No expected signer is derived from the downloaded APK or from the first installed update.

## Function contracts

| Symbol | Contract |
|---|---|
| `ReleaseSource.fetchStable(force): Outcome<ReleaseCandidate?>` (suspend) | fixed repo, cache, stable-only, fetches and parses the release manifest asset, bounded response |
| `ReleaseManifestParser.parse(bytes): Outcome<ReleaseManifest>` | strict schema `schema=1`, integer versions, known asset/hash/size/package/version-name limits, no unknown top-level fields |
| `UpdatePolicy.evaluate(installed: InstalledIdentity, candidate: ReleaseCandidate, deviceApiLevel: Int): UpdateDecision` | package match, strictly newer version, `candidate.minSdk <= deviceApiLevel`; no downgrade |
| `ApkDownloader.download(candidate, onProgress): Outcome<DownloadedApk>` (suspend) | bounded stream, cancellation and cleanup |
| `PackageVerifier.verify(apk, manifest, installedIdentity, trust: SignerTrust): Outcome<VerifiedApk>` (suspend) | hash, package, version, size and signer-set checks against build-time trust; no unverified handoff |
| `InstallLauncher.canRequestInstall(): Boolean` | supported platform permission status |
| `InstallLauncher.launch(verifiedApk): Outcome<InstallHandoff>` (suspend) | explicit local confirmation, scoped URI, no silent install |
| `UpdateCoordinator.checkOnLaunch()` (suspend) | nonblocking cached lookup, no auto download; records `UpdateHistoryItem` outcomes |
| `UpdateCoordinator.reconcileInstalledVersion()` (suspend) | confirm real version after restart, not installer launch alone; records `UpdateHistoryItem` |

## Tests and exit

P09-01 no update/new stable/prerelease/private/error; P09-02 malformed metadata/wrong repo/redirect/size cap/manifest fetch; P09-03 corrupted/interrupted/cancelled download cleanup; P09-04 wrong hash/package/version/signer set rejected and `minSdk` above the device API rejected; P09-05 install denial/cancel/valid handoff; P09-06 actual compatible APK update with database preservation (instrumented/device). Software tests pass; actual install and production signing are separate release gates; P09-07 expected signer source and rotation policy documented, comma-separated signer set validated, release build fails without expected signer hash, verifier uses injected `SignerTrust`, no trust-on-first-use. All software gates pass.
