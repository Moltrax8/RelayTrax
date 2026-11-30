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
import com.moltrax.relaytrax.data.repository.RoomAuditLog
import com.moltrax.relaytrax.delivery.AppAuthorityProvider
import com.moltrax.relaytrax.delivery.DeliveryCoordinator
import com.moltrax.relaytrax.delivery.DeliveryRunner
import com.moltrax.relaytrax.delivery.QueueScheduler
import com.moltrax.relaytrax.delivery.RetentionWorker
import com.moltrax.relaytrax.delivery.RetentionScheduler
import com.moltrax.relaytrax.delivery.WorkManagerRetentionScheduler
import com.moltrax.relaytrax.delivery.RetryPolicy
import com.moltrax.relaytrax.delivery.WorkManagerQueueScheduler
import com.moltrax.relaytrax.domain.ports.JitterSource
import com.moltrax.relaytrax.diagnostics.FeasibilityNotifications
import com.moltrax.relaytrax.data.repository.DataStoreCallLogWatermarkStore
import com.moltrax.relaytrax.domain.EventIdentity
import com.moltrax.relaytrax.feature.dashboard.AppReadinessInputProvider
import com.moltrax.relaytrax.feature.dashboard.ReadinessInputProvider
import com.moltrax.relaytrax.lifecycle.AppMonitoringInputs
import com.moltrax.relaytrax.lifecycle.DiagnosticsLog
import com.moltrax.relaytrax.lifecycle.LateMonitoringController
import com.moltrax.relaytrax.lifecycle.MonitoringComposition
import com.moltrax.relaytrax.lifecycle.MonitoringServices
import com.moltrax.relaytrax.lifecycle.WorkManagerReconciliationScheduler
import com.moltrax.relaytrax.platform.android.AndroidCallLogChangeSource
import com.moltrax.relaytrax.platform.android.AndroidCallLogReader
import com.moltrax.relaytrax.platform.android.AndroidNotificationController
import com.moltrax.relaytrax.platform.android.AndroidServiceLauncher
import com.moltrax.relaytrax.platform.android.AndroidSimInfoProvider
import com.moltrax.relaytrax.platform.android.NotificationTexts
import com.moltrax.relaytrax.platform.monitoring.AndroidMonitoringController
import com.moltrax.relaytrax.platform.source.AndroidPlatformNoticeSource
import com.moltrax.relaytrax.platform.source.CallEventFactory
import com.moltrax.relaytrax.platform.source.DeviceIdentity
import com.moltrax.relaytrax.platform.source.PlatformNoticeHub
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
import com.moltrax.relaytrax.update.UpdateFeature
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
    /** Forwards to the real controller once local data is open; until then nothing can start but stop works. */
    val monitoringController: LateMonitoringController =
        LateMonitoringController(onStopBeforeReady = { authorityChanges.emit(AuthorityChange.MonitoringStopped) })

    val noticeHub = PlatformNoticeHub()

    val notificationController = AndroidNotificationController(
        context,
        NotificationTexts(
            channelName = context.getString(R.string.monitoring_channel_name),
            title = context.getString(R.string.monitoring_notification_title),
            starting = context.getString(R.string.monitoring_notification_starting),
            active = context.getString(R.string.monitoring_notification_active),
            degraded = context.getString(R.string.monitoring_notification_degraded),
            blocked = context.getString(R.string.monitoring_notification_blocked),
            stopping = context.getString(R.string.monitoring_notification_stopping),
            stopLabel = context.getString(R.string.monitoring_notification_stop),
        ),
    )
    private val serviceLauncher = AndroidServiceLauncher(context)

    /** The monitoring pieces, or null while local data is not open. */
    fun monitoringServices(): MonitoringServices? =
        (startup.value as? StartupState.Ready)?.repositories?.monitoring

    /** Facts for readiness decisions that need the open database; used by the boot path. */
    fun readinessInputs(): ReadinessInputProvider {
        val ready = startup.value as? StartupState.Ready ?: error("Local data is not open")
        return AppReadinessInputProvider(
            settings = settingsStore,
            consent = ready.repositories.consent,
            recipients = ready.repositories.recipients,
            probe = permissionProbe,
            hasToken = { ((tokenManager.currentGeneration() as? Outcome.Success)?.value?.value ?: 0L) >= 1 },
        )
    }

    /** Called when the app comes to the foreground: health is re-derived, never assumed. */
    suspend fun onAppResumed() {
        monitoringServices()?.controller?.reevaluate()
    }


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
                    val repositories = buildRepositories(opened.value)
                    _startup.value = StartupState.Ready(database = opened.value, repositories = repositories)
                    startDelivery(repositories.delivery)
                    startMonitoring(repositories.monitoring)
                    reconcileUpdate(repositories.updates)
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

    private var deliveryObserver: kotlinx.coroutines.Job? = null

    val retentionScheduler: RetentionScheduler = WorkManagerRetentionScheduler(context)

    /**
     * Startup reconciliation, then follow authority changes for the life of the process. Anything
     * missed while the process was dead is covered by the reconciliation, never by a resend.
     */
    /** If an update was handed to the installer and the new version is now running, record it. */
    private suspend fun reconcileUpdate(updates: UpdateFeature?) {
        try {
            updates?.coordinator?.reconcileInstalledVersion()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            // Bookkeeping only; it must never affect startup.
        }
    }

    private suspend fun startDelivery(services: DeliveryServices) {
        services.coordinator.reconcileToken()
        deliveryObserver?.cancel()
        deliveryObserver = services.coordinator.observe(authorityChanges, dataStoreScope)
        services.nextDueAt()?.let { services.scheduler.scheduleAt(it) }
        retentionScheduler.schedule()
    }

    /** Re-derives monitoring from saved intent; a restarted process never assumes the previous state. */
    private suspend fun startMonitoring(services: MonitoringServices) {
        services.composition.start()
        services.controller.reconcileOnProcessStart()
    }

    private fun buildMonitoring(
        consentStore: ConsentStore,
        recipientStore: RecipientStore,
        smsRuleStore: SmsRuleStore,
        delivery: DeliveryServices,
    ): MonitoringServices {
        val identity = EventIdentity(keyedHasher)
        val device: suspend () -> DeviceIdentity = {
            val current = settingsStore.get()
            DeviceIdentity(current.deviceId, current.deviceLabel)
        }
        val watermarks = DataStoreCallLogWatermarkStore(settingsStore)
        val callLog = AndroidCallLogReader(context)
        val diagnostics = DiagnosticsLog(clock)
        val readiness = AppReadinessInputProvider(
            settings = settingsStore,
            consent = consentStore,
            recipients = recipientStore,
            probe = permissionProbe,
            hasToken = { ((tokenManager.currentGeneration() as? Outcome.Success)?.value?.value ?: 0L) >= 1 },
        )
        val composition = MonitoringComposition(
            scope = dataStoreScope,
            monitoring = monitoringController,
            consent = consentStore,
            settings = settingsStore,
            smsRules = smsRuleStore,
            probe = permissionProbe,
            watermarks = watermarks,
            coordinator = delivery.coordinator,
            callEvents = CallEventFactory(identity, device),
            clock = clock,
            diagnostics = diagnostics,
            reconciliation = WorkManagerReconciliationScheduler(context),
            sdkInt = android.os.Build.VERSION.SDK_INT,
        )
        val source = AndroidPlatformNoticeSource(
            hub = noticeHub,
            identity = identity,
            device = device,
            sims = AndroidSimInfoProvider(context),
            callLog = callLog,
            callChanges = AndroidCallLogChangeSource(context),
            watermarks = watermarks,
        )
        val controller = AndroidMonitoringController(
            settings = settingsStore,
            inputs = AppMonitoringInputs(consentStore, recipientStore, tokenManager, permissionProbe, readiness),
            notification = notificationController,
            service = serviceLauncher,
            source = source,
            host = composition,
            bus = authorityChanges,
            clock = clock,
            lastBootAt = { clock.now().minusMillis(android.os.SystemClock.elapsedRealtime()) },
        )
        monitoringController.attach(controller)
        return MonitoringServices(noticeHub, controller, composition, diagnostics, callLog)
    }

    private fun buildRepositories(database: RelayDatabase): Repositories {
        val events = RoomEventRepository(database, fieldCipher, clock)
        val consentStore = RoomConsentStore(database, clock, authorityChanges)
        val recipientStore = RoomRecipientStore(
            database = database,
            cipher = fieldCipher,
            hasher = keyedHasher,
            ids = ids,
            clock = clock,
            bus = authorityChanges,
        )
        val deliveryRepository = RoomDeliveryRepository(database, events, ids, clock)
        val authorityProvider = AppAuthorityProvider(
            consent = consentStore,
            recipients = recipientStore,
            tokens = tokenManager,
            monitoring = monitoringController,
            probe = permissionProbe,
        )
        val scheduler: QueueScheduler = WorkManagerQueueScheduler(context, clock)
        val delivery = DeliveryServices(
            coordinator = DeliveryCoordinator(
                repository = deliveryRepository,
                authority = authorityProvider,
                tokens = tokenManager,
                audit = RoomAuditLog(database, ids),
                scheduler = scheduler,
                clock = clock,
            ),
            runner = DeliveryRunner(
                repository = deliveryRepository,
                events = events,
                authority = authorityProvider,
                transport = notificationTransport,
                retryPolicy = RetryPolicy(RandomJitterSource),
                clock = clock,
                ids = ids,
            ),
            retention = RetentionWorker(RoomRetentionStore(database, clock), settingsStore, clock),
            scheduler = scheduler,
            nextDueAt = { deliveryRepository.nextDueAt() },
        )
        val smsRuleStore = RoomSmsRuleStore(database, fieldCipher, keyedHasher, clock)
        val monitoring = buildMonitoring(consentStore, recipientStore, smsRuleStore, delivery)
        val updateHistory = RoomUpdateHistoryStore(database, ids)
        return Repositories(
            database = database,
            events = events,
            consent = consentStore,
            recipients = recipientStore,
            smsRules = smsRuleStore,
            monitoring = monitoring,
            deliveries = deliveryRepository,
            delivery = delivery,
            history = RoomHistoryStore(database, fieldCipher, clock),
            updateHistory = updateHistory,
            retention = RoomRetentionStore(database, clock),
            updates = UpdateFeature.create(context, settingsStore, updateHistory, clock),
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
    val delivery: DeliveryServices,
    val monitoring: MonitoringServices,
    val history: HistoryStore,
    val updateHistory: UpdateHistoryStore,
    val retention: RetentionStore,
    val updates: UpdateFeature?,
)

/** The pieces the background worker and the rest of the app use to move notices. */
class DeliveryServices(
    val coordinator: DeliveryCoordinator,
    val runner: DeliveryRunner,
    val retention: RetentionWorker,
    val scheduler: QueueScheduler,
    private val nextDueAt: suspend () -> java.time.Instant?,
) {
    suspend fun nextDueAt(): java.time.Instant? = nextDueAt.invoke()
}

/** Jitter for retry delays; not security-sensitive. */
object RandomJitterSource : JitterSource {
    override fun fraction(): Double = kotlin.random.Random.nextDouble()
}
