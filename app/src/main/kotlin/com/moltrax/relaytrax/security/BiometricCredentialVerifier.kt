package com.moltrax.relaytrax.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.LockCredentialVerifier
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * OS credential prompt. The app stores no PIN: the platform checks the screen lock, and a
 * cancelled or failed prompt leaves the app locked.
 *
 * `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` is used because the strong combination is not
 * supported on API 28 and 29.
 */
class BiometricCredentialVerifier(
    private val title: String,
    private val subtitle: String,
) : LockCredentialVerifier {

    private var activity: WeakReference<FragmentActivity>? = null

    fun attach(host: FragmentActivity) {
        activity = WeakReference(host)
    }

    fun detach(host: FragmentActivity) {
        if (activity?.get() === host) activity = null
    }

    override suspend fun verify(method: LockMethod): Outcome<Unit> = withContext(Dispatchers.Main) {
        val host = activity?.get()
            ?: return@withContext failure(FailureKind.AUTHENTICATION, "No screen to ask on")
        val authenticators = when (method) {
            LockMethod.BIOMETRIC -> BIOMETRIC_WEAK or DEVICE_CREDENTIAL
            LockMethod.DEVICE_CREDENTIAL -> DEVICE_CREDENTIAL
        }
        if (BiometricManager.from(host).canAuthenticate(authenticators) !=
            BiometricManager.BIOMETRIC_SUCCESS
        ) {
            return@withContext failure(FailureKind.UNSUPPORTED, "No screen lock is set up")
        }

        suspendCancellableCoroutine<Outcome<Unit>> { continuation ->
            val prompt = BiometricPrompt(
                host,
                ContextCompat.getMainExecutor(host),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (continuation.isActive) continuation.resume(Outcome.Success(Unit))
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        val kind = when (errorCode) {
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                            BiometricPrompt.ERROR_CANCELED -> FailureKind.USER_CANCELLED
                            else -> FailureKind.AUTHENTICATION
                        }
                        if (continuation.isActive) continuation.resume(failure(kind, "Unlock did not complete"))
                    }
                },
            )
            continuation.invokeOnCancellation { prompt.cancelAuthentication() }
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(authenticators)
                    .build(),
            )
        }
    }

    private fun failure(kind: FailureKind, message: String): Outcome.Failure =
        Outcome.Failure(Failure(kind, message))
}
