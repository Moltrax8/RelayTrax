package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import java.time.Duration
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * A mapped API failure. Messages are fixed strings: no token, chat id, URL or server text.
 *
 * [ambiguity] is set when the request may have reached Telegram but no valid acknowledgement
 * came back, so the caller must not blindly retry a send.
 */
class ApiError(
    val kind: FailureKind,
    val message: String,
    val retryAfter: Duration? = null,
    val ambiguity: AmbiguityReason? = null,
) {
    fun toFailure(): Failure = Failure(kind, message)
}

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Err(val error: ApiError) : ApiResult<Nothing>
}

internal fun <T> ApiResult<T>.toOutcome(): Outcome<T> = when (this) {
    is ApiResult.Ok -> Outcome.Success(value)
    is ApiResult.Err -> Outcome.Failure(error.toFailure())
}

/** Telegram DTOs. They stay in this module; only domain types leave it. */
internal data class TelegramUser(val id: Long, val isBot: Boolean, val username: String?, val firstName: String?)

internal data class TelegramMessage(
    val chatId: Long,
    val chatType: String,
    val from: TelegramUser?,
    val date: Long,
    val text: String?,
    val chatTitle: String?,
    val chatFirstName: String?,
    val chatLastName: String?,
    val chatUsername: String?,
)

internal data class TelegramUpdate(val updateId: Long, val message: TelegramMessage?)

internal object TelegramJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = false }

    fun parse(bytes: ByteArray): JsonObject? = try {
        json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as? JsonObject
    } catch (error: Exception) {
        null
    }

    /**
     * Maps one HTTP exchange to a result.
     *
     * [forSend] marks a request whose delivery is uncertain unless the reply is a clean
     * acknowledgement or a clean rejection.
     */
    fun interpret(response: HttpResponse, forSend: Boolean): ApiResult<JsonElement> {
        val body = parse(response.body)
        val status = response.status
        val unverifiable = ApiError(
            kind = FailureKind.VERIFICATION,
            message = "Unexpected reply from Telegram",
            ambiguity = if (forSend) AmbiguityReason.UNKNOWN_ACK else null,
        )

        if (status == 200) {
            if (body == null || body["ok"]?.jsonPrimitiveOrNull()?.booleanOrNull != true) {
                return ApiResult.Err(unverifiable)
            }
            val result = body["result"] ?: return ApiResult.Err(unverifiable)
            return ApiResult.Ok(result)
        }

        return ApiResult.Err(
            when (status) {
                401, 404 -> ApiError(FailureKind.AUTHENTICATION, "Telegram rejected the bot token")
                403 -> ApiError(FailureKind.PERMANENT_DESTINATION, "Telegram refused delivery to that chat")
                400 -> ApiError(FailureKind.PERMANENT_DESTINATION, "Telegram rejected the request")
                409 -> ApiError(FailureKind.CONFLICT, "Another client is using this bot")
                429 -> ApiError(
                    FailureKind.RATE_LIMIT,
                    "Telegram asked to slow down",
                    retryAfter = retryAfter(body),
                )
                in 500..599 -> ApiError(FailureKind.TRANSIENT_NETWORK, "Telegram is temporarily unavailable")
                else -> unverifiable
            },
        )
    }

    private fun retryAfter(body: JsonObject?): Duration? {
        val seconds = (body?.get("parameters") as? JsonObject)
            ?.get("retry_after")?.jsonPrimitiveOrNull()?.longOrNull ?: return null
        return Duration.ofSeconds(seconds.coerceIn(0, Limits.RETRY_CAP_SECONDS))
    }

    fun users(element: JsonElement?): TelegramUser? {
        val obj = element as? JsonObject ?: return null
        val id = obj["id"]?.jsonPrimitiveOrNull()?.longOrNull ?: return null
        return TelegramUser(
            id = id,
            isBot = obj["is_bot"]?.jsonPrimitiveOrNull()?.booleanOrNull ?: false,
            username = obj["username"]?.jsonPrimitiveOrNull()?.contentOrNull,
            firstName = obj["first_name"]?.jsonPrimitiveOrNull()?.contentOrNull,
        )
    }

    fun updates(result: JsonElement): List<TelegramUpdate>? {
        val array = result as? JsonArray ?: return null
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val updateId = obj["update_id"]?.jsonPrimitiveOrNull()?.longOrNull ?: return@mapNotNull null
            TelegramUpdate(updateId, (obj["message"] as? JsonObject)?.let(::message))
        }
    }

    private fun message(obj: JsonObject): TelegramMessage? {
        val chat = obj["chat"] as? JsonObject ?: return null
        val chatId = chat["id"]?.jsonPrimitiveOrNull()?.longOrNull ?: return null
        return TelegramMessage(
            chatId = chatId,
            chatType = chat["type"]?.jsonPrimitiveOrNull()?.contentOrNull ?: return null,
            from = users(obj["from"]),
            date = obj["date"]?.jsonPrimitiveOrNull()?.longOrNull ?: return null,
            text = obj["text"]?.jsonPrimitiveOrNull()?.contentOrNull,
            chatTitle = chat["title"]?.jsonPrimitiveOrNull()?.contentOrNull,
            chatFirstName = chat["first_name"]?.jsonPrimitiveOrNull()?.contentOrNull,
            chatLastName = chat["last_name"]?.jsonPrimitiveOrNull()?.contentOrNull,
            chatUsername = chat["username"]?.jsonPrimitiveOrNull()?.contentOrNull,
        )
    }

    fun intField(obj: JsonObject, key: String): Int? = obj[key]?.jsonPrimitiveOrNull()?.intOrNull
}

private fun JsonElement.jsonPrimitiveOrNull(): JsonPrimitive? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }
