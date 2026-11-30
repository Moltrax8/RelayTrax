# Update format, signer trust and rotation policy

RelayTrax updates itself only from **stable GitHub Releases of `Moltrax8/RelayTrax`**. It never
installs silently: after a verified download it opens the Android installer and the user confirms.

## What a release contains

Exactly two assets on a non-draft, non-prerelease release:

| Asset | Rule |
|---|---|
| `relaytrax-release.json` | the manifest below, at most 64 KiB |
| `relaytrax-<version>.apk` | name must equal `assetName`; at most 150 MiB |

The app picks the release from GitHub's list (newest stable first), never from the tag text.
Download addresses come from GitHub's asset list and must start with
`https://github.com/Moltrax8/RelayTrax/releases/download/`; the manifest cannot supply one.
Redirects are followed only to `github.com`, `api.github.com`, `objects.githubusercontent.com`
and `release-assets.githubusercontent.com`, over HTTPS, at most five hops.

## Manifest (`schema` 1)

Exactly these keys, no others; numbers must be JSON numbers, not strings.

```json
{
  "schema": 1,
  "packageName": "com.moltrax.relaytrax",
  "versionCode": 10001,
  "versionName": "1.0.1",
  "minSdk": 29,
  "assetName": "relaytrax-1.0.1.apk",
  "sizeBytes": 4194304,
  "sha256": "<64 lowercase hex>",
  "releasedAt": "2026-11-29T12:00:00Z",
  "changelog": "What changed."
}
```

`scripts/generate-release-manifest.py` writes it from the built APK and refuses values the app
would reject. `scripts/verify-release-artifact.py` re-checks manifest and APK together before
publishing. Both use only the Python standard library and read no secrets.

## What the app checks before offering the installer

1. Size and SHA-256 of the downloaded file (the hash only detects a download that differs from
   what was published; it is **not** the trust anchor).
2. The package equals the installed package, and the version is strictly higher (no downgrade).
3. `minSdk` is not above the phone's Android version.
4. **Signer:** every signing certificate of the APK has a SHA-256 in the build's expected set,
   and the APK's signer set equals the installed app's signer set.

## Where the expected signer comes from

Only the build. `RELAY_RELEASE_CERT_SHA256` (Gradle property or environment variable) holds one
to eight comma-separated lowercase SHA-256 values. It is normalised, validated, and compiled in.
`assembleRelease`, `bundleRelease` and `packageRelease` fail if it is missing or malformed.
Debug builds trust the local debug certificate and set `allowDebugSigner = true`. Nothing is ever
learned from the downloaded APK or from a previously installed update (no trust on first use).

A debug build has package `com.moltrax.relaytrax.debug`, so it correctly refuses the release
manifest as a package mismatch.

## Rotation policy (v1)

An APK signed by any other certificate is rejected. Certificate rotation is out of scope for v1.
If the signing key is lost, the app must be uninstalled and reinstalled, which deletes its local
data. Keep the production key offline and never commit it or print it.

## Status

Software checks are covered by tests. A real install over an existing install, with the
database preserved, and production signing are separate release gates not yet run on a device.
Do not advertise updates publicly while the repository is private: the app then reports
"Updates are unavailable".
