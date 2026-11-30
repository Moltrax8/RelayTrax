package com.moltrax.relaytrax.update

import android.content.Context
import android.os.Build
import com.moltrax.relaytrax.BuildConfig
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SignerTrust
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.ports.UpdateHistoryStore
import java.io.File

/** The updater and the Android pieces the screen needs. Absent when the build carries no signer trust. */
class UpdateFeature(
    val coordinator: UpdateCoordinator,
    val launcher: AndroidInstallLauncher,
) {
    companion object {
        /**
         * Trust comes only from [BuildConfig]. A missing or malformed value means no updater at all,
         * which is the safe state, never a fallback to trusting whatever is downloaded.
         */
        fun create(
            context: Context,
            settings: SettingsStore,
            history: UpdateHistoryStore,
            clock: Clock,
        ): UpdateFeature? {
            val signers = (SignerTrust.parseList(BuildConfig.UPDATE_SIGNER_SHA256) as? Outcome.Success)?.value ?: return null
            val trust = SignerTrust(signers, BuildConfig.UPDATE_ALLOW_DEBUG_SIGNER)
            val directory = File(context.filesDir, "updates").also { it.mkdirs() }
            val inspector = AndroidApkInspector(context)
            val http = UrlConnectionUpdateHttp()
            val launcher = AndroidInstallLauncher(context, directory)
            val coordinator = UpdateCoordinator(
                source = GitHubReleaseSource(http, clock),
                downloader = ApkDownloader(http, directory) { directory.usableSpace },
                verifier = DefaultPackageVerifier(inspector),
                launcher = launcher,
                history = history,
                settings = settings,
                installed = { inspector.installed() },
                deviceApiLevel = Build.VERSION.SDK_INT,
                trust = trust,
                clock = clock,
            )
            return UpdateFeature(coordinator, launcher)
        }
    }
}
