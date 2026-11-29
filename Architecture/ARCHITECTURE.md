# Architecture and shared contracts

Version 2.1 | Canonical specification. `Architecture/` is the only architecture source of truth. Do not create `docs/ARCHITECTURE.md` or any parallel copy; implementation docs link back here. `REFERENCE_ORIGINAL.md` is provenance only and is superseded by this package wherever details differ.

## Gradle modules and introduction order

Use a small acyclic dependency DAG. All Android libraries share SDK conventions. Pin compatible stable AGP/Kotlin/Compose/Room/Hilt/WorkManager versions at P00 using official documentation. Minimum API 29. Use the JDK supported by the chosen AGP. Commit the Gradle wrapper and version catalog. Debug applicationId suffix `.debug`; release `com.moltrax.relaytrax` (verify owner namespace before publication). Do not change the application ID after signing or distribution.

| Module | Responsibility | Project dependencies | Introduced |
|---|---|---|---|
| `:core:domain` | Pure Kotlin value types, policies, port interfaces | none | P00 minimal; expanded P01 |
| `:core:platform` | Permission/lifecycle diagnostics and supported platform adapters | domain | P00 |
| `:app` | DI composition root, screens, lifecycle wiring | all modules as they exist | P00 |
| `:core:data` | Room, DataStore, repositories, encrypted-field mapping | domain | P01 |
| `:core:security` | Keystore, field cipher, keyed hashing, local lock | domain | P01 |
| `:core:ui` | Material theme and reusable UI | domain | P02 |
| `:core:telegram` | HTTP transport, pairing and Telegram formatting | domain | P03 |
| `:core:delivery` | Delivery orchestration, state machine and worker | domain, data | P06 |
| `:core:update` | Release lookup, APK verification, installer handoff | domain | P09 |

Dependency rules:

- `:core:data` must not depend on `:core:security`. Encryption and lookup hashing reach it only through the domain ports `FieldCipher` and `KeyedHasher`, implemented by `:core:security` and injected at `:app`.
- `:core:delivery` must not depend on `:core:telegram`. It consumes the domain `NotificationTransport` port; `:app` injects the Telegram implementation. This keeps delivery testable with a mock transport.
- `:core:security` must not depend on `:core:data`; lock settings are read/written through domain `SettingsStore`.
- `:core:telegram` and `:core:update` must not depend on Room or UI. They return typed domain results.
- No module may depend on `:app`. No Room entity, HTTP DTO, Android `Context`, or Compose type crosses into `:core:domain`.

Each module uses `src/main/kotlin/com/moltrax/relaytrax/<area>/` (or a conventional Java directory for Kotlin, used consistently), `src/test/` and Android instrumentation where needed. App feature packages: `onboarding`, `dashboard`, `rules`, `calls`, `telegram`, `history`, `settings`, `updates`. Cross-module API is exposed only through domain ports or explicit UI contracts.

## Shared domain type catalogue

These are contract signatures, not implemented code. Implement them in Kotlin; keep them immutable and free of Android types. Add fields only with an ADR and updated tests.

### Identity and time

```kotlin
value class DeviceId(val value: String)
value class RuleId(val value: String)
value class RecipientId(val value: String)
value class EventId(val value: String)
value class DeliveryId(val value: String)
value class TokenGeneration(val value: Long)
value class PrivateChatId(val value: Long) // toString() redacted; never logged

interface Clock { fun now(): Instant }
interface MonotonicClock { fun elapsedMillis(): Long }
interface IdFactory { fun next(): String }
interface DispatcherProvider { val io: CoroutineDispatcher; val default: CoroutineDispatcher; val main: CoroutineDispatcher }

class Secret private constructor(...) {
  fun <T> use(block: (ByteArray) -> T): T
  override fun toString(): String = "Secret(redacted)"
}

class SecretHandle internal constructor(...) : AutoCloseable {
  fun <T> use(block: (Secret) -> T): T
  override fun close()
  override fun toString(): String = "SecretHandle(redacted)"
}
```

`DeviceId` is a random install-local value persisted once; never a SIM, IMEI, serial, Android ID, or advertising ID. Instants are UTC. Formatting takes an explicit `ZoneId`; production passes `ZoneId.systemDefault()` at preview/send time, tests inject a fixed zone.

### Features, capabilities and outcomes

```kotlin
enum class Feature { SMS_NOTICE, CALL_SUMMARY }

enum class PermissionKind {
  RECEIVE_SMS, READ_CALL_LOG, READ_PHONE_STATE, READ_CONTACTS,
  POST_NOTIFICATIONS, INSTALL_PACKAGES, BIOMETRIC
}

enum class CapabilityStatus { READY, DENIED, UNSUPPORTED, UNKNOWN }

data class CapabilitySnapshot(
  val permissions: Map<PermissionKind, CapabilityStatus>,
  val notificationReady: Boolean,
  val capturedAt: Instant
)

data class DeviceInfo(
  val apiLevel: Int,
  val manufacturer: String,
  val model: String,
  val osBuild: String,
  val miuiLabel: String? // null when not reliably observable
)

sealed interface Outcome<out T> {
  data class Success<T>(val value: T) : Outcome<T>
  data class Failure(val failure: Failure) : Outcome<Nothing>
}

data class Failure(val kind: FailureKind, val safeMessage: String)

enum class FailureKind {
  PERMISSION_DENIED, UNSUPPORTED, VALIDATION, STORAGE,
  SECRET_UNAVAILABLE, SECRET_CORRUPTED, AUTHENTICATION,
  TRANSIENT_NETWORK, RATE_LIMIT, PERMANENT_DESTINATION, AMBIGUOUS,
  CONFLICT, NOT_FOUND, QUEUE_FULL, EXPIRED, VERIFICATION, INSTALL,
  USER_CANCELLED
}
```

`Failure.safeMessage` is bounded and allowlisted. Never include a token, chat ID, phone number, SMS content, APK URL with credentials, or raw exception text. Coroutine cancellation is propagated, never converted to `Failure`.

### Consent, recipients and token

```kotlin
data class ConsentSnapshot(
  val feature: Feature,
  val enabled: Boolean,
  val generation: Long,
  val grantedAt: Instant?,
  val policyVersion: Int
)

enum class ApprovalState { APPROVED, REVOKED }

data class RecipientApproval(
  val id: RecipientId,
  val privateChatId: PrivateChatId,
  val displayName: String,
  val username: String?,
  val state: ApprovalState,
  val generation: Long,
  val approvedAt: Instant,
  val revokedAt: Instant?
)

data class TokenRecord(
  val token: Secret,
  val generation: TokenGeneration,
  val replacedAt: Instant
)
```

A token replacement writes the token and its new generation in one authenticated vault record. It never splits them across DataStore and the vault. Re-approving a revoked recipient reuses the same `RecipientId`, sets `APPROVED`, increments `generation`, and updates `approvedAt`; old deliveries carry the old generation and are invalid.

### Safe notices

```kotlin
sealed interface NoticeFields

data class SmsFields(
  val ruleLabel: String,
  val simLabel: String? // only when approved and available
) : NoticeFields

data class CallFields(
  val kind: CallKind,
  val durationSeconds: Long?, // null = unavailable, 0 = measured zero
  val contactLabel: String?,
  val simLabel: String?,
  val number: String?
) : NoticeFields

data class SafeNotice(
  val eventId: EventId,
  val deviceId: DeviceId,
  val deviceLabel: String, // snapshot at event time
  val feature: Feature,
  val occurredAt: Instant,
  val approvedFields: NoticeFields,
  val policyVersion: Int
)

enum class CallKind { INCOMING, OUTGOING, MISSED, REJECTED, BLOCKED, UNKNOWN }
enum class CallField { CATEGORY, TIME, DURATION, CONTACT, SIM, NUMBER }
```

`SmsFields` has no body, text, OTP, or arbitrary payload slot. The SMS formatter always adds the fixed withheld-content marker. `CallFields` contains only fields the user approved and the platform actually supplied. Missing duration is `null`; a measured zero is `0`. Never infer a contact, number, SIM, or call kind the platform did not provide.

### Delivery and authority

```kotlin
enum class DeliveryState {
  PENDING, SENDING, RETRYING, SENT, FAILED, AMBIGUOUS, CANCELLED, EXPIRED
}

enum class AmbiguityReason { LEASE_EXPIRED, NETWORK_TIMEOUT, UNKNOWN_ACK }

data class DeliveryRecord(
  val id: DeliveryId,
  val eventId: EventId,
  val approvalId: RecipientId,
  val approvalGeneration: Long,
  val consentGeneration: Long,
  val tokenGeneration: TokenGeneration,
  val policyVersion: Int,
  val state: DeliveryState,
  val attempt: Int,
  val nextDueAt: Instant,
  val expiresAt: Instant,
  val leaseId: String?,
  val leaseUntil: Instant?,
  val ambiguity: AmbiguityReason?,
  val safeError: String?,
  val remoteMessageId: String?,
  val createdAt: Instant,
  val updatedAt: Instant
)

data class DeliveryAuthority(
  val approvalId: RecipientId,
  val approvalGeneration: Long,
  val consentGeneration: Long,
  val tokenGeneration: TokenGeneration,
  val policyVersion: Int
)

sealed interface AuthorityChange {
  data class ConsentChanged(val feature: Feature, val newGeneration: Long) : AuthorityChange
  data class ApprovalRevoked(val approvalId: RecipientId, val newGeneration: Long) : AuthorityChange
  data class TokenReplaced(val oldGeneration: TokenGeneration, val newGeneration: TokenGeneration) : AuthorityChange
  data class PolicyChanged(val newVersion: Int) : AuthorityChange
  data object MonitoringStopped : AuthorityChange
}

data class AuthoritySnapshot(
  val feature: Feature,
  val consent: ConsentSnapshot,
  val approval: RecipientApproval,
  val tokenGeneration: TokenGeneration,
  val monitoringState: MonitoringState,
  val capability: CapabilitySnapshot,
  val policyVersion: Int
)

data class ApprovedDestination(
  val approvalId: RecipientId,
  val chatId: PrivateChatId,
  val generation: Long
)

sealed interface SendOutcome {
  data class Sent(val remoteMessageId: String?) : SendOutcome
  data class Retryable(val failure: Failure, val retryAfter: Duration?) : SendOutcome
  data class Permanent(val failure: Failure) : SendOutcome
  data class Ambiguous(val reason: AmbiguityReason, val failure: Failure) : SendOutcome
}
```

`AMBIGUOUS` is a distinct state, not `SENT`. `EXPIRED` is distinct from `FAILED` and `CANCELLED`. A stale lease or an unknown network acknowledgement becomes `AMBIGUOUS` and is never silently retried. A manual retry is a new explicit attempt with a bounded budget and audit entry, not a rewrite of sent evidence.

### Readiness, monitoring and policy

```kotlin
enum class MonitoringState { INACTIVE, STARTING, ACTIVE, DEGRADED, STOPPING, BLOCKED }
enum class MonitoringIntent { INACTIVE, ACTIVE }

enum class ReadinessReason {
  NO_CONSENT, NO_RECIPIENT, NO_TOKEN, PERMISSION_MISSING,
  NOTIFICATION_UNAVAILABLE, UNSUPPORTED, MONITORING_UNAVAILABLE, UNKNOWN
}

sealed interface Readiness {
  data object Ready : Readiness
  data class Blocked(val reasons: Set<ReadinessReason>) : Readiness
}

data class ReadinessInput(
  val settings: Settings,
  val consents: Map<Feature, ConsentSnapshot>,
  val approvedRecipients: Int,
  val tokenPresent: Boolean,
  val capability: CapabilitySnapshot,
  val monitoringAvailable: Boolean
)

sealed interface NoticeDecision {
  data class Allowed(val notice: SafeNotice) : NoticeDecision
  data class Denied(val reason: DenialReason) : NoticeDecision
}

enum class DenialReason {
  NO_CONSENT, NO_CAPABILITY, INACTIVE, HISTORICAL, NO_RULE_MATCH,
  RULE_DISABLED, AMBIGUOUS_SENDER, UNSUPPORTED_CATEGORY, INVALID_INPUT, FUTURE_EVENT
}
```

### Pairing, bot and updates

```kotlin
data class BotIdentity(val botId: Long, val username: String, val displayName: String)

data class PairingCandidate(
  val updateId: Long,
  val chatId: PrivateChatId,
  val displayName: String,
  val username: String?
)

enum class PairingState { OPEN, CANDIDATE, CONFIRMED, CANCELLED, EXPIRED }

data class PairingSession(
  val id: String,
  val startedAt: Instant,
  val expiresAt: Instant,
  val startUpdateId: Long, // latest acknowledged update at session start
  val state: PairingState,
  val candidates: List<PairingCandidate>
)

data class ReleaseCandidate(
  val versionCode: Int,
  val versionName: String,
  val assetName: String,
  val downloadUrl: String, // validated GitHub origin only; never an arbitrary manifest URL
  val sizeBytes: Long,
  val sha256: String,
  val releasedAt: Instant,
  val changelog: String
)

data class InstalledIdentity(
  val packageName: String,
  val versionCode: Int,
  val signerSha256: Set<String>
)

data class VerifiedApk(val file: Path, val manifest: ReleaseManifest, val signerSha256: String)

sealed interface InstallHandoff {
  data object Launched : InstallHandoff
  data object UserCancelled : InstallHandoff
  data object PermissionDenied : InstallHandoff
  data object Unavailable : InstallHandoff
}
```

## Phase-owned contract types

These complete the shared signatures. Phase files may add private helpers, but these public shapes must not drift without an ADR.

### Capability, settings and SMS/call inputs

```kotlin
sealed interface CapabilityResult {
  data object Ready : CapabilityResult
  data object Denied : CapabilityResult
  data object Unsupported : CapabilityResult
  data object Unknown : CapabilityResult
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class LockMethod { BIOMETRIC, DEVICE_CREDENTIAL, PIN }
enum class LockTimeout { IMMEDIATE, THIRTY_SECONDS, ONE_MINUTE, FIVE_MINUTES }
enum class GuardedArea { HISTORY, SETTINGS, DESTINATIONS }

data class LockSession(val method: LockMethod, val unlockedAt: Instant)

sealed interface LockState {
  data object Locked : LockState
  data class Unlocked(val session: LockSession) : LockState
}

enum class SenderKeyKind { E164, SHORT_CODE, ALPHANUMERIC }
enum class SenderKindHint { AUTO, PHONE, SHORT_CODE }

data class SenderInput(val raw: String, val kindHint: SenderKindHint = SenderKindHint.AUTO)

data class SenderKey(
  val kind: SenderKeyKind,
  val canonical: String,
  val region: String? // E164 only; null for short code/alphanumeric
)

data class SenderRule(
  val id: RuleId,
  val key: SenderKey,
  val label: String,
  val enabled: Boolean,
  val simScope: String, // "*" = any, otherwise subscription ID
  val enabledAt: Instant?,
  val createdAt: Instant,
  val updatedAt: Instant
)

data class SenderRuleDraft(
  val sender: SenderInput,
  val label: String,
  val simScope: String,
  val enabled: Boolean
)

data class SmsNoticeInput(
  val eventId: EventId,
  val sender: SenderInput,
  val receivedAt: Instant,
  val subscriptionId: Int?,
  val simLabel: String?,
  val deviceId: DeviceId,
  val deviceLabel: String
)

data class SmsNoticeContext(
  val consent: ConsentSnapshot,
  val capability: CapabilitySnapshot,
  val monitoringState: MonitoringState,
  val policyVersion: Int,
  val activationBoundary: Instant,
  val now: Instant,
  val includeSim: Boolean
)

data class CallLogWatermark(val lastId: Long, val lastDate: Instant)

data class CallSummaryInput(
  val eventId: EventId,
  val platformCategory: Int,
  val numberRaw: String?,
  val contactLabel: String?,
  val startedAt: Instant,
  val durationSeconds: Long?, // null = unavailable, 0 = measured zero
  val subscriptionId: Int?,
  val simLabel: String?,
  val deviceId: DeviceId,
  val deviceLabel: String
)

data class CallNoticeContext(
  val consent: ConsentSnapshot,
  val capability: CapabilitySnapshot,
  val monitoringState: MonitoringState,
  val policyVersion: Int,
  val activationBoundary: Instant,
  val now: Instant,
  val allowedFields: Set<CallField>
)

sealed interface CategoryResult {
  data class Supported(val kind: CallKind) : CategoryResult
  data class Unsupported(val reason: String) : CategoryResult
}
```

### Repository and delivery result types

```kotlin
sealed interface InsertResult {
  data object Inserted : InsertResult
  data object AlreadyPresent : InsertResult
}

sealed interface FanoutResult {
  data class Enqueued(val perRecipient: Map<RecipientId, DeliveryId>) : FanoutResult
  data class Rejected(val failure: Failure) : FanoutResult
}

sealed interface AuthorizationDecision {
  data object Allowed : AuthorizationDecision
  data class Denied(val reason: DenialReason) : AuthorizationDecision
}

sealed interface RetryDecision {
  data class RetryAt(val at: Instant, val attempt: Int) : RetryDecision
  data object Expire : RetryDecision
  data object FailPermanent : RetryDecision
}

sealed interface DeliveryEvent {
  data class SendSucceeded(val remoteMessageId: String?) : DeliveryEvent
  data class SendRetryable(val failure: Failure, val retryAfter: Duration?) : DeliveryEvent
  data class SendPermanent(val failure: Failure) : DeliveryEvent
  data class SendAmbiguous(val reason: AmbiguityReason, val failure: Failure) : DeliveryEvent
  data object Cancel : DeliveryEvent
  data object Expire : DeliveryEvent
  data object ManualRetry : DeliveryEvent
}

data class Cursor(val value: String)

data class HistoryItem(
  val id: DeliveryId,
  val eventId: EventId,
  val feature: Feature,
  val occurredAt: Instant,
  val deviceLabel: String,
  val state: DeliveryState,
  val ambiguity: AmbiguityReason?,
  val safeError: String?,
  val remoteMessageId: String?,
  val canRetry: Boolean
)

data class HistoryFilter(
  val feature: Feature?,
  val state: DeliveryState?,
  val from: Instant?,
  val to: Instant?,
  val query: String? // safe metadata only, max 64
)

data class Page<T>(val items: List<T>, val nextCursor: Cursor?)

data class LocalStats(
  val total: Long,
  val sent: Long,
  val pending: Long,
  val retrying: Long,
  val ambiguous: Long,
  val failed: Long,
  val cancelled: Long,
  val expired: Long
)

enum class RetentionKind { EVENT, DELIVERY, AUDIT, UPDATE }

data class RetentionCandidate(
  val kind: RetentionKind,
  val createdAt: Instant,
  val state: DeliveryState?,
  val leaseUntil: Instant?,
  val expiresAt: Instant?
)

sealed interface RetentionDecision {
  data object Keep : RetentionDecision
  data object Delete : RetentionDecision
  data object Expire : RetentionDecision
}

data class RetentionReport(
  val eventsDeleted: Int,
  val deliveriesDeleted: Int,
  val auditsDeleted: Int,
  val updatesDeleted: Int,
  val expired: Int
)
```

### Platform lifecycle and updater types

```kotlin
data class SourceApproval(
  val feature: Feature,
  val consentGeneration: Long,
  val capability: CapabilitySnapshot
)

interface NoticeSession { fun close() }

sealed interface BootDecision {
  data object Start : BootDecision
  data class StayInactive(val reason: String) : BootDecision
}

data class DiagnosticReport(
  val monitoringState: MonitoringState,
  val capability: CapabilitySnapshot,
  val notificationReady: Boolean,
  val batteryOptimizationIgnored: Boolean?,
  val buildFingerprint: String,
  val notes: List<String>
)

data class WebhookInfo(val url: String?)

data class ReleaseManifest(
  val schema: Int,
  val packageName: String,
  val versionCode: Int,
  val versionName: String,
  val minSdk: Int,
  val assetName: String,
  val sizeBytes: Long,
  val sha256: String,
  val releasedAt: Instant,
  val changelog: String
)

sealed interface UpdateDecision {
  data class Available(val candidate: ReleaseCandidate) : UpdateDecision
  data object None : UpdateDecision
  data class Rejected(val failure: Failure) : UpdateDecision
}

data class DownloadedApk(val file: Path, val sha256: String, val sizeBytes: Long)
```

## Settings and DataStore

`SettingsStore` exposes an immutable validated `Settings` and an atomic transform. No token, chat ID, phone number, sender key, or notice payload is stored in DataStore. Store only nonsecret preferences and opaque local IDs.

```kotlin
data class Settings(
  val deviceId: DeviceId,
  val deviceLabel: String,                 // 1..64
  val theme: ThemeMode,                    // SYSTEM, LIGHT, DARK
  val phoneRegion: String?,                // ISO 3166-1 alpha-2; null until chosen/derived
  val smsIncludeSim: Boolean,              // default false
  val callCategories: Set<CallKind>,       // default empty
  val callFields: Set<CallField>,          // default CATEGORY, TIME, DURATION
  val autostart: Boolean,                  // default false
  val retentionDays: Int,                  // 7, 30, 90, 180; default 30
  val appLockEnabled: Boolean,             // default false
  val appLockMethod: LockMethod?,          // null when disabled
  val lockTimeout: LockTimeout,            // default IMMEDIATE
  val disclosureVersion: Int,              // default 0
  val onboardingCompletedAt: Instant?,     // null until completed
  val monitoringIntent: MonitoringIntent,  // persisted user intent; default INACTIVE
  val lastCallLogId: Long?,                // new-only watermark
  val lastCallLogDate: Instant?,
  val botId: Long?,                        // nonsecret display metadata
  val botUsername: String?,
  val lastUpdateCheckAt: Instant?          // 6h cache
)
```

`SettingsStore.update(transform: (Settings) -> Outcome<Settings>): Outcome<Settings>` runs a validated atomic DataStore edit; concurrent writers cannot partially merge a set. Reject invalid labels, retention values, regions, call fields/categories, and impossible lock states.

## Persistence

Foreign keys are enabled. Coupled writes use Room transactions. Deletion policy is explicit. Store encrypted fields as authenticated envelopes `version || nonce || ciphertext`; use AES-256-GCM with a 12-byte nonce and AAD bound to alias, table, and row ID. Use HMAC-SHA256 keyed hashes for equality lookup and uniqueness where a randomized ciphertext cannot be indexed. No plaintext fallback.

| Table | Fields / constraints |
|---|---|
| `sms_rules` | `id` PK; `sender_key_hash` BLOB NOT NULL (HMAC); `sender_key_ciphertext` BLOB NOT NULL; `sender_kind` TEXT; `region` TEXT; `label` TEXT; `enabled` INTEGER; `sim_scope` TEXT NOT NULL (`*` = any); `enabled_at` INTEGER; `created_at`; `updated_at`; UNIQUE(`sender_key_hash`,`sim_scope`). No plaintext sender key. |
| `consent` | `feature` PK; `enabled`; `generation`; `policy_version`; `granted_at`; `updated_at`. Generation only increases; never reused after revocation. |
| `recipient_approvals` | `id` PK; `chat_id_hash` BLOB NOT NULL UNIQUE (HMAC); `identity_ciphertext` BLOB NOT NULL (chat ID, display name, username); `state`; `generation`; `approved_at`; `revoked_at`; `updated_at`. Re-approval reuses the row and increments generation. |
| `events` | `id` PK; `feature`; `device_id`; `occurred_at`; `payload_ciphertext` BLOB NOT NULL; `policy_version`; `created_at`; INDEX(`feature`,`occurred_at`), INDEX(`created_at`). No raw body or OTP column. |
| `deliveries` | `id` PK; `event_id` FK events RESTRICT; `approval_id` FK recipient_approvals RESTRICT; `approval_generation`; `consent_generation`; `token_generation`; `policy_version`; `state`; `attempt`; `due_at`; `expires_at`; `lease_id`; `lease_until`; `ambiguity`; `safe_error`; `remote_message_id`; `created_at`; `updated_at`; UNIQUE(`event_id`,`approval_id`); INDEX(`state`,`due_at`), INDEX(`lease_until`), INDEX(`approval_id`). |
| `audit_events` | `id` PK; `action` TEXT; `result` TEXT; `occurred_at`; `safe_detail` TEXT?; INDEX(`occurred_at`). No bodies, tokens, chat IDs or phone numbers. |
| `update_history` | `id` PK; `candidate_version_code`; `candidate_version_name`; `outcome`; `occurred_at`; `safe_failure` TEXT?; INDEX(`occurred_at`). |

The Telegram token is not a Room row. `TokenManager` reads/writes one authenticated `TokenRecord` through `SecretVault`; the generation lives inside that record. After any token write, reconcile: cancel deliveries whose `token_generation` differs from the current record. Startup reconciliation covers a crash between the vault write and cancellation.

Encryption keys are Android Keystore AES-256-GCM keys. The lookup HMAC key is a separate Keystore-backed key. Key loss or corruption fails closed with a typed error and a local reset flow; no plaintext fallback. v1 does not rotate the HMAC key; if it is lost, encrypted rules/recipients must be re-entered.

Set `android:allowBackup="false"`, exclude the database, DataStore, cache and update files from backup/transfer, and test the rules on API 29 and the current target. No destructive production Room migration. Export schemas and test migration fixtures.

## Ports and ownership

| Port | Defined in | Implemented in | Notes |
|---|---|---|---|
| `Clock`, `MonotonicClock`, `IdFactory`, `DispatcherProvider` | domain | app/tests | fake clocks and dispatchers in tests |
| `SettingsStore`, `ConsentStore`, `RecipientStore`, `SmsRuleStore`, `EventRepository`, `DeliveryRepository`, `HistoryStore`, `UpdateHistoryStore` | domain | `:core:data` | suspend I/O; Flow for observation |
| `SecretVault`, `FieldCipher`, `KeyedHasher`, `AppLockController` | domain | `:core:security` | no plaintext fallback |
| `PermissionProbe`, `DeviceInfoProvider`, `MonitoringController`, `PlatformNoticeSource`, `NotificationController`, `MiuiDiagnostics` | domain | `:core:platform` / app | supported platform APIs only |
| `NotificationTransport` | domain | `:core:telegram` | typed `SafeNotice` only |
| `ReleaseSource`, `PackageVerifier`, `InstallLauncher` | domain | `:core:update` / app | no Android types in domain |
| `ReadinessPolicy`, `SmsNoticePolicy`, `CallNoticePolicy`, `RetryPolicy`, `DeliveryStateMachine`, `RetentionPolicy`, `BootPolicy` | domain | domain | pure, deterministic, injectable clock |

One device has local authority only. A shared bot does not imply synchronized recipients, device presence, global revocation, or global token rotation. Local recipient and feature approvals are immutable generation boundaries; changes invalidate pending work rather than silently rerouting it. Stop prevents future collection and future sends; an already accepted external request may be irrevocable. Do not claim distributed exactly-once delivery.

## Permissions and manifest contract

| Capability | Permission / API | Required for | Behavior when unavailable |
|---|---|---|---|
| Receive new SMS | `RECEIVE_SMS` (hard-restricted on Android 10) | SMS notice | SMS feature `UNSUPPORTED`; no fallback, no default-SMS-role requirement |
| Read new call-log rows | `READ_CALL_LOG` (hard-restricted on Android 10) | Call summary | Call feature `UNSUPPORTED`; do not infer direction/duration from phone state |
| Call state and subscription info | `READ_PHONE_STATE` | Call summary, SIM labels | Call feature blocked or SIM marked unknown; never guess |
| Contact label | `READ_CONTACTS` | Optional contact field | Field omitted; no inference from number |
| Visible monitoring notification | `POST_NOTIFICATIONS` on API 33+ | Monitoring | Monitoring `BLOCKED`; visible indicator is mandatory |
| Foreground service | `FOREGROUND_SERVICE`; `FOREGROUND_SERVICE_DATA_SYNC` on API 34+; declared `dataSync` type | Monitoring | Monitoring `BLOCKED`; no silent background work |
| Reboot startup | `RECEIVE_BOOT_COMPLETED` | Optional autostart | Autostart unavailable; remain inactive |
| Install updates | `REQUEST_INSTALL_PACKAGES` + per-source unknown-app permission | Updater | Handoff `PermissionDenied`; no silent install |
| Optional app lock | `USE_BIOMETRIC` / device credential | App lock | Lock cannot be enabled; no insecure fallback |
| Network | `INTERNET`, `ACCESS_NETWORK_STATE` | Telegram, updater | Queue/retry or nonblocking update error |

Never request `READ_SMS`, `RECORD_AUDIO`, `ANSWER_PHONE_CALLS`, `SYSTEM_ALERT_WINDOW`, accessibility, notification-listener scraping, `QUERY_ALL_PACKAGES`, `MANAGE_EXTERNAL_STORAGE`, or exact-alarm permissions. Do not become the default SMS/dialer app. Do not use root, hidden APIs, or OEM back doors. Declare `android:foregroundServiceType="dataSync"` for the target API 29 lifecycle; document Android 14+/15 foreground-service limits and degrade honestly rather than bypassing them.

## Networking and serialization

Use OkHttp with kotlinx.serialization. Telegram base `https://api.telegram.org`; GitHub API `https://api.github.com`; HTTPS with normal platform trust; no certificate pinning in v1. Disable HTTP debug logging and all body/token logging. Bound response bodies: Telegram 64 KiB, GitHub 1 MiB, release manifest 64 KiB. Timeouts: connect 10 s, read 15 s, call 30 s. Use a fixed `User-Agent: RelayTrax/<version>`. Telegram tokens appear in URL paths; redact the whole path in any diagnostic. Follow redirects only to documented GitHub release origins, maximum 5, and never to an arbitrary manifest URL. Treat every external response as untrusted.

## Delivery semantics

- Fan-out is all-or-nothing per event: validate every destination and the queue cap in one transaction, then insert the event and all destination rows. Never partially fan out. Return per-recipient results.
- Queue cap is 1,000 outstanding destination deliveries (`PENDING`, `SENDING`, `RETRYING`, `AMBIGUOUS`). A full queue returns `QUEUE_FULL`; never silently drop.
- State transitions: `PENDING`/`RETRYING` -> `SENDING` -> `SENT`/`RETRYING`/`FAILED`/`AMBIGUOUS`/`CANCELLED`; `PENDING`/`RETRYING` -> `CANCELLED`/`EXPIRED`; `AMBIGUOUS` -> `FAILED`/`CANCELLED` or an explicit confirmed retry; terminal `SENT`/`FAILED`/`CANCELLED`/`EXPIRED` never silently becomes pending.
- Claim is a transactional lease. A stale lease becomes `AMBIGUOUS` if an external request might have occurred. Completion is compare-and-set against the active lease. No exactly-once claim.
- Authorization is re-checked at dequeue and immediately before dispatch against the current consent generation, approval generation, token generation, policy version, monitoring state and capability snapshot. Mismatch cancels or blocks; unknown denies.
- Retry: base 30 s, factor 2, cap 1 h, jitter +/-20%, honor server `retry_after`, maximum 8 attempts, expiry 7 days. No busy loops. Work input contains IDs only, never payloads or tokens.
- `SENT` requires a valid acknowledgement. Ambiguous outcomes are visible and require user review before retry. Local stop/revoke cancels future sends; in-flight accepted requests may be irreversible.

## Defaults and limits

Centralize in `Limits.kt`; test boundary values; revise only through an ADR. These are engineering defaults, not owner-confirmed requirements.

| Limit | Value |
|---|---|
| Outstanding destination deliveries | 1,000 |
| Delivery expiry | 7 days |
| Retry attempts | 8 |
| Retry base / cap / jitter | 30 s / 1 h / +/-20% |
| Claim lease | 2 min |
| Worker batch | 20 deliveries |
| History retention | 7 / 30 / 90 / 180 days, default 30 |
| Audit retention | 30 days |
| Update check cache | 6 h |
| Maximum APK | 150 MiB |
| Maximum release manifest | 64 KiB |
| Maximum changelog | 4,000 characters |
| Maximum Telegram / GitHub response | 64 KiB / 1 MiB |
| Device label | 1-64 characters |
| Approved recipients per device | 20 |
| SMS rules per device | 500 |
| Rule label | 1-64 characters |
| Raw sender input | 1-64 characters |
| Canonical alphanumeric sender | 1-32 characters |
| Notice text | 1-3,500 UTF-16 units |
| Pairing session / candidates | 5 min / 5 |
| Telegram token | 20-256 characters |
| Bot username / chat display name | 64 / 128 characters |
| Contact label | 1-128 characters |
| Safe error / audit detail | 1-256 characters |
| History page | 1-100, default 50 |
| Search query | 0-64 characters |
| Update redirects | 5 |
| Free-space margin before download | 50 MiB |
| Clock future skew | 5 min |

## Logging and diagnostics

Logs, crash output and diagnostics contain only allowlisted enums, counts, durations, versions and bounded safe messages. Never log tokens, chat IDs, phone numbers, sender keys, SMS content, notice payloads, APK URLs with credentials, or signing secrets. Use a `DiagnosticSanitizer` with an allowlist. No analytics, telemetry, third-party crash SDK, or remote administration. No screenshots or test artifacts with real communications.
