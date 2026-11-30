package com.moltrax.relaytrax.platform.monitoring

import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SourceApproval
import com.moltrax.relaytrax.domain.policy.FeatureHealth
import com.moltrax.relaytrax.domain.policy.Readiness

/**
 * Everything the lifecycle controller needs to know about the rest of the app, read fresh each
 * time. The controller owns the state machine; this supplies the facts.
 */
interface MonitoringInputs {
    /** Whether monitoring may start at all: consent, recipient, token, permissions, notifications. */
    suspend fun readiness(): Readiness

    /**
     * Health of each feature the user enabled. [serviceRunning] is false after a data-sync timeout
     * or on a process start with no service: a feature that needs the service is then delayed,
     * while one served by a manifest receiver (SMS) can still be healthy.
     */
    suspend fun enabledFeatureHealth(serviceRunning: Boolean): Map<Feature, FeatureHealth>

    /** The approval to open a source for [feature], or null if it may not be opened now. */
    suspend fun approval(feature: Feature): SourceApproval?
}

/** Starts and stops the visible foreground service. Never restarts it on its own. */
interface ServiceLauncher {
    fun start(): Outcome<Unit>
    fun stop()
}

/** Receives the open sources so something upstream can turn their events into notices. */
interface SessionHost {
    fun attach(sessions: Map<Feature, NoticeSession>)
    fun detach()
}
