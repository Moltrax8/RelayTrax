package com.moltrax.relaytrax.domain

/**
 * Central engineering bounds from the architecture. These are defaults, not owner-confirmed
 * product requirements; change them only with an ADR and updated boundary tests.
 */
object Limits {
    const val MIN_ANDROID_API: Int = 29

    const val MAX_OUTSTANDING_DELIVERIES: Int = 1_000
    const val DELIVERY_EXPIRY_DAYS: Long = 7
    const val MAX_AUTOMATIC_ATTEMPTS: Int = 8
    const val MAX_MANUAL_RETRIES: Int = 3
    const val RETRY_BASE_SECONDS: Long = 30
    const val RETRY_CAP_SECONDS: Long = 3_600
    const val RETRY_JITTER_FRACTION: Double = 0.2
    const val CLAIM_LEASE_SECONDS: Long = 120
    const val WORKER_BATCH: Int = 20

    val RETENTION_DAYS_ALLOWED: Set<Int> = setOf(7, 30, 90, 180)
    const val DEFAULT_RETENTION_DAYS: Int = 30
    const val AUDIT_RETENTION_DAYS: Long = 30
    const val UPDATE_CHECK_CACHE_MINUTES: Long = 15

    const val MAX_APK_BYTES: Long = 150L * 1024 * 1024
    const val MAX_RELEASE_MANIFEST_BYTES: Long = 64L * 1024
    const val MAX_CHANGELOG_CHARACTERS: Int = 4_000
    const val MAX_TELEGRAM_RESPONSE_BYTES: Long = 64L * 1024
    const val MAX_GITHUB_RESPONSE_BYTES: Long = 1024L * 1024

    const val DEVICE_LABEL_MAX: Int = 64
    const val MAX_APPROVED_RECIPIENTS: Int = 20
    const val MAX_SMS_RULES: Int = 500
    const val RULE_LABEL_MAX: Int = 64
    const val RAW_SENDER_MAX: Int = 64
    const val SHORT_CODE_MIN: Int = 3
    const val SHORT_CODE_MAX: Int = 8
    const val ALPHANUMERIC_MAX: Int = 32
    const val NOTICE_TEXT_MAX: Int = 3_500

    const val PAIRING_SESSION_MINUTES: Long = 5
    const val PAIRING_MAX_CANDIDATES: Int = 5
    const val PAIRING_POLL_SECONDS: Long = 2
    const val CALL_LOG_RECONCILE_MINUTES: Long = 15
    const val CALL_LOG_RECONCILE_BATCH: Int = 50
    const val RETENTION_BATCH: Int = 100
    const val UPDATE_HISTORY_RECENT: Int = 20
    const val MAX_SIGNER_CERTIFICATES: Int = 8
    const val RELEASE_MANIFEST_SCHEMA: Int = 1

    const val TELEGRAM_TOKEN_MIN: Int = 20
    const val TELEGRAM_TOKEN_MAX: Int = 256
    const val BOT_USERNAME_MAX: Int = 64
    const val CHAT_DISPLAY_NAME_MAX: Int = 128
    const val CONTACT_LABEL_MAX: Int = 128
    const val SAFE_ERROR_MAX: Int = 256
    const val PACKAGE_NAME_MAX: Int = 255
    const val RELEASE_VERSION_NAME_MAX: Int = 64
    const val RELEASE_DOWNLOAD_URL_MAX: Int = 2_048

    const val DIAGNOSTIC_CODE_MAX: Int = 64
    const val DIAGNOSTIC_MESSAGE_MAX: Int = 256
    const val BUILD_FINGERPRINT_MAX: Int = 256
    const val HISTORY_PAGE_MAX: Int = 100
    const val HISTORY_PAGE_DEFAULT: Int = 50
    const val SEARCH_QUERY_MAX: Int = 64
    const val UPDATE_REDIRECTS_MAX: Int = 5
    const val FREE_SPACE_MARGIN_BYTES: Long = 50L * 1024 * 1024
    const val CLOCK_FUTURE_SKEW_MINUTES: Long = 5

    const val MAX_SIM_SCOPE_LENGTH: Int = 10
    const val MIN_CONSENT_POLICY_VERSION: Int = 1
}
