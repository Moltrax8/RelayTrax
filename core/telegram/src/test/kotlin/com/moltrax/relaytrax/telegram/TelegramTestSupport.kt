package com.moltrax.relaytrax.telegram

import java.io.IOException

/** Scripted HTTP: replies are consumed in order; every request is recorded. */
class ScriptedHttp : TelegramHttp {

    class Call(val method: String, val token: String, val body: String)

    private val script = ArrayDeque<() -> HttpResponse>()
    val calls = mutableListOf<Call>()

    fun reply(status: Int, body: String) {
        script += { HttpResponse(status, body.toByteArray()) }
    }

    fun fail(error: IOException) {
        script += { throw error }
    }

    override suspend fun post(method: String, token: ByteArray, jsonBody: String): HttpResponse {
        calls += Call(method, token.toString(Charsets.UTF_8), jsonBody)
        val next = script.removeFirstOrNull()
            ?: error("unexpected extra request to $method")
        return next()
    }
}

object Json {
    const val TOKEN = "123456789:AAExampleSyntheticTokenValue-0123456"

    val me = """{"ok":true,"result":{"id":123456789,"is_bot":true,"first_name":"Relay Bot","username":"relay_test_bot"}}"""
    val noWebhook = """{"ok":true,"result":{"url":"","has_custom_certificate":false,"pending_update_count":0}}"""
    val webhook = """{"ok":true,"result":{"url":"https://example.invalid/hook","pending_update_count":0}}"""
    val noUpdates = """{"ok":true,"result":[]}"""

    fun sent(messageId: Int = 42) = """{"ok":true,"result":{"message_id":$messageId,"date":1}}"""

    fun error(code: Int, retryAfter: Int? = null): String {
        val parameters = retryAfter?.let { ""","parameters":{"retry_after":$it}""" } ?: ""
        return """{"ok":false,"error_code":$code,"description":"synthetic $TOKEN chat 777"$parameters}"""
    }

    fun update(
        id: Long,
        chatId: Long = 555,
        chatType: String = "private",
        isBot: Boolean = false,
        date: Long = 1_767_225_600,
        text: String = "/start",
        name: String = "Ann",
    ) = """{"update_id":$id,"message":{"message_id":$id,"from":{"id":$chatId,"is_bot":$isBot,"first_name":"$name"},""" +
        """"chat":{"id":$chatId,"type":"$chatType","first_name":"$name"},"date":$date,"text":"$text"}}"""

    fun updates(vararg items: String) = """{"ok":true,"result":[${items.joinToString(",")}]}"""
}
