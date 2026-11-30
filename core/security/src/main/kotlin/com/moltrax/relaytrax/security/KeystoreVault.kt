package com.moltrax.relaytrax.security

import android.content.Context
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.SecretHandle
import com.moltrax.relaytrax.domain.ports.FieldCipher
import com.moltrax.relaytrax.domain.ports.SecretVault
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * File-backed authenticated secret vault.
 *
 * Files live under `noBackupFilesDir`, so they are excluded from cloud backup and device
 * transfer even if the manifest rules are changed by mistake. Each value is encrypted with
 * the Keystore field key and AAD bound to the alias.
 */
class KeystoreVault(
    context: Context,
    private val cipher: FieldCipher = KeystoreFieldCipher(),
    private val marker: KeystoreKeyMarker? = null,
) : SecretVault {

    private val directory = File(context.applicationContext.noBackupFilesDir, DIRECTORY)

    override suspend fun put(alias: String, secret: Secret): Outcome<Unit> {
        val name = aliasFile(alias) ?: return invalidAlias()
        val encrypted = secret.use { bytes ->
            cipher.encrypt(bytes, FieldAad(alias, TABLE, alias))
        }
        val bytes = when (encrypted) {
            is Outcome.Failure -> return encrypted
            is Outcome.Success -> encrypted.value
        }
        return try {
            if (!directory.exists() && !directory.mkdirs()) {
                return Outcome.Failure(
                    Failure(FailureKind.STORAGE, "Secret storage is unavailable"),
                )
            }
            val target = File(directory, name)
            val temporary = File(directory, "$name.tmp")
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (error: Exception) {
                if (!temporary.renameTo(target)) {
                    temporary.delete()
                    return Outcome.Failure(
                        Failure(FailureKind.STORAGE, "Secret could not be stored"),
                    )
                }
            }
            Outcome.Success(Unit)
        } catch (error: Exception) {
            Outcome.Failure(Failure(FailureKind.STORAGE, "Secret could not be stored"))
        }
    }

    override suspend fun read(alias: String): Outcome<SecretHandle> {
        val name = aliasFile(alias) ?: return invalidAlias()
        val file = File(directory, name)
        if (!file.exists()) {
            return Outcome.Failure(Failure(FailureKind.NOT_FOUND, "No secret is stored"))
        }
        if (file.length() > MAX_VAULT_BYTES) {
            return Outcome.Failure(
                Failure(FailureKind.SECRET_CORRUPTED, "Stored secret is corrupted"),
            )
        }
        val bytes = try {
            file.readBytes()
        } catch (error: Exception) {
            return Outcome.Failure(Failure(FailureKind.STORAGE, "Secret could not be read"))
        }
        val decrypted = cipher.decrypt(bytes, FieldAad(alias, TABLE, alias))
        return when (decrypted) {
            is Outcome.Failure -> decrypted
            is Outcome.Success -> Outcome.Success(SecretHandle(Secret.copyOf(decrypted.value)))
        }
    }

    override suspend fun remove(alias: String): Outcome<Unit> {
        val name = aliasFile(alias) ?: return invalidAlias()
        val file = File(directory, name)
        return try {
            if (file.exists() && !file.delete()) {
                Outcome.Failure(Failure(FailureKind.STORAGE, "Secret could not be removed"))
            } else {
                Outcome.Success(Unit)
            }
        } catch (error: Exception) {
            Outcome.Failure(Failure(FailureKind.STORAGE, "Secret could not be removed"))
        }
    }

    /** Explicit local-reset support. */
    fun deleteAll() {
        directory.listFiles()?.forEach { file -> file.delete() }
        directory.delete()
        (cipher as? KeystoreFieldCipher)?.deleteKey()
    }

    private fun aliasFile(alias: String): String? =
        if (ALIAS_PATTERN.matches(alias)) alias else null

    private fun invalidAlias(): Outcome.Failure =
        Outcome.Failure(Failure(FailureKind.VALIDATION, "Secret alias is invalid"))

    private companion object {
        const val DIRECTORY = "relaytrax-vault"
        const val TABLE = "vault"
        const val MAX_VAULT_BYTES = 64L * 1024L
        val ALIAS_PATTERN = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    }
}
