package com.moltrax.relaytrax.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockTimeout
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ThemeMode
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.DispatcherProvider
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * DataStore-backed settings with an atomic validated transform.
 *
 * The device id is generated once and persisted; every later transform that tries to
 * change it is rejected. Invalid stored values fall back to safe defaults rather than
 * failing the app, but a missing device id is never invented on the fly during a read.
 */
class DataStoreSettingsStore(
    private val dataStore: DataStore<Preferences>,
    private val idFactory: IdFactory,
    private val clock: Clock,
    private val dispatchers: DispatcherProvider,
) : SettingsStore {

    override fun observe(): Flow<Settings> = flow {
        ensureDeviceId()
        emitAll(
            dataStore.data.map { preferences ->
                preferences.toSettings() ?: error("settings are unavailable")
            },
        )
    }.flowOn(dispatchers.io)

    override suspend fun get(): Settings = withContext(dispatchers.io) {
        ensureDeviceId()
        dataStore.data.first().toSettings() ?: error("settings are unavailable")
    }

    override suspend fun update(
        transform: (Settings) -> Outcome<Settings>,
    ): Outcome<Settings> = withContext(dispatchers.io) {
        ensureDeviceId()
        try {
            dataStore.edit { preferences ->
                val current = preferences.toSettings()
                    ?: throw AbortUpdate(Failure(FailureKind.STORAGE, "Settings are unavailable"))
                when (val result = transform(current)) {
                    is Outcome.Failure -> throw AbortUpdate(result.failure)
                    is Outcome.Success -> {
                        val next = result.value
                        if (next.deviceId != current.deviceId) {
                            throw AbortUpdate(
                                Failure(FailureKind.VALIDATION, "Device id is immutable"),
                            )
                        }
                        preferences.write(next)
                    }
                }
            }
            val saved = dataStore.data.first().toSettings()
                ?: return@withContext Outcome.Failure(
                    Failure(FailureKind.STORAGE, "Settings are unavailable"),
                )
            Outcome.Success(saved)
        } catch (abort: AbortUpdate) {
            Outcome.Failure(abort.failure)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: IllegalArgumentException) {
            Outcome.Failure(Failure(FailureKind.VALIDATION, "Settings value is invalid"))
        } catch (error: IllegalStateException) {
            Outcome.Failure(Failure(FailureKind.STORAGE, "Settings could not be saved"))
        } catch (error: Exception) {
            Outcome.Failure(Failure(FailureKind.STORAGE, "Settings could not be saved"))
        }
    }

    private suspend fun ensureDeviceId() {
        if (dataStore.data.first()[Keys.DEVICE_ID] != null) return
        dataStore.edit { preferences ->
            if (preferences[Keys.DEVICE_ID] == null) {
                preferences[Keys.DEVICE_ID] = DeviceId.create(idFactory).value
            }
        }
    }

    private fun Preferences.toSettings(): Settings? {
        val storedId = this[Keys.DEVICE_ID] ?: return null
        val deviceId = runCatching { DeviceId(storedId) }.getOrNull() ?: return null
        val defaults = Settings.default(deviceId)
        return runCatching {
            Settings(
                deviceId = deviceId,
                deviceLabel = this[Keys.DEVICE_LABEL] ?: defaults.deviceLabel,
                theme = enumOrDefault(Keys.THEME, defaults.theme),
                phoneRegion = this[Keys.PHONE_REGION],
                smsIncludeSim = this[Keys.SMS_INCLUDE_SIM] ?: defaults.smsIncludeSim,
                callCategories = this[Keys.CALL_CATEGORIES]
                    ?.mapNotNull { name -> CallKind.entries.firstOrNull { it.name == name } }
                    ?.toSet()
                    ?: defaults.callCategories,
                callFields = this[Keys.CALL_FIELDS]
                    ?.mapNotNull { name -> CallField.entries.firstOrNull { it.name == name } }
                    ?.toSet()
                    ?: defaults.callFields,
                autostart = this[Keys.AUTOSTART] ?: defaults.autostart,
                retentionDays = this[Keys.RETENTION_DAYS] ?: defaults.retentionDays,
                appLockEnabled = this[Keys.APP_LOCK_ENABLED] ?: defaults.appLockEnabled,
                appLockMethod = this[Keys.APP_LOCK_METHOD]
                    ?.let { name -> LockMethod.entries.firstOrNull { it.name == name } },
                lockTimeout = enumOrDefault(Keys.LOCK_TIMEOUT, defaults.lockTimeout),
                disclosureVersion = this[Keys.DISCLOSURE_VERSION] ?: defaults.disclosureVersion,
                onboardingCompletedAt = this[Keys.ONBOARDING_COMPLETED_AT]?.let(Instant::ofEpochMilli),
                monitoringIntent = enumOrDefault(Keys.MONITORING_INTENT, defaults.monitoringIntent),
                lastCallLogId = this[Keys.LAST_CALL_LOG_ID],
                lastCallLogDate = this[Keys.LAST_CALL_LOG_DATE]?.let(Instant::ofEpochMilli),
                botId = this[Keys.BOT_ID],
                botUsername = this[Keys.BOT_USERNAME],
                lastUpdateCheckAt = this[Keys.LAST_UPDATE_CHECK_AT]?.let(Instant::ofEpochMilli),
                monitoringStartedAt = this[Keys.MONITORING_STARTED_AT]?.let(Instant::ofEpochMilli),
            )
        }.getOrElse { defaults }
    }

    private inline fun <reified T : Enum<T>> Preferences.enumOrDefault(
        key: Preferences.Key<String>,
        default: T,
    ): T = this[key]?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default

    private fun MutablePreferences.write(settings: Settings) {
        this[Keys.DEVICE_ID] = settings.deviceId.value
        this[Keys.DEVICE_LABEL] = settings.deviceLabel
        this[Keys.THEME] = settings.theme.name
        settings.phoneRegion?.let { this[Keys.PHONE_REGION] = it } ?: remove(Keys.PHONE_REGION)
        this[Keys.SMS_INCLUDE_SIM] = settings.smsIncludeSim
        this[Keys.CALL_CATEGORIES] = settings.callCategories.map { it.name }.toSet()
        this[Keys.CALL_FIELDS] = settings.callFields.map { it.name }.toSet()
        this[Keys.AUTOSTART] = settings.autostart
        this[Keys.RETENTION_DAYS] = settings.retentionDays
        this[Keys.APP_LOCK_ENABLED] = settings.appLockEnabled
        settings.appLockMethod
            ?.let { this[Keys.APP_LOCK_METHOD] = it.name }
            ?: remove(Keys.APP_LOCK_METHOD)
        this[Keys.LOCK_TIMEOUT] = settings.lockTimeout.name
        this[Keys.DISCLOSURE_VERSION] = settings.disclosureVersion
        settings.onboardingCompletedAt
            ?.let { this[Keys.ONBOARDING_COMPLETED_AT] = it.toEpochMilli() }
            ?: remove(Keys.ONBOARDING_COMPLETED_AT)
        this[Keys.MONITORING_INTENT] = settings.monitoringIntent.name
        settings.lastCallLogId
            ?.let { this[Keys.LAST_CALL_LOG_ID] = it }
            ?: remove(Keys.LAST_CALL_LOG_ID)
        settings.lastCallLogDate
            ?.let { this[Keys.LAST_CALL_LOG_DATE] = it.toEpochMilli() }
            ?: remove(Keys.LAST_CALL_LOG_DATE)
        settings.botId?.let { this[Keys.BOT_ID] = it } ?: remove(Keys.BOT_ID)
        settings.botUsername?.let { this[Keys.BOT_USERNAME] = it } ?: remove(Keys.BOT_USERNAME)
        settings.lastUpdateCheckAt
            ?.let { this[Keys.LAST_UPDATE_CHECK_AT] = it.toEpochMilli() }
            ?: remove(Keys.LAST_UPDATE_CHECK_AT)
        settings.monitoringStartedAt
            ?.let { this[Keys.MONITORING_STARTED_AT] = it.toEpochMilli() }
            ?: remove(Keys.MONITORING_STARTED_AT)
    }

    private class AbortUpdate(val failure: Failure) : RuntimeException()

    private object Keys {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_LABEL = stringPreferencesKey("device_label")
        val THEME = stringPreferencesKey("theme")
        val PHONE_REGION = stringPreferencesKey("phone_region")
        val SMS_INCLUDE_SIM = booleanPreferencesKey("sms_include_sim")
        val CALL_CATEGORIES = stringSetPreferencesKey("call_categories")
        val CALL_FIELDS = stringSetPreferencesKey("call_fields")
        val AUTOSTART = booleanPreferencesKey("autostart")
        val RETENTION_DAYS = intPreferencesKey("retention_days")
        val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        val APP_LOCK_METHOD = stringPreferencesKey("app_lock_method")
        val LOCK_TIMEOUT = stringPreferencesKey("lock_timeout")
        val DISCLOSURE_VERSION = intPreferencesKey("disclosure_version")
        val ONBOARDING_COMPLETED_AT = longPreferencesKey("onboarding_completed_at")
        val MONITORING_INTENT = stringPreferencesKey("monitoring_intent")
        val LAST_CALL_LOG_ID = longPreferencesKey("last_call_log_id")
        val LAST_CALL_LOG_DATE = longPreferencesKey("last_call_log_date")
        val BOT_ID = longPreferencesKey("bot_id")
        val BOT_USERNAME = stringPreferencesKey("bot_username")
        val LAST_UPDATE_CHECK_AT = longPreferencesKey("last_update_check_at")
        val MONITORING_STARTED_AT = longPreferencesKey("monitoring_started_at")
    }
}
