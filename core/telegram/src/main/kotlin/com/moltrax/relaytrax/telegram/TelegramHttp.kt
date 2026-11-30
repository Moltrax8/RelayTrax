package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.Limits
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class HttpResponse(val status: Int, val body: ByteArray)

/** A response larger than the bound; treated as an unverifiable reply. */
class ResponseTooLargeException : IOException("Response exceeded the size bound")

/**
 * Minimal HTTP seam so every API path can be tested without a network.
 *
 * Implementations must throw [java.net.SocketTimeoutException] for a timeout and any other
 * [IOException] for a transport error. They must never put the token or URL in a message.
 */
interface TelegramHttp {
    suspend fun post(method: String, token: ByteArray, jsonBody: String): HttpResponse
}

/**
 * Production HTTP over `HttpURLConnection`.
 *
 * The origin is fixed and HTTPS-only, redirects are never followed, timeouts are bounded and
 * the response is capped at 64 KiB. Nothing is logged.
 */
class UrlConnectionTelegramHttp(
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 20_000,
) : TelegramHttp {

    override suspend fun post(method: String, token: ByteArray, jsonBody: String): HttpResponse =
        withContext(Dispatchers.IO) {
            require(METHOD_PATTERN.matches(method)) { "invalid API method" }
            val url = URL(ORIGIN + "/bot" + String(token, Charsets.UTF_8) + "/" + method)
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = connectTimeoutMillis
                connection.readTimeout = readTimeoutMillis
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.useCaches = false
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Accept", "application/json")
                connection.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }

                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                HttpResponse(status, stream?.use(::readBounded) ?: ByteArray(0))
            } finally {
                connection.disconnect()
            }
        }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val limit = Limits.MAX_TELEGRAM_RESPONSE_BYTES
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4_096)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > limit) throw ResponseTooLargeException()
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val ORIGIN: String = "https://api.telegram.org"
        private val METHOD_PATTERN = Regex("^[A-Za-z]{1,32}$")
    }
}
