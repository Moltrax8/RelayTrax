package com.moltrax.relaytrax.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.InstallHandoff
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.VerifiedApk
import com.moltrax.relaytrax.domain.ports.InstallLauncher
import java.io.File

/**
 * Opens the system package installer for a verified APK. The user always confirms in the system
 * dialog; nothing here installs silently. The file is shared through a narrow FileProvider path
 * that covers only the updates directory.
 */
class AndroidInstallLauncher(
    private val context: Context,
    private val updatesDirectory: File,
) : InstallLauncher {

    override fun canRequestInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    override suspend fun launch(apk: VerifiedApk): Outcome<InstallHandoff> {
        val file = File(apk.apk.path)
        if (!file.isFile || file.parentFile?.canonicalPath != updatesDirectory.canonicalPath) {
            return Outcome.Failure(Failure(FailureKind.VALIDATION, "The update file is not available"))
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            Outcome.Success(InstallHandoff.Launched)
        } catch (error: ActivityNotFoundException) {
            Outcome.Failure(Failure(FailureKind.UNSUPPORTED, "No installer is available on this device"))
        } catch (error: SecurityException) {
            Outcome.Success(InstallHandoff.Denied)
        }
    }

    /** The system page where the user may allow this app to install updates. */
    fun permissionSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
