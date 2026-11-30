package com.moltrax.relaytrax.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.moltrax.relaytrax.SystemClock
import com.moltrax.relaytrax.data.db.DatabaseFactory
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.data.repository.DataStoreSettingsStore
import com.moltrax.relaytrax.data.repository.RoomConsentStore
import com.moltrax.relaytrax.data.repository.RoomDeliveryRepository
import com.moltrax.relaytrax.data.repository.RoomEventRepository
import com.moltrax.relaytrax.data.repository.RoomHistoryStore
import com.moltrax.relaytrax.data.repository.RoomRecipientStore
import com.moltrax.relaytrax.data.repository.RoomRetentionStore
import com.moltrax.relaytrax.data.repository.RoomSmsRuleStore
import com.moltrax.relaytrax.data.repository.RoomUpdateHistoryStore
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.ConsentStore
import com.moltrax.relaytrax.domain.ports.DeliveryRepository
import com.moltrax.relaytrax.domain.ports.DispatcherProvider
import com.moltrax.relaytrax.domain.ports.EventRepository
import com.moltrax.relaytrax.domain.ports.FieldCipher
import com.moltrax.relaytrax.domain.ports.HistoryStore
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.KeyedHasher
import com.moltrax.relaytrax.domain.ports.LocalResetUseCase
import com.moltrax.relaytrax.domain.ports.AppLockController
import com.moltrax.relaytrax.domain.ports.MonitoringController
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.diagnostics.FeasibilityNotifications
import com.moltrax.relaytrax.monitoring.UnavailableMonitoringController
import com.moltrax.relaytrax.platform.AndroidPermissionProbe
import com.moltrax.relaytrax.security.AndroidAppLockController
import com.moltrax.relaytrax.security.BiometricCredentialVerifier
import com.moltrax.relaytrax.security.VaultTokenRecordStore
import com.moltrax.relaytrax.telegram.BotApiClient
import com.moltrax.relaytrax.telegram.TelegramTransport
import com.moltrax.relaytrax.telegram.TokenManager
import com.moltrax.relaytrax.telegram.UrlConnectionTelegramHttp
import com.moltrax.relaytrax.domain.ports.NotificationTransport
import com.moltrax.relaytrax.domain.ports.TokenRecordStore
import com.moltrax.relaytrax.domain.ports.MonotonicClock
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.domain.ports.RetentionStore
import com.moltrax.relaytrax.domain.ports.SecretVault
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.ports.SmsRuleStore
import com.moltrax.relaytrax.domain.ports.UpdateHistoryStore
import com.moltrax.relaytrax.security.KeystoreFieldCipher
import com.moltrax.relaytrax.security.KeystoreKeyMarker
import com.moltrax.relaytrax.security.KeystoreKeyedHasher
import com.moltrax.relaytrax.security.KeystoreVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Production dispatchers. */
class AndroidDispatcherProvider : DispatcherProvider {
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default
    override val main: CoroutineDispatcher = Dispatchers.Main
}

/** Random opaque identifier source; never a hardware identifier. */
object UuidIdFactory : IdFactory {
    override fun next(): String = UUID.randomUUID().toString()
}

/** Monotonic elapsed time for leases. */
object AndroidMonotonicClock : MonotonicClock {
    private val start = System.nanoTime()

    override fun elapsedMillis(): Long = (System.nanoTime() - start) / 1_000_000
}

/** In-process authority invalidation bus. Startup reconciliation covers process death. */
class InProcessAuthorityChangeBus : AuthorityChangeBus {
    private val changes = MutableSharedFlow<AuthorityChange>(extraBufferCapacity = 64)

    override fun emit(change: AuthorityChange) {
        changes.tryEmit(change)
    }

    override fun observe(): Flow<AuthorityChange> = changes
}

/** State exposed to the startup gate. */
sealed interface StartupState {
    data object Opening : StartupState
    data class Failed(val failure: Failure) : StartupState
    data class Ready(val database: RelayDatabase, val repositories: Repositories) : StartupState
}

/**
 * Composition root.
 *
 * Manual constructor injection keeps the asynchronous, fail-closed database open explicit.
 * There is deliberately no service locator and no destructive Room fallback.
 */
class AppContainer(
    private val context: Context,
) : LocalResetUseCase {

    val dispatchers: DispatcherProvider = AndroidDispatcherProvider()
    val clock: Clock = SystemClock
    val monotonicClock: MonotonicClock = AndroidMonotonicClock
    val ids: IdFactory = UuidIdFactory

    val authorityChanges: AuthorityChangeBus = InProcessAuthorityChangeBus()
    private val fieldKeyMarker = KeystoreKeyMarker(context, "keystore-field-key.required")
    private val lookupKeyMarker = KeystoreKeyMarker(context, "keystore-lookup-key.required")
    val fieldCipher: FieldCipher = KeystoreFieldCipher(fieldKeyMarker)
    val keyedHasher: KeyedHasher = KeystoreKeyedHasher(lookupKeyMarker)
    val secretVault: SecretVault = KeystoreVault(context, fieldCipher, fieldKeyMarker)

    private val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        scope = dataStoreScope,
        produceFile = {
            File(context.filesDir, "datastore/relaytrax_settings.preferences_pb").also { file ->
                file.parentFile?.mkdirs()
            }
        },
    )

    val settingsStore: SettingsStore = DataStoreSettingsStore(
        dataStore = dataStore,
        idFactory = ids,
        clock = clock,
        dispatchers = dispatchers,
    )

    val tokenRecordStore: TokenRecordStore = VaultTokenRecordStore(secretVault)
    val botApiClient = BotApiClient(UrlConnectionTelegramHttp())
    val tokenManager = TokenManager(tokenRecordStore, botApiClient, authorityChanges, settingsStore, clock)
    val notificationTransport: NotificationTransport = TelegramTransport(botApiClient, tokenManager)

    val permissionProbe: PermissionProbe = AndroidPermissionProbe(
        context = context,
        clock = clock,
        notificationChannelId = FeasibilityNotifications.CHANNEL_ID,
    )
    val monitoringController: MonitoringController = UnavailableMonitoringController(authorityChanges)

    /** Attached to the foreground activity so the OS prompt has a host. */
    val lockVerifier = BiometricCredentialVerifier(
        title = context.getString(R.string.lock_prompt_title),
        subtitle = context.getString(R.string.lock_prompt_subtitle),
    )
    val lockController: AppLockController = AndroidAppLockController(
        settings = settingsStore,
        verifier = lockVerifier,
        clock = clock,
        monotonic = monotonicClock,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    private val databaseFactory = DatabaseFactory(context, dispatchers)
    private val startMutex = Mutex()

    private val _startup = MutableStateFlow<StartupState>(StartupState.Opening)
    val startup: StateFlow<StartupState> = _startup.asStateFlow()

    /**
     * Opens the database once. A migration failure stays failed until an explicit local reset;
     * reopening is never attempted automatically with a destructive fallback.
     */
    suspend fun start() {
        startMutex.withLock {
            if (_startup.value is StartupState.Ready) return
            _startup.value = StartupState.Opening
            when (val opened = databaseFactory.open()) {
                is Outcome.Failure -> _startup.value = StartupState.Failed(opened.failure)
                is Outcome.Success -> {
                    _startup.value = StartupState.Ready(
                        database = opened.value,
                        repositories = buildRepositories(opened.value),
                    )
                }
            }
        }
    }

    /**
     * Explicit local reset after key loss or migration failure.
     *
     * Closes the database, clears DataStore, deletes vault values and both Keystore keys, then
     * deletes the encrypted database. It is never called automatically and never leaves a
     * plaintext fallback behind.
     */
    override suspend fun resetAll(): Outcome<Unit> = withContext(dispatchers.io) {
        startMutex.withLock {
            try {
                databaseFactory.close()
                dataStore.edit { preferences -> preferences.clear() }
                (secretVault as? KeystoreVault)?.deleteAll()
                (keyedHasher as? KeystoreKeyedHasher)?.deleteKey()
                fieldKeyMarker.clear()
                lookupKeyMarker.clear()
                databaseFactory.deleteDatabase()
                _startup.value = StartupState.Opening
                Outcome.Success(Unit)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Outcome.Failure(Failure(FailureKind.STORAGE, "Local reset could not be completed"))
            }
        }
    }

    private fun buildRepositories(database: RelayDatabase): Repositories {
        val events = RoomEventRepository(database, fieldCipher, clock)
        return Repositories(
            database = database,
            events = events,
            consent = RoomConsentStore(database, clock, authorityChanges),
            recipients = RoomRecipientStore(
                database = database,
                cipher = fieldCipher,
                hasher = keyedHasher,
                ids = ids,
                clock = clock,
                bus = authorityChanges,
            ),
            smsRules = RoomSmsRuleStore(database, fieldCipher, keyedHasher, clock),
            deliveries = RoomDeliveryRepository(database, events, ids, clock),
            history = RoomHistoryStore(database, fieldCipher, clock),
            updateHistory = RoomUpdateHistoryStore(database, ids),
            retention = RoomRetentionStore(database, clock),
        )
    }
}

/** Repositories assembled once the database is open. */
data class Repositories(
    val database: RelayDatabase,
    val events: EventRepository,
    val consent: ConsentStore,
    val recipients: RecipientStore,
    val smsRules: SmsRuleStore,
    val deliveries: DeliveryRepository,
    val history: HistoryStore,
    val updateHistory: UpdateHistoryStore,
    val retention: RetentionStore,
)
