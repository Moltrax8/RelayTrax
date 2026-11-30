package com.moltrax.relaytrax.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import com.moltrax.relaytrax.domain.InstalledIdentity
import java.security.MessageDigest

/** Reads package identity and signing certificates through the platform's signing APIs. */
class AndroidApkInspector(private val context: Context) : ApkInspector {

    override fun inspect(path: String): ApkInfo? {
        val info = try {
            context.packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (error: RuntimeException) {
            null
        } ?: return null
        val signers = signerHashes(info)
        return ApkInfo(info.packageName ?: return null, info.longVersionCode.toInt(), signers)
    }

    /** The installed app's identity; an unreadable signer set is empty, which can never match. */
    fun installed(): InstalledIdentity {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        return InstalledIdentity(context.packageName, info.longVersionCode.toInt(), signerHashes(info))
    }

    private fun signerHashes(info: PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        val signatures: Array<Signature> = signing.apkContentsSigners ?: return emptySet()
        return signatures.map { sha256(it.toByteArray()) }.toSet()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
