package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.BotIdentity
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.WebhookInfo
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Telegram Bot API client over [TelegramHttp].
 *
 * Failures are fixed, safe strings. A failure never contains the token, a chat id or the
 * request URL, and the webhook URL is never read.
 */
class BotApiClient(private val http: TelegramHttp) {

    suspend fun validateIdentity(secret: Secret): Outcome<BotIdentity> {
        val result = call(secret, "getMe", buildJsonObject { }, forSend = false)
        val element = when (result) {
            is ApiResult.Err -> return Outcome.Failure(result.error.toFailure())
            is ApiResult.Ok -> result.value
        }
        val user = TelegramJson.users(element)
        val username = user?.username
        val displayName = user?.firstName
        if (user == null || !user.isBot || username.isNullOrBlank() || displayName.isNullOrBlank()) {
            return Outcome.Failure(
                ApiError(FailureKind.AUTHENTICATION, "That token does not belong to a bot").toFailure(),
            )
        }
        return try {
            Outcome.Success(BotIdentity(user.id, username, displayName))
        } catch (error: IllegalArgumentException) {
            Outcome.Failure(ApiError(FailureKind.VERIFICATION, "Unexpected reply from Telegram").toFailure())
        }
    }

    suspend fun getWebhookInfo(secret: Secret): Outcome<WebhookInfo> {
        val element = when (val result = call(secret, "getWebhookInfo", buildJsonObject { }, forSend = false)) {
            is ApiResult.Err -> return Outcome.Failure(result.error.toFailure())
            is ApiResult.Ok -> result.value
        }
        val url = (element as? JsonObject)?.get("url") as? JsonPrimitive
            ?: return Outcome.Failure(
                ApiError(FailureKind.VERIFICATION, "Unexpected reply from Telegram").toFailure(),
            )
        // Only whether one is set; the address itself is dropped here.
        return Outcome.Success(WebhookInfo(configured = !url.contentOrNull.isNullOrEmpty()))
    }

    internal suspend fun getUpdates(
        secret: Secret,
        offset: Long,
        limit: Int,
        timeout: Int,
        allowedUpdates: List<String>,
    ): Outcome<List<TelegramUpdate>> {
        val body = buildJsonObject {
            put("offset", offset)
            put("limit", limit)
            put("timeout", timeout)
            putJsonArray("allowed_updates") { allowedUpdates.forEach { add(JsonPrimitive(it)) } }
        }
        val element = when (val result = call(secret, "getUpdates", body, forSend = false)) {
            is ApiResult.Err -> return Outcome.Failure(result.error.toFailure())
            is ApiResult.Ok -> result.value
        }
        val updates = TelegramJson.updates(element)
            ?: return Outcome.Failure(
                ApiError(FailureKind.VERIFICATION, "Unexpected reply from Telegram").toFailure(),
            )
        return Outcome.Success(updates)
    }

    /** Returns the remote message id; an acknowledgement without one is treated as unverified. */
    internal suspend fun sendMessage(secret: Secret, chatId: Long, text: String): ApiResult<String> {
        val body = buildJsonObject {
            put("chat_id", chatId)
            put("text", text)
            put("disable_web_page_preview", true)
        }
        return when (val result = call(secret, "sendMessage", body, forSend = true)) {
            is ApiResult.Err -> result
            is ApiResult.Ok -> {
                val id = ((result.value as? JsonObject)?.get("message_id") as? JsonPrimitive)?.longOrNull
                if (id == null || id < 0) {
                    ApiResult.Err(
                        ApiError(
                            FailureKind.VERIFICATION,
                            "Unexpected reply from Telegram",
                            ambiguity = AmbiguityReason.UNKNOWN_ACK,
                        ),
                    )
                } else {
                    ApiResult.Ok(id.toString())
                }
            }
        }
    }

    private suspend fun call(
        secret: Secret,
        method: String,
        body: JsonObject,
        forSend: Boolean,
    ): ApiResult<JsonElement> {
        val response = try {
            val token = secret.use { it.copyOf() }
            try {
                http.post(method, token, body.toString())
            } finally {
                token.fill(0)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: SocketTimeoutException) {
            return ApiResult.Err(
                ApiError(
                    FailureKind.TRANSIENT_NETWORK,
                    "The request to Telegram timed out",
                    ambiguity = if (forSend) AmbiguityReason.NETWORK_TIMEOUT else null,
                ),
            )
        } catch (error: UnknownHostException) {
            return notReached()
        } catch (error: ConnectException) {
            return notReached()
        } catch (error: NoRouteToHostException) {
            return notReached()
        } catch (error: ResponseTooLargeException) {
            return ApiResult.Err(
                ApiError(
                    FailureKind.VERIFICATION,
                    "Unexpected reply from Telegram",
                    ambiguity = if (forSend) AmbiguityReason.UNKNOWN_ACK else null,
                ),
            )
        } catch (error: java.io.IOException) {
            return ApiResult.Err(
                ApiError(
                    FailureKind.TRANSIENT_NETWORK,
                    "The connection to Telegram failed",
                    ambiguity = if (forSend) AmbiguityReason.UNKNOWN_ACK else null,
                ),
            )
        }
        return TelegramJson.interpret(response, forSend)
    }

    /** The request never left the device, so a send is safe to retry. */
    private fun notReached(): ApiResult<Nothing> = ApiResult.Err(
        ApiError(FailureKind.TRANSIENT_NETWORK, "Telegram could not be reached"),
    )
}
