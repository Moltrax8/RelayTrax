# ADR 0002 — P01 composition root, Room and DataStore

- Status: Accepted
- Date: 2026-11-30
- Phase: P01

## Context

P01 introduces `:core:data` and `:core:security`, an exported Room schema, DataStore settings and an Android Keystore vault. The architecture requires an explicit local-reset path when a database migration or Keystore key fails. It also requires `:core:data` to depend only on `:core:domain` and to receive `FieldCipher` and `KeyedHasher` from the app composition root.

The architecture does not mandate a dependency-injection framework. Hilt would add generated component wiring and make the asynchronous, fail-closed database open harder to keep explicit in the startup gate.

## Decision

- Use manual constructor injection in `app/.../di/AppModule.kt`. `AppContainer` owns the process-wide `DataStore`, the `DatabaseFactory`, the Keystore cipher/hasher/vault and the in-process `AuthorityChangeBus`. `RelayTraxApplication` owns one container; `MainActivity` observes `AppContainer.startup`.
- Keep the database open explicit. `AppContainer.start()` awaits `DatabaseFactory.open()` and publishes `Opening`, `Ready` or `Failed`. A failure stays failed and shows the migration-failure screen; no automatic retry and no destructive Room fallback.
- Implement `LocalResetUseCase` in `AppContainer`. The screen requires the typed confirmation `RESET`; the reset closes the database, clears DataStore, deletes vault files and both Keystore keys, deletes the encrypted database, and re-runs startup.
- Use Room 2.8.5 with KSP 2.3.14 and the Room Gradle plugin. Export schemas to `core/data/schemas`. Migrations are explicit in `core/data/.../db/Migrations.kt`; P01 has no migration because schema version 1 is the initial schema.
- Use DataStore Preferences 1.3.0 for non-secret settings only. `SettingsStore.update` performs a single `DataStore.edit` so concurrent writers cannot partially merge sets; rejected transforms abort the edit and write nothing.
- Use coroutines 1.11.0. `:core:domain` exposes `Clock`, `IdFactory`, `MonotonicClock` and `DispatcherProvider`; production supplies Android dispatchers from the app module.
- JVM tests use Robolectric 4.18.1 for Room and DataStore. Android Keystore tests are instrumented and run on the target device; a software Keystore is never substituted in production code.

## Consequences

- Adding a new repository or worker requires editing `AppContainer` (or a later dedicated module) instead of relying on annotation processing.
- The startup gate can render a typed migration/key failure before any repository is used.
- Room and DataStore types are visible to `:app` because it is the composition root; `:core:data` still does not depend on `:core:security`.
- Instrumented Keystore tests must be run on the Redmi Note 9S before P01 is marked device-verified. JVM results alone do not establish Keystore behavior.
