# Architecture and shared contracts

Version 2.5 | Canonical specification. `Architecture/` is the only architecture source of truth. Do not create `docs/ARCHITECTURE.md`, any parallel copy, or reintroduce the superseded v1 brief; that brief is preserved only in git history at baseline commit `0be27d4`. Implementation docs link back here.

## Gradle modules and introduction order

Use a small acyclic dependency DAG. All Android libraries share SDK conventions. Pin compatible stable AGP/Kotlin/Compose/Room/Hilt/WorkManager versions at P00 using official documentation. Minimum API 29. Use the JDK supported by the chosen AGP. Commit the Gradle wrapper and version catalog. Debug applicationId suffix `.debug`; release `com.moltrax.relaytrax` (verify owner namespace before publication). Do not change the application ID after signing or distribution.

Build targets are fixed in P00 ADR 0001: `minSdk 29`; `compileSdk` and `targetSdk` pinned to a stable level supported by the chosen AGP (reference default 35; a newer stable level is allowed when ADR 0001 records it). A lower `targetSdk` is allowed only when ADR 0001 records why the Android 14+/15 foreground-service contract is not exercised; it must never be reported as verified. The primary device remains the Redmi Note 9S on API 29.

| Module | Responsibility | Project dependencies | Introduced |
|---|---|---|---|
| `:core:domain` | Pure Kotlin value types, policies, port interfaces | none | P00 minimal; expanded P01 |
| `:core:platform` | Permission/lifecycle diagnostics and supported platform adapters | domain | P00 |
| `:app` | DI composition root, screens, lifecycle wiring | all modules as they exist | P00 |
| `:core:data` | Room, DataStore, repositories, encrypted-field mapping | domain | P01 |
| `:core:security` | Keystore, field cipher, keyed hashing, local lock | domain | P01 |
| `:core:ui` | Material theme and reusable UI | domain | P02 |
| `:core:telegram` | HTTP transport, pairing and token vault integration | domain | P03 |
| `:core:delivery` | Delivery orchestration, state machine and worker | domain | P06 |
| `:core:update` | Release lookup, APK verification, installer handoff | domain | P09 |

Dependency rules:

- `:core:data` must not depend on `:core:security`. Encryption and lookup hashing reach it only through the domain ports `FieldCipher` and `KeyedHasher`, implemented by `:core:security` and injected at `:app`.
- `:core:delivery` must not depend on `:core:telegram` or `:core:data`. It consumes the domain `NotificationTransport` and repository ports; `:app` injects the Telegram and Room implementations. This keeps delivery testable with a mock transport and prevents Room types from leaking into orchestration.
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

class Secret private constructor(private val bytes: ByteArray) : AutoCloseable {
  fun <T> use(block: (ByteArray) -> T): T
  override fun close() // best-effort zeroization
  override fun toString(): String = "Secret(redacted)"
  companion object { fun copyOf(bytes: ByteArray): Secret }
}

class SecretHandle(private val secret: Secret) : AutoCloseable {
  fun <T> use(block: (Secret) -> T): T
  override fun close()
  override fun toString(): String = "SecretHandle(redacted)"
}

data class FieldAad(val alias: String, val table: String, val rowId: String)

class EventIdentity(private val hasher: KeyedHasher) {
  fun sms(rawSender: String, receivedAt: Instant, subscriptionId: Int?): EventId
  fun call(deviceId: DeviceId, callLogId: Long): EventId
}
```

`EventIdentity` derives a deterministic HMAC-SHA256 event ID from the source tuple, so repeated platform callbacks and multipart SMS parts resolve to one event. It never logs its input or output. `FieldAad` is the mandatory associated data for every encrypted field.

`DeviceId` is a random install-local value persisted once; never a SIM, IMEI, serial, Android ID, or advertising ID. Instants are UTC. Formatting takes an explicit `ZoneId`; production passes `ZoneId.systemDefault()` at preview/send time, tests inject a fixed zone.

Policy versions are centralized. A consent record stores the policy version the user accepted; a mismatch blocks readiness until the user re-consents, and pending deliveries with the old version are invalidated.

```kotlin
object PolicyVersions {
  const val DISCLOSURE = 1
  const val SMS_NOTICE = 1
  const val CALL_NOTICE = 1
}
```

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
  val notificationReady: Boolean, // runtime permission plus channel enabled/importance; false when either is unavailable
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

data class Failure(val kind: FailureKind, val safeMessage: String) // safeMessage 1..256 allowlisted characters

enum class FailureKind {
  PERMISSION_DENIED, UNSUPPORTED, VALIDATION, STORAGE,
  SECRET_UNAVAILABLE, SECRET_CORRUPTED, AUTHENTICATION,
  TRANSIENT_NETWORK, RATE_LIMIT, PERMANENT_DESTINATION, AMBIGUOUS,
  CONFLICT, NOT_FOUND, NO_RECIPIENT, QUEUE_FULL, EXPIRED, VERIFICATION,
  INSTALL, USER_CANCELLED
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
  val displayName: String, // 1..128 characters
  val username: String?, // 1..64 characters when present
  val state: ApprovalState,
  val generation: Long,
  val approvedAt: Instant,
  val revokedAt: Instant?
)

data class RecipientApprovalDraft(
  val id: RecipientId?, // null = resolve by identity; non-null = existing row that must match the identity
  val privateChatId: PrivateChatId,
  val displayName: String, // 1..128 characters
  val username: String? // 1..64 characters when present
)

class TokenRecord(
  val generation: TokenGeneration, // >= 1; generation 0 is the absence of a token
  val replacedAt: Instant,
  private val token: Secret
) : AutoCloseable {
  init { require(generation.value >= 1) { "token generation starts at 1" } }
  fun <T> useToken(block: (ByteArray) -> T): T
  override fun close()
  override fun toString(): String = "TokenRecord(redacted)"
}
```

A token replacement writes the token and its new generation in one authenticated vault record. It never splits them across DataStore and the vault. The record is serialized as a versioned big-endian binary envelope `0x01 || generation(8) || replacedAtEpochMillis(8) || tokenUtf8` and stored as one `Secret`. Generation starts at 1; generation 0 means no token. Consumers that do not need the token use the `TokenAuthority` port and receive only the generation. Re-approving a revoked recipient reuses the same `RecipientId`, sets `APPROVED`, clears `revokedAt`, increments `generation`, and updates `approvedAt`; old deliveries carry the old generation and are invalid. The store allocates every approval generation from the persisted row; callers never supply it. The store resolves a draft by its encrypted identity plus HMAC lookup: a matching row is reused even when `draft.id` is null, and a non-null `draft.id` must match that identity or the store rejects the draft with `FailureKind.VALIDATION`. `ConsentSnapshot.generation` is 0 for the implicit disabled default and increments by one on each material local change. `RecipientApproval.generation` starts at 1 on first approval and increments on re-approval. Generations are never reused.

### Safe notices

```kotlin
sealed interface NoticeFields

data class SmsFields(
  val ruleLabel: String,
  val simLabel: String?, // only when approved and available
  val simIncluded: Boolean // user approved SIM; null label + included = Unknown, excluded = Not included
) : NoticeFields

data class CallFields(
  val kind: CallKind,
  val durationSeconds: Long?, // null = unavailable, 0 = measured zero
  val contactLabel: String?,
  val simLabel: String?,
  val number: String?,
  val includedFields: Set<CallField> // always contains CATEGORY; distinguishes Not included from Unknown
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

enum class CallKind { INCOMING, OUTGOING, MISSED, REJECTED, BLOCKED }
enum class CallField { CATEGORY, DURATION, CONTACT, SIM, NUMBER }
```

`SmsFields` has no body, text, OTP, or arbitrary payload slot. The SMS formatter always adds the fixed withheld-content marker. `CallFields` contains only fields the user approved and the platform actually supplied. `includedFields` records the approval decision so the formatter can distinguish `Unknown` (approved but unavailable) from `Not included` (not approved). `CATEGORY` is mandatory for a call notice; `SafeNotice.occurredAt` is always included, so there is no optional time field. Missing duration is `null`; a measured zero is `0`. Never infer a contact, number, SIM, or call kind the platform did not provide. Unknown or unsupported platform categories are rejected by policy, not displayed as an invented `UNKNOWN` call kind.

### Delivery and authority

`AmbiguityReason`, `SendOutcome`, `ApprovedDestination`, `DeliveryState`, `DeliveryRecord`, `DeliveryAuthority`, `AuthorityChange`, `AuthoritySnapshot`, `InsertResult` and `FanoutResult` are introduced in P01. This lets P01 declare the repository ports and P03 declare the transport port without later interface changes. P06 adds `AmbiguousResolution`, the delivery policies, state machine and worker.

```kotlin
enum class DeliveryState {
  PENDING, SENDING, RETRYING, SENT, FAILED, AMBIGUOUS, CANCELLED, EXPIRED
}

enum class AmbiguityReason { LEASE_EXPIRED, NETWORK_TIMEOUT, UNKNOWN_ACK }

enum class AmbiguousResolution { MARK_FAILED, MARK_CANCELLED } // explicit local review of an AMBIGUOUS row

data class DeliveryRecord(
  val id: DeliveryId,
  val eventId: EventId,
  val feature: Feature,             // derived from the events row on read; never duplicated in the deliveries table
  val approvalId: RecipientId,
  val approvalGeneration: Long,
  val consentGeneration: Long,
  val tokenGeneration: TokenGeneration,
  val policyVersion: Int,
  val state: DeliveryState,
  val attempt: Int,                 // completed automatic send attempts; starts at 0
  val manualRetryCount: Int,        // explicit user retries; starts at 0, max 3
  val nextDueAt: Instant,
  val expiresAt: Instant,
  val leaseId: String?,             // 1..64 safe characters when present
  val leaseUntil: Instant?,
  val ambiguity: AmbiguityReason?,  // non-null exactly while state == AMBIGUOUS
  val safeError: String?,           // 1..256 allowlisted characters when present
  val remoteMessageId: String?,     // 1..64 safe characters; never a token or chat ID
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
  val monitoringStartedAt: Instant?,
  val capability: CapabilitySnapshot,
  val policyVersion: Int
)

data class ApprovedDestination(
  val approvalId: RecipientId,
  val chatId: PrivateChatId,
  val generation: Long,
  val expectedTokenGeneration: TokenGeneration // transport must not send with a different token
)

sealed interface SendOutcome {
  data class Sent(val remoteMessageId: String?) : SendOutcome // remoteMessageId 1..64 safe characters when present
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
  NO_CONSENT, POLICY_OUTDATED, NO_RECIPIENT, NO_TOKEN, PERMISSION_MISSING,
  NOTIFICATION_UNAVAILABLE, UNSUPPORTED, MONITORING_UNAVAILABLE, UNKNOWN
}

sealed interface Readiness {
  data object Ready : Readiness
  data class Blocked(val reasons: Set<ReadinessReason>) : Readiness // non-empty
}

data class ReadinessInput(
  val settings: Settings,
  val consents: Map<Feature, ConsentSnapshot>,
  val approvedRecipients: Int,
  val tokenPresent: Boolean,
  val capability: CapabilitySnapshot,
  val monitoringAvailable: Boolean,
  val currentPolicyVersion: Int // PolicyVersions for the feature
)

sealed interface NoticeDecision {
  data class Allowed(val notice: SafeNotice) : NoticeDecision
  data class Denied(val reason: DenialReason) : NoticeDecision
}

enum class DenialReason {
  NO_CONSENT, POLICY_OUTDATED, NO_CAPABILITY, NOTIFICATION_UNAVAILABLE,
  MONITORING_UNAVAILABLE, NO_RECIPIENT, NO_TOKEN, INACTIVE, HISTORICAL,
  NO_RULE_MATCH, RULE_DISABLED, AMBIGUOUS_SENDER, UNSUPPORTED_CATEGORY,
  INVALID_INPUT, FUTURE_EVENT, UNKNOWN
}
```

### Pairing, bot and updates

```kotlin
data class BotIdentity(val botId: Long, val username: String, val displayName: String) // username 1..64, displayName 1..128 characters

data class PairingCandidate(
  val updateId: Long,
  val chatId: PrivateChatId,
  val displayName: String, // 1..128 characters
  val username: String? // 1..64 characters when present
)

enum class PairingState { OPEN, CANDIDATE, CONFIRMED, CANCELLED, EXPIRED }

data class PairingSession(
  val id: String, // 1..64 safe characters
  val startedAt: Instant,
  val expiresAt: Instant,
  val startUpdateId: Long, // >= 0; latest acknowledged update at session start
  val state: PairingState,
  val candidates: List<PairingCandidate> // at most 5
)

data class ReleaseCandidate(
  val packageName: String, // 1..255 characters, dotted Java package name; must equal the installed package
  val versionCode: Int, // > 0
  val versionName: String, // 1..64 characters
  val minSdk: Int, // >= 29
  val assetName: String, // ^relaytrax-[0-9A-Za-z._-]+\.apk$
  val downloadUrl: String, // 1..2,048 characters; validated GitHub origin only, never an arbitrary manifest URL
  val sizeBytes: Long, // 1..150 MiB
  val sha256: String, // 64 lowercase hex characters
  val releasedAt: Instant, // ISO-8601 UTC
  val changelog: String // 1..4,000 characters
)

data class InstalledIdentity(
  val packageName: String, // 1..255 characters, dotted Java package name
  val versionCode: Int, // > 0
  val signerSha256: Set<String> // 1..8 lowercase 64-character SHA-256 values
)

data class SignerTrust(
  val expectedSha256: Set<String>, // 1..8 lowercase 64-character SHA-256 values from RELAY_RELEASE_CERT_SHA256; debug uses the debug signer set
  val allowDebugSigner: Boolean
)

data class VerifiedApk(val file: Path, val manifest: ReleaseManifest, val signerSha256: Set<String>) // signer set 1..8

sealed interface InstallHandoff {
  data object Launched : InstallHandoff
  data object UserCancelled : InstallHandoff
  data object PermissionDenied : InstallHandoff
  data object Unavailable : InstallHandoff
}
```

## Phase-owned contract types

These complete the shared signatures. Phase files may add private helpers, but these public shapes must not drift without an ADR.

### Type introduction map

A phase may use only a type introduced by itself or an earlier phase. The sections below are grouped by concern, not by phase; this table is the ordering contract. Concrete adapters, Room stores, Compose screens and test-only classes are introduced by the phase whose Files section lists them; this table names the shared contracts and phase-owned domain/policy types.

| Phase | Introduces |
|---|---|
| P00 | `Feature`, `PermissionKind`, `CapabilityStatus`, `CapabilityResult`, `CapabilitySnapshot`, `DeviceInfo`, `Outcome`, `Failure`, `FailureKind`, `Clock`, `IdFactory`, `PermissionProbe`, `DeviceInfoProvider`, `CapabilityEvaluator` |
| P01 | Identity/time value classes, `MonotonicClock`, `DispatcherProvider`, `Secret`, `SecretHandle`, `FieldAad`, `EventIdentity`, `PolicyVersions`, `Limits`, `ConsentSnapshot`, `ApprovalState`, `RecipientApproval`, `RecipientApprovalDraft`, `TokenRecord`, `NoticeFields`, `SmsFields`, `CallFields`, `SafeNotice`, `CallKind`, `CallField`, `SenderKeyKind`, `SenderKindHint`, `SenderInput`, `SenderKey`, `SenderRule`, `SenderRuleDraft`, `DeliveryState`, `AmbiguityReason`, `DeliveryRecord`, `DeliveryAuthority`, `AuthorityChange`, `AuthoritySnapshot`, `ApprovedDestination`, `SendOutcome`, `InsertResult`, `FanoutResult`, `Cursor`, `HistoryItem`, `HistoryFilter`, `Page`, `LocalStats`, `RetentionKind`, `RetentionCandidate`, `RetentionDecision`, `RetentionDecisionEntry`, `RetentionReport`, `UpdateOutcome`, `UpdateHistoryItem`, `Settings`, `ThemeMode`, `LockMethod`, `LockTimeout`, `MonitoringState`, `MonitoringIntent`, and the repository, security and authority-change ports (`AuthorityChangeBus`; `AuthorityProvider` is P06) |
| P02 | `GuardedArea`, `LockSession`, `LockState`, `AppLockController`, `MonitoringStatus`, `MonitoringController`, `ReadinessReason`, `Readiness`, `ReadinessInput`, `ReadinessPolicy` |
| P03 | `NotificationTransport`, `TokenAuthority`, `NoticeFormatter`, `BotIdentity`, `PairingCandidate`, `PairingState`, `PairingSession`, `WebhookInfo` |
| P04 | `SenderNormalizer`, `SenderRuleValidator`, `SmsNoticeInput`, `SmsNoticeContext`, `SmsNoticePolicy`, `NoticeDecision`, `DenialReason`, `PlatformNoticeSource`, `NoticeSession`, `SourceApproval`, `PlatformNoticeEvent` with the `Sms` variant |
| P05 | `UnsupportedCallCategory`, `CategoryResult`, `CallCategoryMapper`, `CallSummaryInput`, `CallFieldPolicy`, `CallNoticePolicy`, `CallNoticeContext`, `CallLogWatermark`, `CallLogWatermarkStore`, and the `PlatformNoticeEvent.Call` variant |
| P06 | `DeliveryEvent`, `DeliveryStateMachine`, `DeliveryAuthorization`, `AuthorizationDecision`, `AmbiguousResolution`, `RetryPolicy`, `RetryDecision`, `DeliveryCoordinator`, `DeliveryWorker`, `QueueScheduler`, `AuthorityProvider`, `JitterSource` |
| P07 | `HistoryScreen`, `HistoryDetailScreen`, `HistoryViewModel`, `SettingsScreen`, `SettingsViewModel`, `RetentionPolicy`, `RetentionWorker`, `RoomHistoryStore`, `RoomRetentionStore` |
| P08 | `NotificationController`, `PermissionMonitor`, `MiuiDiagnostics`, `BootPolicy`, `BootDecision`, `DiagnosticReport`, and the Android monitoring/source/receiver/service implementations |
| P09 | `ReleaseManifest`, `ReleaseCandidate`, `InstalledIdentity`, `VerifiedApk`, `InstallHandoff`, `DownloadedApk`, `UpdateDecision`, `SignerTrust`, `VerificationReport`, `ReleaseSource`, `PackageVerifier`, `InstallLauncher`, `UpdatePolicy`, `UpdateCoordinator` |
| P10 | `SyntheticScenarioHarness`, `SyntheticCase`, `ScenarioResult`, `SafeDiagnostic`, `DiagnosticSanitizer`; build-time tool contracts `ReleaseMetadata`, `ReleaseManifestGenerator`, `ReleaseArtifactVerifier` |
| P11 | `AcceptanceStatus`, `AcceptanceGate`, `AcceptanceRecord`, `ReleaseRequirements`, `ReleaseEvidence`, `ReleaseAuthorization`, `ReleaseDecision`, `ReleaseGate`, `DeviceTestRecord` |

### Capability, settings and SMS/call inputs

```kotlin
sealed interface CapabilityResult {
  data object Ready : CapabilityResult
  data object Denied : CapabilityResult
  data object Unsupported : CapabilityResult
  data object Unknown : CapabilityResult
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class LockMethod { BIOMETRIC, DEVICE_CREDENTIAL } // v1 uses OS credential fallback; no app-specific PIN
enum class LockTimeout { IMMEDIATE, THIRTY_SECONDS, ONE_MINUTE, FIVE_MINUTES }
enum class GuardedArea { HISTORY, SETTINGS, DESTINATIONS } // SETTINGS covers rules, call settings and updates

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
  val id: RuleId?, // null = create; non-null = edit the existing rule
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
  val simRegion: String?, // ISO 3166-1 alpha-2 when the platform exposes it; null = unknown
  val deviceId: DeviceId,
  val deviceLabel: String
)

data class SmsNoticeContext(
  val consent: ConsentSnapshot,
  val capability: CapabilitySnapshot,
  val monitoringState: MonitoringState,
  val monitoringStartedAt: Instant?,
  val policyVersion: Int,
  val activationBoundary: Instant, // feature-level max(consent.grantedAt, monitoringStartedAt); policy also requires each rule's enabledAt
  val now: Instant,
  val includeSim: Boolean,
  val phoneRegion: String? // Settings.phoneRegion; used for local numeric normalization
)

data class CallLogWatermark(val lastId: Long, val lastDate: Instant) // empty-log initialization is (0, Instant.EPOCH)

interface CallLogWatermarkStore {
  suspend fun read(): CallLogWatermark?
  suspend fun advance(next: CallLogWatermark): Outcome<CallLogWatermark> // monotonic max only; never moves backwards
}

data class CallSummaryInput(
  val eventId: EventId,
  val callLogId: Long, // Android CallLog.Calls._ID; required to prove new-only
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
  val monitoringStartedAt: Instant?,
  val policyVersion: Int,
  val activationBoundary: Instant, // max(consent.grantedAt, monitoringStartedAt)
  val watermark: CallLogWatermark?, // null = feature not initialized; policy denies
  val now: Instant,
  val allowedFields: Set<CallField> // computed from settings, capability and the fields this event actually supplied
)

enum class UnsupportedCallCategory { VOICEMAIL, ANSWERED_EXTERNALLY, UNKNOWN_PLATFORM_VALUE, INVALID }

sealed interface CategoryResult {
  data class Supported(val kind: CallKind) : CategoryResult
  data class Unsupported(val reason: UnsupportedCallCategory) : CategoryResult
}
```

### Repository and delivery result types

```kotlin
sealed interface InsertResult {
  data object Inserted : InsertResult
  data object AlreadyPresent : InsertResult
} // a different payload for the same event identity is Outcome.Failure with FailureKind.CONFLICT, not an InsertResult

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
  data class ResolveAmbiguous(val resolution: AmbiguousResolution) : DeliveryEvent
  data class ManualRetry(val duplicateRiskAcknowledged: Boolean) : DeliveryEvent
}

data class Cursor(val value: String)

data class HistoryItem(
  val id: DeliveryId,
  val eventId: EventId,
  val feature: Feature,
  val occurredAt: Instant,
  val deviceLabel: String, // 1..64 characters
  val recipientLabel: String, // 1..128 characters; decrypted local display name, never the chat ID
  val state: DeliveryState,
  val ambiguity: AmbiguityReason?, // non-null exactly when state == AMBIGUOUS
  val safeError: String?, // 1..256 allowlisted characters when present
  val remoteMessageId: String?, // 1..64 safe characters; never a token or chat ID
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
  val total: Long, // equals the sum of the fields below
  val sent: Long,
  val pending: Long,
  val sending: Long,
  val retrying: Long,
  val ambiguous: Long,
  val failed: Long,
  val cancelled: Long,
  val expired: Long
)

enum class RetentionKind { EVENT, DELIVERY, AUDIT, UPDATE }

data class RetentionCandidate(
  val recordId: String, // opaque row identity; never a phone number or chat ID
  val kind: RetentionKind,
  val createdAt: Instant,
  val updatedAt: Instant, // retention anchor: terminal updated_at for deliveries, occurred_at for audit/update rows
  val state: DeliveryState?,
  val leaseUntil: Instant?,
  val expiresAt: Instant?
)

sealed interface RetentionDecision {
  data object Keep : RetentionDecision
  data object Delete : RetentionDecision
  data object Expire : RetentionDecision
}

data class RetentionDecisionEntry(
  val candidate: RetentionCandidate,
  val decision: RetentionDecision
)

data class RetentionReport(
  val eventsDeleted: Int,
  val deliveriesDeleted: Int,
  val auditsDeleted: Int,
  val updatesDeleted: Int,
  val expired: Int
)

enum class UpdateOutcome {
  CHECKED_NO_UPDATE, DOWNLOAD_FAILED, VERIFICATION_FAILED, INSTALL_LAUNCHED,
  INSTALL_CANCELLED, INSTALL_FAILED, INSTALLED
}

data class UpdateHistoryItem(
  val versionCode: Int, // > 0
  val versionName: String, // 1..64 characters
  val outcome: UpdateOutcome,
  val occurredAt: Instant,
  val safeFailure: String? // 1..256 characters
)
```

### Platform lifecycle and updater types

```kotlin
data class SourceApproval(
  val feature: Feature,
  val consentGeneration: Long,
  val capability: CapabilitySnapshot
)

interface NoticeSession {
  val events: Flow<PlatformNoticeEvent>
  fun close() // idempotent
}

sealed interface PlatformNoticeEvent {
  data class Sms(val input: SmsNoticeInput) : PlatformNoticeEvent
  data class Call(val input: CallSummaryInput) : PlatformNoticeEvent
}

sealed interface BootDecision {
  data object Start : BootDecision
  data class StayInactive(val reasons: Set<ReadinessReason>) : BootDecision // non-empty
}

data class MonitoringStatus(val state: MonitoringState, val startedAt: Instant?)

data class DiagnosticReport(
  val monitoringState: MonitoringState,
  val capability: CapabilitySnapshot,
  val batteryOptimizationIgnored: Boolean?,
  val buildFingerprint: String, // 1..256 characters, sanitized
  val notes: List<String> // at most 10 allowlisted entries of 1..128 characters
)

data class WebhookInfo(val configured: Boolean) // never expose the webhook URL; it may contain a secret path

data class ReleaseManifest(
  val schema: Int, // must be 1
  val packageName: String, // 1..255 characters, dotted Java package name
  val versionCode: Int, // > 0
  val versionName: String, // 1..64 characters
  val minSdk: Int, // >= 29
  val assetName: String, // ^relaytrax-[0-9A-Za-z._-]+\.apk$
  val sizeBytes: Long, // 1..150 MiB
  val sha256: String, // 64 lowercase hex characters
  val releasedAt: Instant, // ISO-8601 UTC
  val changelog: String // 1..4,000 characters
)

sealed interface UpdateDecision {
  data class Available(val candidate: ReleaseCandidate) : UpdateDecision
  data object None : UpdateDecision
  data class Rejected(val failure: Failure) : UpdateDecision
}

data class DownloadedApk(val file: Path, val sha256: String, val sizeBytes: Long) // sha256 64 lowercase hex; sizeBytes 1..150 MiB

sealed interface VerificationReport {
  data object Valid : VerificationReport
  data class Invalid(val failure: Failure) : VerificationReport
}
```

## Settings and DataStore

`SettingsStore` exposes an immutable validated `Settings` and an atomic transform. No token, chat ID, phone number, sender key, or notice payload is stored in DataStore. Store only nonsecret preferences and opaque local IDs.

```kotlin
data class Settings(
  val deviceId: DeviceId,
  val deviceLabel: String,                 // 1..64; default "This device" until edited
  val theme: ThemeMode,                    // default SYSTEM
  val phoneRegion: String?,                // ISO 3166-1 alpha-2; null until chosen/derived
  val smsIncludeSim: Boolean,              // default false
  val callCategories: Set<CallKind>,       // default empty
  val callFields: Set<CallField>,          // default CATEGORY, DURATION; CATEGORY is mandatory
  val autostart: Boolean,                  // default false
  val retentionDays: Int,                  // 7, 30, 90, 180; default 30
  val appLockEnabled: Boolean,             // default false
  val appLockMethod: LockMethod?,          // null when disabled
  val lockTimeout: LockTimeout,            // default IMMEDIATE
  val disclosureVersion: Int,              // default 0
  val onboardingCompletedAt: Instant?,     // null until completed
  val monitoringIntent: MonitoringIntent,  // persisted user intent; default INACTIVE
  val lastCallLogId: Long?,                // new-only watermark; the only persisted copy
  val lastCallLogDate: Instant?,           // paired with lastCallLogId; both null or both non-null
  val botId: Long?,                        // nonsecret display metadata
  val botUsername: String?,
  val lastUpdateCheckAt: Instant?          // 6h cache
)
```

`SettingsStore.update(transform: (Settings) -> Outcome<Settings>): Outcome<Settings>` runs a validated atomic DataStore edit; concurrent writers cannot partially merge a set. Reject invalid labels, retention values, regions, call fields/categories, and impossible lock states. A call-field set must contain `CATEGORY`; `lastCallLogId` and `lastCallLogDate` are either both null or both non-null; `appLockMethod` is null exactly when app lock is disabled; `deviceId` is immutable after first persist. `DataStoreCallLogWatermarkStore` is an adapter over `SettingsStore`; it never writes a second watermark or a separate DataStore key.

## Persistence

Foreign keys are enabled. Coupled writes use Room transactions. Deletion policy is explicit. Store encrypted fields as authenticated envelopes `version || nonce || ciphertext`; use AES-256-GCM with a 12-byte nonce and AAD bound to alias, table, and row ID. Use HMAC-SHA256 keyed hashes for equality lookup and uniqueness where a randomized ciphertext cannot be indexed. No plaintext fallback.

| Table | Fields / constraints |
|---|---|
| `sms_rules` | `id` PK; `sender_key_hash` BLOB NOT NULL (HMAC); `sender_key_ciphertext` BLOB NOT NULL; `sender_kind` TEXT; `region` TEXT; `label` TEXT; `enabled` INTEGER; `sim_scope` TEXT NOT NULL (`*` = any); `enabled_at` INTEGER; `created_at`; `updated_at`; UNIQUE(`sender_key_hash`,`sim_scope`). No plaintext sender key. |
| `consent` | `feature` PK; `enabled`; `generation`; `policy_version`; `granted_at`; `updated_at`. Generation only increases; never reused after revocation. |
| `recipient_approvals` | `id` PK; `chat_id_hash` BLOB NOT NULL UNIQUE (HMAC); `identity_ciphertext` BLOB NOT NULL (chat ID, display name, username); `state`; `generation`; `approved_at`; `revoked_at`; `updated_at`. Re-approval reuses the row and increments generation. |
| `events` | `id` PK; `feature`; `device_id`; `occurred_at`; `payload_ciphertext` BLOB NOT NULL; `policy_version`; `created_at`; INDEX(`feature`,`occurred_at`), INDEX(`created_at`). No raw body or OTP column. |
| `deliveries` | `id` PK; `event_id` FK events RESTRICT; `approval_id` FK recipient_approvals RESTRICT; `approval_generation`; `consent_generation`; `token_generation`; `policy_version`; `state`; `attempt`; `manual_retry_count`; `due_at`; `expires_at`; `lease_id`; `lease_until`; `ambiguity`; `safe_error`; `remote_message_id`; `created_at`; `updated_at`; UNIQUE(`event_id`,`approval_id`); INDEX(`state`,`due_at`), INDEX(`lease_until`), INDEX(`approval_id`). |
| `audit_events` | `id` PK; `action` TEXT; `result` TEXT; `occurred_at`; `safe_detail` TEXT?; INDEX(`occurred_at`). No bodies, tokens, chat IDs or phone numbers. |
| `update_history` | `id` PK; `candidate_version_code`; `candidate_version_name`; `outcome`; `occurred_at`; `safe_failure` TEXT?; INDEX(`occurred_at`). |

The Telegram token is not a Room row. `TokenManager` reads/writes one authenticated `TokenRecord` through `SecretVault`; the generation lives inside that record. After any token write, reconcile: cancel pending/retrying deliveries whose `token_generation` differs from the current record, and turn a sending row with a stale generation into `AMBIGUOUS`. Startup reconciliation covers a crash between the vault write and cancellation.

Encryption keys are Android Keystore AES-256-GCM keys. The lookup HMAC key is a separate Keystore-backed key. Key loss or corruption fails closed with a typed error and a local reset flow; no plaintext fallback. v1 does not rotate the HMAC key; if it is lost, encrypted rules/recipients must be re-entered.

Set `android:allowBackup="false"`, exclude the database, DataStore, cache and update files from backup/transfer, and test the rules on API 29 and the current target. No destructive production Room migration. Export schemas and test migration fixtures.

## Storage and repository ports

These interfaces are declared in P01 so later phases never have to widen a shipped interface. Implementations arrive in the phase named in the port table. A new method requires an ADR and updated tests.

```kotlin
interface SettingsStore {
  fun observe(): Flow<Settings>
  suspend fun get(): Settings
  suspend fun update(transform: (Settings) -> Outcome<Settings>): Outcome<Settings>
}

interface ConsentStore {
  suspend fun get(feature: Feature): ConsentSnapshot
  suspend fun setLocalConsent(feature: Feature, enabled: Boolean, policyVersion: Int): Outcome<ConsentSnapshot>
}

interface RecipientStore {
  suspend fun list(): List<RecipientApproval>
  suspend fun upsertApproval(draft: RecipientApprovalDraft): Outcome<RecipientApproval>
  suspend fun revokeLocally(id: RecipientId): Outcome<AuthorityChange.ApprovalRevoked>
}

interface SmsRuleStore {
  suspend fun list(): List<SenderRule>
  suspend fun save(rule: SenderRule): Outcome<RuleId>
  suspend fun setEnabled(id: RuleId, enabled: Boolean): Outcome<Unit>
  suspend fun delete(id: RuleId): Outcome<Unit>
}

interface EventRepository {
  suspend fun insertIfAbsent(notice: SafeNotice): Outcome<InsertResult>
}

interface DeliveryRepository {
  suspend fun enqueueAll(notice: SafeNotice, authorities: List<DeliveryAuthority>, now: Instant): Outcome<FanoutResult>
  suspend fun get(id: DeliveryId): Outcome<DeliveryRecord>
  suspend fun claimDue(now: Instant, leaseId: String, leaseDuration: Duration, limit: Int): List<DeliveryRecord>
  suspend fun recoverStale(now: Instant): Outcome<Int>
  suspend fun cancelInvalidated(change: AuthorityChange, now: Instant): Outcome<Int>
  suspend fun countOutstanding(): Int
  suspend fun save(record: DeliveryRecord, expectedUpdatedAt: Instant): Outcome<Unit>
  suspend fun complete(id: DeliveryId, leaseId: String, outcome: SendOutcome): Outcome<Unit>
}

interface HistoryStore {
  suspend fun page(filter: HistoryFilter, cursor: Cursor?, limit: Int): Page<HistoryItem>
  fun observeStats(): Flow<LocalStats>
  suspend fun clearTerminal(before: Instant): Outcome<Int>
}

interface UpdateHistoryStore {
  suspend fun record(item: UpdateHistoryItem): Outcome<Unit>
  suspend fun recent(limit: Int): List<UpdateHistoryItem>
}

interface RetentionStore {
  suspend fun nextBatch(kind: RetentionKind, now: Instant, limit: Int): List<RetentionCandidate>
  suspend fun apply(decisions: List<RetentionDecisionEntry>): Outcome<RetentionReport>
}
```

`DeliveryRepository.enqueueAll` is idempotent for an identical `(event_id, approval_id)` tuple and returns the existing delivery ID. A different payload for an existing event ID is a `CONFLICT` and rejects the whole fan-out as `FanoutResult.Rejected` with `FailureKind.CONFLICT`. `save` uses `expectedUpdatedAt` as an optimistic compare-and-set. `RetentionStore.apply` is one transaction per batch and never purges an active lease; `RetentionStore.nextBatch(EVENT)` returns only events with no referencing delivery.

## Ports and ownership

| Contract | Defined in | Implemented in | Notes |
|---|---|---|---|
| `Clock`, `MonotonicClock`, `IdFactory`, `DispatcherProvider`, `JitterSource` | domain | app/tests | fake clocks, fixed jitter and dispatchers in tests |
| `SettingsStore`, `ConsentStore`, `RecipientStore`, `SmsRuleStore`, `EventRepository`, `DeliveryRepository`, `HistoryStore`, `UpdateHistoryStore`, `RetentionStore`, `CallLogWatermarkStore` | domain | `:core:data` | suspend I/O; Flow for observation; `CallLogWatermarkStore` arrives in P05 |
| `SecretVault`, `FieldCipher`, `KeyedHasher`, `AppLockController` | domain | `:core:security` | no plaintext fallback |
| `LocalResetUseCase` | domain | app/data | explicit local reset only; never automatic |
| `PermissionProbe`, `DeviceInfoProvider`, `MonitoringController`, `PlatformNoticeSource`, `NotificationController`, `PermissionMonitor`, `MiuiDiagnostics` | domain | `:core:platform` / app | supported platform APIs only |
| `TokenAuthority` | domain | `:core:telegram` | exposes only the current token generation; never the token |
| `NotificationTransport` | domain | `:core:telegram` | typed `SafeNotice` only; checks `ApprovedDestination.expectedTokenGeneration` |
| `AuthorityProvider`, `AuthorityChangeBus` | domain | app composition root | assembles current authority; broadcasts invalidation changes |
| `NoticeFormatter` | domain | `:core:domain` | one canonical plain-text formatter used by previews and transport |
| `ReleaseSource`, `PackageVerifier`, `InstallLauncher` | domain | `:core:update` / app | no Android types in domain; verifier receives `SignerTrust` |
| `ReadinessPolicy`, `SmsNoticePolicy`, `CallNoticePolicy`, `RetentionPolicy`, `BootPolicy` | domain | domain | pure, deterministic, injectable clock |
| `RetryPolicy`, `DeliveryStateMachine`, `DeliveryAuthorization` | `:core:delivery` | `:core:delivery` | pure, deterministic, injectable clock; not domain ports, module-local delivery policies |

Review-added port signatures:

```kotlin
interface TokenAuthority { suspend fun currentGeneration(): Outcome<TokenGeneration> } // Success(TokenGeneration(0)) when no token exists

interface NotificationTransport { suspend fun send(notice: SafeNotice, destination: ApprovedDestination): SendOutcome }

interface AuthorityProvider {
  suspend fun snapshot(feature: Feature, approvalId: RecipientId): Outcome<AuthoritySnapshot>
  suspend fun authorities(feature: Feature): Outcome<List<DeliveryAuthority>>
}

interface AuthorityChangeBus {
  fun emit(change: AuthorityChange)
  fun observe(): Flow<AuthorityChange>
}

fun interface JitterSource { fun nextFactor(): Double } // 0.8..1.2 inclusive

object NoticeFormatter { fun format(notice: SafeNotice, zone: ZoneId): Outcome<String> } // 1..3,500 UTF-16 units; overflow is a typed failure

interface PermissionMonitor { fun observe(): Flow<CapabilitySnapshot> }

interface NotificationController {
  fun showActive(status: MonitoringStatus): Outcome<Unit>
  fun clear(): Outcome<Unit>
}

interface MonitoringController {
  suspend fun startLocally(): Outcome<MonitoringState>
  suspend fun stopLocally(): Outcome<Unit>
  fun observe(): Flow<MonitoringStatus>
}

interface PlatformNoticeSource {
  fun open(approval: SourceApproval): Outcome<NoticeSession>
}
```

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

- Fan-out is all-or-nothing per event: `DeliveryCoordinator.enqueue(notice)` is the only production caller; it obtains the current authorities from `AuthorityProvider.authorities(notice.feature)`, revalidates every entry, and calls `DeliveryRepository.enqueueAll(notice, authorities, now)`. `enqueueAll` validates every destination and the queue cap, inserts the event if absent and all destination rows in one Room transaction, and returns per-recipient results. It delegates the event insert to `EventRepository.insertIfAbsent` inside the same transaction; production code must not call `EventRepository.insertIfAbsent` separately. An empty authority list returns `FanoutResult.Rejected` with `FailureKind.NO_RECIPIENT` and inserts nothing. Never partially fan out.
- `enqueue` and `enqueueAll` report business rejections (no recipient, queue full, conflicting payload, policy denial) as `Outcome.Success(FanoutResult.Rejected(failure))`; `Outcome.Failure` is reserved for storage or infrastructure errors that prevent the transaction. Callers branch on `FanoutResult.Rejected.failure.kind`, not on `Outcome.Failure`, for these cases. A policy or authority mismatch during enqueue is `FanoutResult.Rejected` with `FailureKind.VALIDATION` and a safe message. When the delegated `EventRepository.insertIfAbsent` reports `Outcome.Failure` with `FailureKind.CONFLICT`, `enqueueAll` converts it to `FanoutResult.Rejected` with `FailureKind.CONFLICT`; direct callers of `insertIfAbsent` still see the failure.
- An identical `(eventId, approvalId)` re-enqueue is idempotent and returns the existing `DeliveryId`. A different `SafeNotice` payload for an existing `eventId` is a `CONFLICT` and rejects the whole fan-out; it never overwrites an event.
- Queue cap is 1,000 outstanding destination deliveries (`PENDING`, `SENDING`, `RETRYING`, `AMBIGUOUS`). A full queue returns `FanoutResult.Rejected` with `FailureKind.QUEUE_FULL`; never silently drop.
- State transitions: `PENDING`/`RETRYING` -> `SENDING` -> `SENT`/`RETRYING`/`FAILED`/`AMBIGUOUS`; `PENDING`/`RETRYING` -> `CANCELLED`/`EXPIRED`; `SENDING` never becomes `CANCELLED` directly (a cancel becomes `AMBIGUOUS`); `FAILED` -> `PENDING` only on an explicit confirmed manual retry; `AMBIGUOUS` -> `FAILED`/`CANCELLED` only through explicit `resolveAmbiguous`, or -> `PENDING` on an explicit duplicate-risk-acknowledged manual retry. `SENT`/`CANCELLED`/`EXPIRED` never become pending. `ambiguity` is non-null exactly while the row is `AMBIGUOUS`; any transition out of `AMBIGUOUS` clears it, and the audit entry preserves the safe reason. `DeliveryRecord.feature` is read from the events row; the deliveries table does not duplicate it.
- Claim is a transactional lease. A stale lease becomes `AMBIGUOUS` if an external request might have occurred. Completion is compare-and-set against the active lease. No exactly-once claim.
- Authorization is re-checked at dequeue and immediately before dispatch against the current consent generation, approval generation, token generation, policy version, monitoring state and capability snapshot. Mismatch cancels or blocks; unknown denies. `DEGRADED` is allowed only when the feature's own capability is ready; `INACTIVE`, `STARTING`, `STOPPING` and `BLOCKED` deny.
- `DeliveryCoordinator.cancelInvalidated(change)` maps changes explicitly: `ConsentChanged(feature)` cancels pending rows for that feature; `ApprovalRevoked(id)` cancels that approval; `TokenReplaced` cancels rows with the old token generation; `PolicyChanged` cancels rows with the old policy version; `MonitoringStopped` cancels all pending rows. `SENDING` rows become `AMBIGUOUS`, never silently resent.
- Retry: base 30 s, factor 2, cap 1 h, jitter +/-20%, honor server `retry_after`, maximum 8 automatic attempts, expiry 7 days. `attempt` is the count of completed automatic sends and starts at 0; a send that returns a retryable failure increments it before scheduling. No busy loops. Work input contains IDs only, never payloads or tokens.
- Manual retry is allowed only for `FAILED` or `AMBIGUOUS`, before `expiresAt`, when current authorization permits, and while `manualRetryCount < 3`. `DeliveryCoordinator.retryManually(id, duplicateRiskAcknowledged)` loads the row, applies `DeliveryStateMachine.transition(..., ManualRetry)`, and saves with the expected `updatedAt`. It increments `manualRetryCount`, resets `attempt` to 0, sets `PENDING`, clears the lease, `ambiguity` and `safeError`, and keeps the original `expiresAt`. An `AMBIGUOUS` retry requires explicit duplicate-risk acknowledgement. It is a new audited attempt, never a rewrite of sent evidence.
- `DeliveryCoordinator.resolveAmbiguous(id, resolution)` is the only way to close an `AMBIGUOUS` row without sending. `MARK_FAILED` transitions to `FAILED`; `MARK_CANCELLED` transitions to `CANCELLED`. It requires an explicit local confirmation, writes an audit entry, never sends, and never changes the original `expiresAt`.
- `DeliveryCoordinator.cancel(id)` transitions a pending or retrying row to `CANCELLED`; a `SENDING` row becomes `AMBIGUOUS` because the external request may already be accepted.
- `SENT` requires a valid acknowledgement. Ambiguous outcomes are visible and require user review before retry. Local stop/revoke cancels future sends; in-flight accepted requests may be irreversible.
- Formatting is part of the transport contract: `NotificationTransport.send` calls `NoticeFormatter.format` and returns a permanent `VERIFICATION` failure if the notice cannot be formatted within the text bound. It never truncates or sends a partial notice.

## Notice text format

`NoticeFormatter` is the only formatter. It is pure and deterministic: the same `SafeNotice` and `ZoneId` always produce the same text. It returns `Outcome<String>`; a length outside 1..3,500 UTF-16 units or a missing mandatory field is a typed `VERIFICATION` failure, never truncation.

- Time uses `DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT)` with the supplied zone.
- Lines use `\n`; there is no trailing newline. Labels are fixed English.
- `Unknown` means the field was approved/included but the platform did not supply it. `Not included` means the user did not approve it. Never fabricate a value.
- SMS always includes the fixed marker `Content: withheld by RelayTrax`; no body slot exists.
- `CATEGORY` is always present for a call. `Duration` distinguishes a measured zero (`0s`) from unavailable (`Unknown`) and not approved (`Not included`).

```text
RelayTrax SMS notice
Device: <deviceLabel>
Rule: <ruleLabel>
Received: <occurredAt>
SIM: <simLabel | Unknown | Not included>
Content: withheld by RelayTrax
```

```text
RelayTrax call notice
Device: <deviceLabel>
Category: <Incoming|Outgoing|Missed|Rejected|Blocked> call
Started: <occurredAt>
Duration: <h m s | 0s | Unknown | Not included>
Contact: <contactLabel | Unknown | Not included>
Number: <number | Unknown | Not included>
SIM: <simLabel | Unknown | Not included>
```

Contact and number are sanitized and bounded to 128 characters; `ruleLabel`, `deviceLabel` and `simLabel` are bounded to 64. A value containing control characters is replaced with `Unknown` and a safe diagnostic; it is never emitted raw.

## Policy versions and re-consent

- `PolicyVersions` is the only source of current disclosure, SMS and call policy versions. Bump a version only with an ADR and a migration note.
- A consent record stores the exact version the user accepted. If an enabled feature's stored version differs from the current version, readiness is blocked with `POLICY_OUTDATED`; the UI must show the new disclosure and require a fresh local decision. Consent is never silently upgraded.
- Re-consent increments the consent generation and emits `AuthorityChange.ConsentChanged`; pending deliveries with the old generation or policy version are cancelled by `DeliveryCoordinator.cancelInvalidated`.
- At startup, a policy-version mismatch emits `AuthorityChange.PolicyChanged` once and blocks readiness until re-consent. It never silently rewrites stored consent.
- `Settings.disclosureVersion` records the last displayed disclosure. A material disclosure change bumps the relevant feature policy version as well, so acceptance cannot be inferred from an old display.

## Retention rules

`RetentionPolicy` is deterministic and uses `Clock`, never wall-clock guesses:

| Record | Rule |
|---|---|
| `PENDING`, `RETRYING` | Keep until terminal or until `expiresAt`; at expiry return `Expire` (state `EXPIRED`). Never delete while a lease is active. |
| `SENDING` | Never expire or delete; keep the row until P06 recovers a stale lease to `AMBIGUOUS`. |
| `AMBIGUOUS` | Keep until the user resolves it or explicitly clears it; never auto-delete as an unresolved delivery. |
| `SENT`, `FAILED`, `CANCELLED`, `EXPIRED` | Delete after `retentionDays` measured from the terminal `updatedAt`. |
| `events` | Delete an unreferenced event after `retentionDays` measured from `createdAt`; never delete while a delivery references it. `RetentionStore.nextBatch(EVENT)` returns only unreferenced events; the FK RESTRICT enforces the rule. |
| `audit_events` | Delete after 30 days. |
| `update_history` | Delete after 30 days. |

`RetentionWorker` runs bounded batches in one transaction, reports safe counts, and leaves orphan cleanup to a second transactional pass. Clearing history never deletes pending or ambiguous work.

## Foreground service and degraded monitoring

- API 29-33: the `dataSync` foreground service may run while monitoring is active, with the persistent visible notification and stop action.
- API 34+: `dataSync` is time-limited by the OS. When the system signals timeout, the service must stop and re-evaluate: `DEGRADED` when at least one enabled feature remains healthy, otherwise `BLOCKED`; keep the manifest `SMS_RECEIVED` receiver active if permission allows, and the app composition then schedules `CallLogReconciliationWorker` at the platform minimum periodic interval (15 minutes) to read only new call-log rows above the watermark. No restart loop, no hidden service, no permission bypass.
- In `DEGRADED`, SMS notices may continue through the manifest receiver; call summaries are best-effort and visibly delayed. The UI must say which feature is degraded and keep stop reachable.
- `MonitoringState.DEGRADED` means at least one enabled feature is healthy while at least one enabled feature is blocked or delayed. If no enabled feature is healthy, the state is `BLOCKED`.
- A user stop cancels the reconciliation worker, closes all sessions and clears the indicator. The app never labels a suspended feature as active.

## Lock route matrix

When app lock is enabled, the following applies. Emergency stop is always reachable from the dashboard and the monitoring notification.

| Route | Locked behavior |
|---|---|
| Dashboard / monitoring status | Visible; start requires unlock; stop always allowed |
| Onboarding and disclosure | Visible until onboarding completes; no monitoring can start |
| History list and detail | Guarded |
| Settings | Guarded |
| SMS rules and call settings | Guarded |
| Telegram token and destinations | Guarded |
| Updates | Guarded |
| Lock screen | Unguarded |
| Permission dialogs and OS settings handoff | Unguarded |

Process recreation always restores `Locked`; no route bypasses the gate through a deep link.

## Pairing protocol bounds

- One in-memory session per device, 5-minute lifetime, at most 5 candidates. Process death cancels the session; expired or reused sessions are denied.
- Before opening, call `getWebhookInfo`. A configured webhook is a `CONFLICT`; never delete it.
- At start, call `getUpdates(offset=-1, limit=1)` to learn the latest update ID. Poll only with `offset=startUpdateId+1`, `limit=100`, `timeout=0`, `allowed_updates=["message"]`, every 2 seconds.
- Accept only private, non-bot `/start` messages whose `message.date` is at or after `session.startedAt` (second precision). Do not auto-confirm. A `409` from `getUpdates` is a shared-bot conflict; cancel the session and show the reason.
- On confirm or cancel, acknowledge consumed updates with `offset=maxSeenUpdateId+1`. Document that pairing consumes bot-wide updates and is a sequential user procedure, not a distributed lock.

## Defaults and limits

Centralize in `Limits.kt`; test boundary values; revise only through an ADR. These are engineering defaults, not owner-confirmed requirements.

| Limit | Value |
|---|---|
| Outstanding destination deliveries | 1,000 |
| Delivery expiry | 7 days |
| Retry attempts | 8 automatic |
| Manual retries | 3 |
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
| Short code | 3-8 digits |
| Canonical alphanumeric sender | 1-32 characters |
| Notice text | 1-3,500 UTF-16 units |
| Pairing session / candidates / poll | 5 min / 5 / 2 s |
| Call-log reconciliation interval (degraded) | 15 min platform minimum |
| Call-log reconciliation batch | 50 rows |
| Retention batch | 100 records |
| Update history entries | 20 recent |
| Expected signer certificates | 1-8 |
| Release manifest schema | 1 |
| Telegram token | 20-256 characters |
| Bot username / chat display name | 64 / 128 characters |
| Contact label | 1-128 characters |
| Safe error / audit detail | 1-256 characters |
| Release package name | 1-255 characters, dotted Java package name |
| Release asset name | `^relaytrax-[0-9A-Za-z._-]+\.apk$` |
| Release SHA-256 | 64 lowercase hex characters |
| Lease ID | 1-64 safe characters |
| Remote message ID | 1-64 characters, safe charset |
| Release version name | 1-64 characters |
| Release download URL | 1-2,048 characters |
| Diagnostic code / message | 1-64 / 1-256 characters |
| Build fingerprint | 1-256 characters |
| History page | 1-100, default 50 |
| Search query | 0-64 characters |
| Update redirects | 5 |
| Free-space margin before download | 50 MiB |
| Clock future skew | 5 min |

## Logging and diagnostics

Logs, crash output and diagnostics contain only allowlisted enums, counts, durations, versions and bounded safe messages. Never log tokens, chat IDs, phone numbers, sender keys, SMS content, notice payloads, APK URLs with credentials, or signing secrets. Use a `DiagnosticSanitizer` with an allowlist. `DiagnosticReport.notes` is capped at 10 allowlisted entries of 1-128 characters; `buildFingerprint` is 1-256 characters and sanitized; no free-form device data. No analytics, telemetry, third-party crash SDK, or remote administration. No screenshots or test artifacts with real communications.
