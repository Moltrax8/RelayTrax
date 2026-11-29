# ADR 0001 — P00 toolchain and build targets

- Status: Accepted
- Date: 2026-11-29
- Phase: P00

## Context

P00 must pin a compatible stable Android toolchain, record exact versions, and choose `minSdk`, `compileSdk` and `targetSdk` before any product code. The target device is a Redmi Note 9S on Android 10/API 29. The reference specification default is `targetSdk 35`; a newer stable `compileSdk` is allowed when this ADR records it.

## Decision

| Item | Version / value |
|---|---|
| JDK runtime | Eclipse Temurin 21.0.11+10 (LTS) |
| Java bytecode target | 17 |
| Gradle | 9.7.0 |
| Android Gradle plugin | 9.3.1 |
| Kotlin Gradle plugin | 2.4.21 |
| Kotlin Compose compiler plugin | 2.4.21 |
| Compose BOM | 2026.11.01 |
| AndroidX Activity Compose | 1.13.0 |
| AndroidX Lifecycle | 2.11.1 |
| AndroidX Core KTX | 1.19.1 |
| JUnit | 4.13.2 |
| `minSdk` | 29 |
| `compileSdk` | 37.1 (API 37, minor 1) |
| `targetSdk` | 35 |
| SDK Build Tools | 37.0.0 |
| Application ID (release) | `com.moltrax.relaytrax` |
| Application ID (debug) | `com.moltrax.relaytrax.debug` |

AGP 9.3.1 is the latest stable AGP inside Kotlin 2.4.21's fully supported range (AGP 8.5.2–9.3.1). Gradle 9.7.0 is the maximum fully supported Gradle version for Kotlin 2.4.21 and satisfies AGP 9.3.1's minimum. The build uses AGP's built-in Kotlin support; the Compose compiler plugin is the only Kotlin compiler plugin applied in P00.

`compileSdk 37.1` is a stable platform installed on the build machine and supported by AGP 9.3.1. It was raised from the original `36` value after the pinned AndroidX and Compose releases (Compose BOM 2026.11.01, `androidx.core` 1.19.1, Lifecycle 2.11.1) declared `minCompileSdk=37` / `minCompileMinorSdk=1` in their AAR metadata; compiling against 36 failed `:app:checkDebugAarMetadata`. The minor-SDK form is expressed with `compileSdk = 37` and `compileSdkMinor = 1`. `targetSdk 35` keeps the reference behavior for the Android 14+/15 foreground-service contract. This is not a claim that API 36/37 behavior changes are exercised; P08 and P10 must test the pinned target behavior on the target and emulator.

## Consequences

- The Gradle wrapper and version catalog are part of the P00 change set; local SDK paths and signing material are not committed.
- Java and Kotlin bytecode target 17 while the build runs on JDK 21.
- P00 does not enable shrinking or minification.
- The target Redmi hardware gate was mandatory and passed in P00. Emulator results alone would not establish restricted-permission support.
- Any later toolchain change requires a new ADR and a full clean build/test run.
