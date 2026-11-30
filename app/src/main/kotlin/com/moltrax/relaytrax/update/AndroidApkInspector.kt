package com.moltrax.relaytrax.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import com.moltrax.relaytrax.domain.InstalledIdentity
import java.security.MessageDigest

/** Reads package identity and signing certificates through the platform's signing APIs. */
class AndroidApkInspector(private val context: Context) : ApkInspector {

    @Suppress("DEPRECATION")
    private companion object {
        const val SIGNING_FLAGS = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    }

    override fun inspect(path: String): ApkInfo? {
        val info = try {
            context.packageManager.getPackageArchiveInfo(path, SIGNING_FLAGS)
        } catch (error: RuntimeException) {
            null
        } ?: return null
        val signers = signerHashes(info)
        return ApkInfo(info.packageName ?: return null, info.longVersionCode.toInt(), signers)
    }

    /** The installed app's identity; an unreadable signer set is empty, which can never match. */
    fun installed(): InstalledIdentity {
        val info = context.packageManager.getPackageInfo(context.packageName, SIGNING_FLAGS)
        return InstalledIdentity(context.packageName, info.longVersionCode.toInt(), signerHashes(info))
    }

    /**
     * `signingInfo` is not filled in for some archive reads (observed on the Redmi's MIUI 12 / Android 10), so fall
     * back to the platform's certificate array. Both are the APK's own signing certificates; an empty result still
     * can never match a trusted hash.
     */
    @Suppress("DEPRECATION")
    private fun signerHashes(info: PackageInfo): Set<String> {
        val current: Array<Signature>? = info.signingInfo?.apkContentsSigners
        val signatures = current?.takeIf { it.isNotEmpty() } ?: info.signatures ?: return emptySet()
        return signatures.map { sha256(it.toByteArray()) }.toSet()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
