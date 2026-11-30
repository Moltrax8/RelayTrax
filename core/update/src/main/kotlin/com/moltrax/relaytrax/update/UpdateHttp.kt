package com.moltrax.relaytrax.update

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UpdateHttpResponse(val status: Int, val body: ByteArray)

/** A response or download that went past its size bound. */
class TooLargeException : IOException("Response exceeded the size bound")

/** A redirect to somewhere the updater does not trust, or one too many. */
class RedirectNotAllowedException : IOException("Redirect is not allowed")

/**
 * Where an update may be fetched from: HTTPS only, and only GitHub's own hosts. Every hop of a
 * redirect is checked, not just the first address.
 */
object UpdateHosts {
    val ALLOWED: Set<String> = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )
    const val MAX_REDIRECTS: Int = 5

    fun isAllowed(url: String): Boolean = try {
        val uri = URI(url)
        uri.scheme == "https" && uri.host?.lowercase() in ALLOWED && uri.userInfo == null && uri.port in setOf(-1, 443)
    } catch (error: Exception) {
        false
    }

    /** The absolute address a `Location` header points to, or null if it is not an allowed one. */
    fun resolveRedirect(base: String, location: String): String? = try {
        URI(base).resolve(location).toString().takeIf(::isAllowed)
    } catch (error: Exception) {
        null
    }
}

/** The HTTP seam, so every updater path can be tested without a network. */
interface UpdateHttp {
    /** A GET whose body is capped at [maxBytes]; larger throws [TooLargeException]. */
    suspend fun getBytes(url: String, accept: String?, maxBytes: Long): UpdateHttpResponse

    /** A GET streamed to [sink] in chunks, capped at [maxBytes]. Returns the final HTTP status. */
    suspend fun stream(url: String, maxBytes: Long, sink: (ByteArray, Int) -> Unit): Int
}

/**
 * Production HTTP over `HttpURLConnection`. Redirects are followed by hand so each one can be checked
 * against [UpdateHosts]; nothing is logged and there is no authentication of any kind.
 */
class UrlConnectionUpdateHttp(
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 30_000,
) : UpdateHttp {

    override suspend fun getBytes(url: String, accept: String?, maxBytes: Long): UpdateHttpResponse =
        withContext(Dispatchers.IO) {
            val out = ByteArrayOutputStream()
            val status = open(url, accept) { input -> copyBounded(input, maxBytes) { buffer, count -> out.write(buffer, 0, count) } }
            UpdateHttpResponse(status, out.toByteArray())
        }

    override suspend fun stream(url: String, maxBytes: Long, sink: (ByteArray, Int) -> Unit): Int =
        withContext(Dispatchers.IO) { open(url, null) { input -> copyBounded(input, maxBytes, sink) } }

    private fun open(url: String, accept: String?, read: (java.io.InputStream) -> Unit): Int {
        var current = url
        for (hop in 0..UpdateHosts.MAX_REDIRECTS) {
            if (!UpdateHosts.isAllowed(current)) throw RedirectNotAllowedException()
            val connection = URL(current).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = connectTimeoutMillis
                connection.readTimeout = readTimeoutMillis
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", accept ?: "application/octet-stream")
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                val status = connection.responseCode
                if (status in REDIRECTS) {
                    val location = connection.getHeaderField("Location") ?: throw RedirectNotAllowedException()
                    current = UpdateHosts.resolveRedirect(current, location) ?: throw RedirectNotAllowedException()
                    continue
                }
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                stream?.use(read)
                return status
            } finally {
                connection.disconnect()
            }
        }
        throw RedirectNotAllowedException()
    }

    private fun copyBounded(input: java.io.InputStream, maxBytes: Long, sink: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            total += read
            if (total > maxBytes) throw TooLargeException()
            sink(buffer, read)
        }
    }

    private companion object {
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}
