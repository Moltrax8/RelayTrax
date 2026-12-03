package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.DownloadedApk
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Streams the APK into an app-private file, counting bytes and hashing as it goes. The file is never
 * opened or handed on before it matches the manifest, and any failure or cancellation removes the
 * partial file. A download can only be as large as the manifest says, and never over 150 MiB.
 */
class ApkDownloader(
    private val http: UpdateHttp,
    private val directory: File,
    private val freeSpaceBytes: () -> Long,
) {

    suspend fun download(
        candidate: ReleaseCandidate,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): Outcome<DownloadedApk> {
        val expected = candidate.manifest.sizeBytes
        if (expected > Limits.MAX_APK_BYTES) return fail(FailureKind.VERIFICATION, "The update is larger than allowed")
        if (freeSpaceBytes() < expected + Limits.FREE_SPACE_MARGIN_BYTES) {
            return fail(FailureKind.STORAGE, "There is not enough free space for this update")
        }
        if (!directory.isDirectory && !directory.mkdirs()) return fail(FailureKind.STORAGE, "The update could not be stored")

        val partial = File(directory, "relaytrax-${candidate.versionCode}.apk.part")
        val target = File(directory, "relaytrax-${candidate.versionCode}.apk")
        partial.delete()
        reusable(target, candidate)?.let { return Outcome.Success(it) }
        target.delete()

        val digest = MessageDigest.getInstance("SHA-256")
        var downloaded = 0L
        var finished = false
        try {
            val context = currentCoroutineContext()
            partial.outputStream().use { out ->
                val status = http.stream(candidate.downloadUrl, expected) { buffer, count ->
                    context.ensureActive()
                    out.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    downloaded += count
                    onProgress(downloaded, expected)
                }
                if (status != 200) return fail(FailureKind.TRANSIENT_NETWORK, "The update could not be downloaded")
            }
            val hash = digest.digest().toHex()
            if (downloaded != expected) return fail(FailureKind.VERIFICATION, "The download is not the expected size")
            if (hash != candidate.manifest.sha256) return fail(FailureKind.VERIFICATION, "The download does not match its checksum")
            if (!partial.renameTo(target)) return fail(FailureKind.STORAGE, "The update could not be stored")
            finished = true
            return Outcome.Success(DownloadedApk(target.path, downloaded, hash))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: TooLargeException) {
            return fail(FailureKind.VERIFICATION, "The download is larger than the manifest allows")
        } catch (error: RedirectNotAllowedException) {
            return fail(FailureKind.VERIFICATION, "The download was not served from GitHub")
        } catch (error: IOException) {
            return fail(FailureKind.TRANSIENT_NETWORK, "The download was interrupted")
        } finally {
            if (!finished) {
                partial.delete()
                target.delete()
            }
        }
    }

    /** A finished download of this exact release is kept, so leaving and reopening the app does not fetch it again. */
    private fun reusable(target: File, candidate: ReleaseCandidate): DownloadedApk? {
        if (!target.isFile || target.length() != candidate.manifest.sizeBytes) return null
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val hash = digest.digest().toHex()
        return if (hash == candidate.manifest.sha256) DownloadedApk(target.path, target.length(), hash) else null
    }

    /** Removes every leftover download. Safe to call at any time. */
    fun cleanup() {
        directory.listFiles()?.filter { it.name.startsWith("relaytrax-") }?.forEach(File::delete)
    }

    private fun fail(kind: FailureKind, message: String): Outcome.Failure = Outcome.Failure(Failure(kind, message))
}

internal fun ByteArray.toHex(): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(size * 2)
    for (byte in this) {
        val value = byte.toInt() and 0xFF
        out.append(digits[value ushr 4]).append(digits[value and 0x0F])
    }
    return out.toString()
}
