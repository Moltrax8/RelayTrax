package com.moltrax.relaytrax.domain

import java.time.Instant

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class LockMethod { BIOMETRIC, DEVICE_CREDENTIAL }

enum class LockTimeout { IMMEDIATE, THIRTY_SECONDS, ONE_MINUTE, FIVE_MINUTES }

enum class MonitoringState { INACTIVE, STARTING, ACTIVE, DEGRADED, STOPPING, BLOCKED }

enum class MonitoringIntent { INACTIVE, ACTIVE }

/**
 * Non-secret preferences.
 *
 * No token, chat ID, phone number, sender key or notice payload is stored here.
 */
data class Settings(
    val deviceId: DeviceId,
    val deviceLabel: String,
    val theme: ThemeMode,
    val phoneRegion: String?,
    val smsIncludeSim: Boolean,
    val callCategories: Set<CallKind>,
    val callFields: Set<CallField>,
    val autostart: Boolean,
    val retentionDays: Int,
    val appLockEnabled: Boolean,
    val appLockMethod: LockMethod?,
    val lockTimeout: LockTimeout,
    val disclosureVersion: Int,
    val onboardingCompletedAt: Instant?,
    val monitoringIntent: MonitoringIntent,
    val lastCallLogId: Long?,
    val lastCallLogDate: Instant?,
    val botId: Long?,
    val botUsername: String?,
    val lastUpdateCheckAt: Instant?,
    /** When monitoring was last turned on; the activation boundary survives a process restart. */
    val monitoringStartedAt: Instant? = null,
) {
    init {
        Validation.requireBounded(deviceLabel, 1, Limits.DEVICE_LABEL_MAX, "device label")
        phoneRegion?.let { require(Validation.isIsoRegion(it)) { "phone region must be ISO 3166-1 alpha-2" } }
        require(retentionDays in Limits.RETENTION_DAYS_ALLOWED) {
            "retention days must be one of ${Limits.RETENTION_DAYS_ALLOWED}"
        }
        require(CallField.CATEGORY in callFields) { "call fields must contain CATEGORY" }
        require((lastCallLogId == null) == (lastCallLogDate == null)) {
            "lastCallLogId and lastCallLogDate must both be null or both be present"
        }
        lastCallLogId?.let { require(it >= 0) { "last call log id must not be negative" } }
        require((appLockMethod != null) == appLockEnabled) {
            "appLockMethod must be present exactly when app lock is enabled"
        }
        require(disclosureVersion >= 0) { "disclosure version must not be negative" }
        botId?.let { require(it > 0) { "bot id must be positive" } }
        botUsername?.let {
            Validation.requireBounded(it, 1, Limits.BOT_USERNAME_MAX, "bot username")
        }
    }

    companion object {
        fun default(deviceId: DeviceId): Settings = Settings(
            deviceId = deviceId,
            deviceLabel = "This device",
            theme = ThemeMode.SYSTEM,
            phoneRegion = null,
            smsIncludeSim = false,
            callCategories = emptySet(),
            callFields = setOf(CallField.CATEGORY, CallField.DURATION),
            autostart = false,
            retentionDays = Limits.DEFAULT_RETENTION_DAYS,
            appLockEnabled = false,
            appLockMethod = null,
            lockTimeout = LockTimeout.IMMEDIATE,
            disclosureVersion = 0,
            onboardingCompletedAt = null,
            monitoringIntent = MonitoringIntent.INACTIVE,
            lastCallLogId = null,
            lastCallLogDate = null,
            botId = null,
            botUsername = null,
            lastUpdateCheckAt = null,
        )
    }
}
