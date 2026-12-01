package com.moltrax.relaytrax.feature.updates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.domain.InstallHandoff
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.UpdateBlockReason
import com.moltrax.relaytrax.domain.UpdateDecision
import com.moltrax.relaytrax.domain.diagnostics.DiagnosticSanitizer
import com.moltrax.relaytrax.domain.VerifiedApk
import com.moltrax.relaytrax.update.UpdateCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the update screen shows. Failures carry only the app's own safe message. */
sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Unavailable : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Blocked(val reason: UpdateBlockReason) : UpdateUi
    data class Available(val candidate: ReleaseCandidate) : UpdateUi
    data class Downloading(val candidate: ReleaseCandidate, val done: Long, val total: Long) : UpdateUi
    data class Ready(val apk: VerifiedApk) : UpdateUi
    data class NeedsInstallPermission(val apk: VerifiedApk) : UpdateUi
    data object InstallerOpened : UpdateUi
    data object InstallCancelled : UpdateUi
    data class Failed(val message: String) : UpdateUi
}

/**
 * Drives check, download and install one explicit user step at a time. Nothing downloads without
 * a tap, and "installer opened" is not reported as installed.
 */
class UpdateViewModel(private val coordinator: UpdateCoordinator?, autoCheck: Boolean = false) : ViewModel() {

    private val _state = MutableStateFlow<UpdateUi>(if (coordinator == null) UpdateUi.Unavailable else UpdateUi.Idle)
    val state: StateFlow<UpdateUi> = _state.asStateFlow()
    private var job: Job? = null

    init {
        if (autoCheck) check()
    }

    fun check() {
        val updater = coordinator ?: return
        if (job?.isActive == true) return
        _state.value = UpdateUi.Checking
        job = viewModelScope.launch {
            _state.value = when (val result = updater.check(force = true)) {
                is Outcome.Failure -> UpdateUi.Failed(DiagnosticSanitizer.sanitize(result.failure).message)
                is Outcome.Success -> when (val decision = result.value) {
                    UpdateDecision.UpToDate -> UpdateUi.UpToDate
                    is UpdateDecision.Blocked -> UpdateUi.Blocked(decision.reason)
                    is UpdateDecision.Available -> UpdateUi.Available(decision.candidate)
                }
            }
        }
    }

    fun download(candidate: ReleaseCandidate) {
        val updater = coordinator ?: return
        if (job?.isActive == true) return
        _state.value = UpdateUi.Downloading(candidate, 0, candidate.manifest.sizeBytes)
        job = viewModelScope.launch {
            try {
                val result = updater.downloadAndVerify(candidate) { done, total ->
                    _state.value = UpdateUi.Downloading(candidate, done, total)
                }
                _state.value = when (result) {
                    is Outcome.Failure -> UpdateUi.Failed(DiagnosticSanitizer.sanitize(result.failure).message)
                    is Outcome.Success -> UpdateUi.Ready(result.value)
                }
            } catch (cancelled: CancellationException) {
                _state.value = UpdateUi.Available(candidate)
                throw cancelled
            }
        }
    }

    fun cancelDownload() {
        job?.cancel()
    }

    fun install(apk: VerifiedApk) {
        val updater = coordinator ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _state.value = when (val result = updater.install(apk)) {
                is Outcome.Failure -> UpdateUi.Failed(DiagnosticSanitizer.sanitize(result.failure).message)
                is Outcome.Success -> when (result.value) {
                    InstallHandoff.Launched -> UpdateUi.InstallerOpened
                    InstallHandoff.NeedsInstallPermission -> UpdateUi.NeedsInstallPermission(apk)
                    InstallHandoff.Cancelled -> UpdateUi.InstallCancelled
                    InstallHandoff.Denied -> UpdateUi.Failed("The system did not allow the installer to open")
                }
            }
        }
    }
}
