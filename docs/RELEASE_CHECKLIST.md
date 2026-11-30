# Release checklist

A release is the owner's decision. Do none of this without explicit authorization, and never paste a key,
password or token into a chat, issue or log.

## Before tagging

- [ ] `python -I scripts/release-readiness.py` exits 0 (no blocked, not-run or qualified IDs).
- [ ] Every software gate in [ACCEPTANCE_EVIDENCE.md](ACCEPTANCE_EVIDENCE.md) passes and CI is green on `main`.
- [ ] Hardware gates have device evidence (or are listed as known gaps in the release notes).
- [ ] The signing key exists outside the repository with an encrypted owner-controlled backup.
- [ ] `RELAY_RELEASE_CERT_SHA256` equals the SHA-256 of the signing certificate (one to eight lowercase values).
- [ ] Repository public only if the owner wants public updates; see [UPDATE_FORMAT.md](UPDATE_FORMAT.md).
- [ ] `versionCode` is higher than the last release; `CHANGELOG.md` and release notes are written.

## Secrets (repository environment `release`, protected)

`RELAY_KEYSTORE_BASE64`, `RELAY_KEYSTORE_PASSWORD`, `RELAY_KEY_ALIAS`, `RELAY_KEY_PASSWORD`,
`RELAY_RELEASE_CERT_SHA256`. Required reviewers on the environment. No bot token is ever used in CI.

## Run

Push a tag `v*` (or run the workflow manually). The workflow builds a signed release, checks the signer hash,
generates `relaytrax-release.json`, verifies manifest against APK, uploads APK, manifest and checksums, and
re-downloads the published asset to verify it again.

## After

- [ ] Install the published APK over the previous one on the phone; confirm data survives (P09-06).
- [ ] Confirm the in-app update check offers it only after the repository is public.
- [ ] Record the evidence in `docs/evidence/` and `docs/IMPLEMENTATION_STATUS.md`.

## Owner signing key (recorded 2026-11-30)

The production keystore lives outside the repository (`%USERPROFILE%\relaytrax-keys\relaytrax-release-2.jks`, alias
`relaytrax`, RSA 4096, PKCS12). Only its public certificate fingerprint is recorded here:

```text
RELAY_RELEASE_CERT_SHA256=51435eab4aab575fcdea105f1d2a8dfbef15103f684d370e7401d2e4a3b50ea9
```

Build and verify a signed APK on the owner's machine with `.\scripts\sign-release.ps1` (hidden password prompt; the
password is never stored). The first key (fingerprint `a3233c4c…a4167f`) was retired and destroyed on 2026-12-01 before any user installed 0.1.0, and replaced by this one. Releases are signed locally; there is no hosted CI. The keystore and its password must
never enter the repository, logs or any chat.
