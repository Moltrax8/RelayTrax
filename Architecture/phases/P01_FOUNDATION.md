# P01 — Modular foundation, persistence and secret vault

Depends on P00 software gate. Owns core domain/data/security and DI composition. No production capture or transport.

## Files

`core/domain/.../model/{Ids,Consent,SafeNotice,Delivery,Authority,Transport,History,Retention,UpdateHistory,Sms,Call,Secret,SecretHandle,Limits,Settings,ThemeMode,LockMethod,LockTimeout,MonitoringState,MonitoringIntent,TokenRecord,PolicyVersions,FieldAad,EventIdentity}.kt`, `.../ports/{MonotonicClock,DispatcherProvider,SettingsStore,ConsentStore,RecipientStore,SmsRuleStore,EventRepository,DeliveryRepository,HistoryStore,UpdateHistoryStore,RetentionStore,SecretVault,FieldCipher,KeyedHasher,AuthorityChangeBus,LocalResetUseCase}.kt` (`Clock` and `IdFactory` are the P00 ports); `core/data/.../db/{RelayDatabase,DatabaseFactory,Entities,Daos,Migrations}.kt`; `.../repository/`; `core/security/.../{KeystoreVault,KeystoreFieldCipher,KeystoreKeyedHasher}.kt`; `app/.../di/AppModule.kt`, `app/src/main/AndroidManifest.xml`, backup rules, `schemas/`.

## Modules introduced

`:core:data` and `:core:security`, both depending only on `:core:domain`. `:core:data` must not depend on `:core:security`; it receives `FieldCipher` and `KeyedHasher` ports injected from `:app`. `:core:security` must not depend on `:core:data`; lock/settings access goes through domain ports.

## Ordered steps

1. Add the shared domain types, typed outcomes, validation and fake clock/dispatchers. Define the P01 repository and security port signatures exactly as listed in `ARCHITECTURE.md` before Room mapping; later phases implement these interfaces and must not widen them. Keep the domain free of Android, Room, HTTP and Compose types. Include the P01 delivery, authority, history, retention and update-history value types so P03/P06/P07/P09 do not need to move or re-declare them.
2. Create the Room schema with foreign keys, unique indexes, encrypted-field envelopes and exported schemas. Store a keyed HMAC (`sender_key_hash`, `chat_id_hash`) for equality/uniqueness; store randomized ciphertext separately for display/decryption. Test transactional rollback and constraints. Use repository mappings.
3. Implement DataStore settings exactly as `ARCHITECTURE.md` defines. Centralize defaults and validation in `Limits.kt`; the default device label is `This device` until the owner edits it. `SettingsStore.update(transform)` performs an atomic validated edit; concurrent writers cannot partially merge sets. A consent change is material when `enabled` changes or the accepted `policyVersion` changes; an idempotent set of the same value does not increment generation. The implicit disabled default has generation 0, policyVersion 0 and `grantedAt = null`; the first enable writes the current policy version. `grantedAt` is the time of the current enable and is `null` while disabled. `RecipientApproval.generation` starts at 1 on first approval and is allocated by the store from the persisted row; callers pass `RecipientApprovalDraft`, never a generation. No generation reuse after revocation.
4. Implement authenticated encrypted storage via Android Keystore: AES-256-GCM, 12-byte nonce, AAD bound to alias/table/row ID, ciphertext envelope `version || nonce || ciphertext`. Define a `FieldAad(alias, table, rowId)` value object so callers cannot forget the binding. The token record and its generation are serialized as the versioned envelope in `ARCHITECTURE.md` and written as one vault value. Distinguish missing, invalidated and corrupted keys. Exclude sensitive files from backup; fail closed and require local reset if unusable. No plaintext fallback.
5. Implement `KeyedHasher` with a separate Keystore-backed HMAC key. Key loss makes encrypted rules/recipients unusable; document the reset path. v1 does not rotate this key.
6. Wire DI, test fakes and a startup migration-failure screen. No destructive fallback. Implement `LocalResetUseCase.resetAll()` behind an explicit typed confirmation: it closes the database, clears DataStore, deletes vault aliases and the encrypted database, then restarts onboarding. It never runs automatically and never falls back to plaintext. Test clean build, migration fixture and backup exclusion.

## Function contracts

| Symbol | Contract |
|---|---|
| `DeviceId.create(ids): DeviceId` | random install-local ID; persist once, not a hardware ID |
| `SettingsStore.observe(): Flow<Settings>` | validated immutable settings, safe defaults; no token |
| `SettingsStore.update(transform: (Settings) -> Outcome<Settings>): Outcome<Settings>` (suspend) | atomic validated read-modify-write; reject invalid retention/labels/regions/call fields/categories/lock states |
| `ConsentStore.get(feature): ConsentSnapshot` (suspend) | default disabled; no implicit consent |
| `ConsentStore.setLocalConsent(feature, enabled, policyVersion): Outcome<ConsentSnapshot>` (suspend) | transactional generation update computed by the store, explicit local action; emits `AuthorityChange.ConsentChanged` on a material change; stale generation unusable |
| `RecipientStore.list(): List<RecipientApproval>` (suspend) | return local approvals including revoked state as needed |
| `RecipientStore.upsertApproval(draft: RecipientApprovalDraft): Outcome<RecipientApproval>` (suspend) | encrypted identity plus HMAC lookup; a matching row is reused even when `draft.id` is null, a non-null `draft.id` must match the identity, re-approval clears `revokedAt`, and the next generation is computed from the persisted row, not from the caller |
| `EventRepository.insertIfAbsent(notice): Outcome<InsertResult>` (suspend) | validated safe metadata only; duplicate identity idempotent; a conflicting payload for the same event identity is `Outcome.Failure` with `FailureKind.CONFLICT` |
| `SecretVault.put(alias, secret): Outcome<Unit>` (suspend) | authenticated encryption, redact failure; never persist plaintext |
| `SecretVault.read(alias): Outcome<SecretHandle>` (suspend) | scoped access; key loss typed; secret not printable; handle closes/zeroizes best-effort |
| `SecretVault.remove(alias): Outcome<Unit>` (suspend) | remove local ciphertext/key when appropriate; no silent fallback |
| `FieldCipher.encrypt(plaintext: ByteArray, aad: FieldAad): Outcome<ByteArray>` | authenticated envelope; no plaintext fallback |
| `FieldCipher.decrypt(ciphertext: ByteArray, aad: FieldAad): Outcome<ByteArray>` | typed corruption/key-loss failure |
| `KeyedHasher.hash(value: String): ByteArray` | HMAC-SHA256 for equality lookup; never a plain unkeyed hash of a phone number or chat ID |
| `AuthorityChangeBus.emit(change)` / `observe(): Flow<AuthorityChange>` | in-process invalidation signal; startup reconciliation covers process death |
| `EventIdentity.sms(rawSender, receivedAt, subscriptionId)` / `EventIdentity.call(deviceId, callLogId)` | deterministic HMAC-SHA256 event ID; repeated callbacks and multipart parts resolve to one event; never log input/output |
| `DeliveryRepository`, `HistoryStore`, `RetentionStore`, `UpdateHistoryStore` | implement the exact interfaces in `ARCHITECTURE.md`; no later method additions without an ADR |
| `LocalResetUseCase.resetAll(): Outcome<Unit>` (suspend) | explicit local reset after key loss or migration failure; no automatic or plaintext fallback |
| `DatabaseFactory.open(): Outcome<RelayDatabase>` (suspend) | migrations explicit; do not wipe user data on failure |

## Tests and exit

P01-01 module dependency/build checks and every P01 port signature matches `ARCHITECTURE.md`; P01-02 schema uniqueness, rollback and migration fixture; P01-03 defaults and concurrent settings update; P01-04 secret round trip, corruption and key loss (instrumented where needed); P01-05 backup exclusions and no plaintext token or raw SMS fields; P01-06 encrypted-field equality/uniqueness uses keyed HMAC, deterministic `EventIdentity` is stable for the same source tuple, recipient re-approval reuses the row, clears `revokedAt` and increments the stored generation exactly once, and no plaintext sender key or chat identity appears in DB, indexes or logs. All applicable software gates pass; instrumentation evidence separately recorded.
