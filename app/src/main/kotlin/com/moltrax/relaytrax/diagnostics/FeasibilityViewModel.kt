package com.moltrax.relaytrax.diagnostics

import androidx.lifecycle.ViewModel
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.DeviceInfo
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator
import com.moltrax.relaytrax.domain.ports.DeviceInfoProvider
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

data class FeasibilityUiState(
    val deviceInfo: DeviceInfo? = null,
    val capability: CapabilitySnapshot? = null,
    val smsCapability: CapabilityResult = CapabilityResult.Unknown,
    val callCapability: CapabilityResult = CapabilityResult.Unknown,
    val notificationReady: Boolean = false,
)

data class PermissionRequest(val permissions: List<PermissionKind>)

/**
 * Diagnostics state holder.
 *
 * Refreshes only when asked (initial load, resume, manual refresh or a permission result).
 * It never requests a permission implicitly.
 */
class FeasibilityViewModel(
    private val permissionProbe: PermissionProbe,
    private val deviceInfoProvider: DeviceInfoProvider,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeasibilityUiState())
    val uiState: StateFlow<FeasibilityUiState> = _uiState.asStateFlow()

    private val permissionRequestChannel = Channel<PermissionRequest>(Channel.BUFFERED)
    val permissionRequests: Flow<PermissionRequest> = permissionRequestChannel.receiveAsFlow()

    init {
        refresh()
    }

    fun refresh() {
        val snapshot = permissionProbe.snapshot()
        _uiState.value = FeasibilityUiState(
            deviceInfo = deviceInfoProvider.read(),
            capability = snapshot,
            smsCapability = CapabilityEvaluator.evaluate(snapshot, Feature.SMS_NOTICE),
            callCapability = CapabilityEvaluator.evaluate(snapshot, Feature.CALL_SUMMARY),
            notificationReady = snapshot.notificationReady,
        )
    }

    /** Requests exactly the permissions that gate [feature] through the standard OS flow. */
    fun onRequestPermission(feature: Feature) {
        enqueueRequest(permissionProbe.requiredFor(feature))
    }

    /** Requests one optional or independently reported capability. */
    fun onRequestPermission(kind: PermissionKind) {
        enqueueRequest(setOf(kind))
    }

    fun onPermissionResult() {
        refresh()
    }

    private fun enqueueRequest(kinds: Set<PermissionKind>) {
        if (kinds.isEmpty()) return
        permissionRequestChannel.trySend(PermissionRequest(kinds.toList()))
    }
}
