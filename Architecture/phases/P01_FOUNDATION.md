# P01 — Modular foundation, persistence and secret vault

Depends on P00 software gate. Owns core domain/data/security and DI composition. No production capture or transport.

## Files

`core/domain/.../model/{Ids,Consent,SafeNotice,Delivery,Authority,Transport,History,Retention,UpdateHistory,Sms,Failures,Limits,Settings,MonitoringState,TokenRecord,PolicyVersions,FieldAad,EventIdentity}.kt`, `.../ports/{Clock,MonotonicClock,IdFactory,DispatcherProvider,SettingsStore,ConsentStore,RecipientStore,SmsRuleStore,EventRepository,DeliveryRepository,HistoryStore,UpdateHistoryStore,RetentionStore,SecretVault,FieldCipher,KeyedHasher,AuthorityChangeBus,LocalResetUseCase}.kt`; `core/data/.../db/{RelayDatabase,DatabaseFactory,Entities,Daos,Migrations}.kt`; `.../repository/`; `core/security/.../{KeystoreVault,KeystoreFieldCipher,KeystoreKeyedHasher}.kt`; `app/.../di/AppModule.kt`, backup rules, `schemas/`.

## Modules introduced

`:core:data` and `:core:security`, both depending only on `:core:domain`. `:core:data` must not depend on `:core:security`; it receives `FieldCipher` and `KeyedHasher` ports injected from `:app`. `:core:security` must not depend on `:core:data`; lock/settings access goes through domain ports.

## Ordered steps

1. Add the shared domain types, typed outcomes, validation and fake clock/dispatchers. Define the complete repository and security port signatures exactly as listed in `ARCHITECTURE.md` before Room mapping; later phases implement these interfaces and must not widen them. Keep the domain free of Android, Room, HTTP and Compose types. Include the P01 delivery, authority, history, retention and update-history value types so P03/P06/P07/P09 do not need to move or re-declare them.
2. Create the Room schema with foreign keys, unique indexes, encrypted-field envelopes and exported schemas. Store a keyed HMAC (`sender_key_hash`, `chat_id_hash`) for equality/uniqueness; store randomized ciphertext separately for display/decryption. Test transactional rollback and constraints. Use repository mappings.
3. Implement DataStore settings exactly as `ARCHITECTURE.md` defines. Centralize defaults and validation in `Limits.kt`. `SettingsStore.update(transform)` performs an atomic validated edit; concurrent writers cannot partially merge sets. A consent change is material when `enabled` changes or the accepted `policyVersion` changes; an idempotent set of the same value does not increment generation. `grantedAt` is the time of the current enable and is `null` while disabled. No generation reuse after revocation.
4. Implement authenticated encrypted storage via Android Keystore: AES-256-GCM, 12-byte nonce, AAD bound to alias/table/row ID, ciphertext envelope `version || nonce || ciphertext`. Define a `FieldAad(alias, table, rowId)` value object so callers cannot forget the binding. The token record and its generation are serialized as the versioned envelope in `ARCHITECTURE.md` and written as one vault value. Distinguish missing, invalidated and corrupted keys. Exclude sensitive files from backup; fail closed and require local reset if unusable. No plaintext fallback.
5. Implement `KeyedHasher` with a separate Keystore-backed HMAC key. Key loss makes encrypted rules/recipients unusable; document the reset path. v1 does not rotate this key.
6. Wire DI, test fakes and a startup migration-failure screen. No destructive fallback. Implement `LocalResetUseCase.resetAll()` behind an explicit typed confirmation: it closes the database, clears DataStore, deletes vault aliases and the encrypted database, then restarts onboarding. It never runs automatically and never falls back to plaintext. Test clean build, migration fixture and backup exclusion.

## Function contracts

| Symbol | Contract |
|---|---|
| `DeviceId.create(ids): DeviceId` | random install-local ID; persist once, not a hardware ID |
| `SettingsStore.observe(): Flow<Settings>` | validated immutable settings, safe defaults; no token |
| `SettingsStore.update(transform): Outcome<Settings>` | atomic validated read-modify-write; reject invalid retention/labels/regions/lock states |
| `ConsentStore.get(feature): ConsentSnapshot` | default disabled; no implicit consent |
| `ConsentStore.setLocalConsent(feature, enabled, policyVersion): Outcome<ConsentSnapshot>` | transactional generation update, explicit local action; emits `AuthorityChange.ConsentChanged` on a material change; stale generation unusable |
| `RecipientStore.list(): List<RecipientApproval>` | return local approvals including revoked state as needed |
| `RecipientStore.upsertApproval(approval: RecipientApproval): Outcome<RecipientApproval>` | encrypted identity plus HMAC lookup; re-approval reuses the row and increments generation |
| `EventRepository.insertIfAbsent(notice): Outcome<InsertResult>` | validated safe metadata only; duplicate identity idempotent; conflicting payload rejected |
| `SecretVault.put(alias, secret): Outcome<Unit>` | authenticated encryption, redact failure; never persist plaintext |
| `SecretVault.read(alias): Outcome<SecretHandle>` | scoped access; key loss typed; secret not printable; handle closes/zeroizes best-effort |
| `SecretVault.remove(alias): Outcome<Unit>` | remove local ciphertext/key when appropriate; no silent fallback |
| `FieldCipher.encrypt(plaintext: ByteArray, aad: FieldAad): Outcome<ByteArray>` | authenticated envelope; no plaintext fallback |
| `FieldCipher.decrypt(ciphertext: ByteArray, aad: FieldAad): Outcome<ByteArray>` | typed corruption/key-loss failure |
| `KeyedHasher.hash(value: String): ByteArray` | HMAC-SHA256 for equality lookup; never a plain unkeyed hash of a phone number or chat ID |
| `AuthorityChangeBus.emit(change)` / `observe(): Flow<AuthorityChange>` | in-process invalidation signal; startup reconciliation covers process death |
| `EventIdentity.sms(rawSender, receivedAt, subscriptionId)` / `EventIdentity.call(deviceId, callLogId)` | deterministic HMAC-SHA256 event ID; repeated callbacks and multipart parts resolve to one event; never log input/output |
| `DeliveryRepository`, `HistoryStore`, `RetentionStore`, `UpdateHistoryStore` | implement the exact interfaces in `ARCHITECTURE.md`; no later method additions without an ADR |
| `LocalResetUseCase.resetAll(): Outcome<Unit>` | explicit local reset after key loss or migration failure; no automatic or plaintext fallback |
| `DatabaseFactory.open(): Outcome<RelayDatabase>` | migrations explicit; do not wipe user data on failure |

## Tests and exit

P01-01 module dependency/build checks and every P01 port signature matches `ARCHITECTURE.md`; P01-02 schema uniqueness, rollback and migration fixture; P01-03 defaults and concurrent settings update; P01-04 secret round trip, corruption and key loss (instrumented where needed); P01-05 backup exclusions and no plaintext token or raw SMS fields; P01-06 encrypted-field equality/uniqueness uses keyed HMAC, deterministic `EventIdentity` is stable for the same source tuple, and no plaintext sender key or chat identity appears in DB, indexes or logs. All applicable software gates pass; instrumentation evidence separately recorded.
