package com.moltrax.relaytrax.platform.android

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.Telephony
import android.telephony.SubscriptionManager
import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.platform.source.CallLogChangeSource
import com.moltrax.relaytrax.platform.source.CallLogReader
import com.moltrax.relaytrax.platform.source.CallLogRow
import com.moltrax.relaytrax.platform.source.SimInfo
import com.moltrax.relaytrax.platform.source.SimInfoProvider
import com.moltrax.relaytrax.platform.source.SmsEnvelope
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads only the sender, timestamp and subscription of a received SMS. It never calls a body
 * accessor and keeps no reference to the message objects, so no message text is read, stored or
 * logged. For a multipart message the first part supplies the metadata and one envelope is made.
 */
object AndroidSmsEnvelopeReader {

    fun read(intent: Intent): SmsEnvelope? {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return null
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val first = messages?.firstOrNull() ?: return null
        val sender = first.originatingAddress?.takeIf { it.isNotBlank() } ?: return null
        val subscription = intent.getIntExtra("subscription", SubscriptionManager.INVALID_SUBSCRIPTION_ID)
            .takeIf { it >= 1 }
        return SmsEnvelope(sender, first.timestampMillis, subscription)
    }
}

/** Reads the call log with the standard content provider and only the columns a summary may use. */
class AndroidCallLogReader(context: Context) : CallLogReader {

    private val resolver = context.applicationContext.contentResolver

    override suspend fun currentMax(): CallLogWatermark = withContext(Dispatchers.IO) {
        resolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls._ID, CallLog.Calls.DATE),
            null,
            null,
            "${CallLog.Calls._ID} DESC LIMIT 1",
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                CallLogWatermark(cursor.getLong(0), Instant.ofEpochMilli(cursor.getLong(1)))
            } else {
                CallLogWatermark(0, Instant.EPOCH)
            }
        } ?: CallLogWatermark(0, Instant.EPOCH)
    }

    override suspend fun rowsAfter(afterId: Long, limit: Int): List<CallLogRow> = withContext(Dispatchers.IO) {
        resolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(
                CallLog.Calls._ID,
                CallLog.Calls.TYPE,
                CallLog.Calls.NUMBER,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.CACHED_NAME,
            ),
            "${CallLog.Calls._ID} > ?",
            arrayOf(afterId.toString()),
            "${CallLog.Calls._ID} ASC LIMIT $limit",
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        CallLogRow(
                            id = cursor.getLong(0),
                            type = cursor.getInt(1),
                            number = cursor.getString(2),
                            dateMillis = cursor.getLong(3),
                            durationSeconds = if (cursor.isNull(4)) null else cursor.getLong(4),
                            cachedName = cursor.getString(5),
                        ),
                    )
                }
            }
        } ?: emptyList()
    }
}

/** A content observer on the call log; it only signals that something changed. */
class AndroidCallLogChangeSource(context: Context) : CallLogChangeSource {

    private val resolver = context.applicationContext.contentResolver
    private val uri: Uri = CallLog.Calls.CONTENT_URI

    override fun register(onChange: () -> Unit): AutoCloseable {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                onChange()
            }
        }
        resolver.registerContentObserver(uri, true, observer)
        return AutoCloseable { resolver.unregisterContentObserver(observer) }
    }
}

/** SIM name and country from the subscription manager; anything unreadable is simply unknown. */
class AndroidSimInfoProvider(context: Context) : SimInfoProvider {

    private val manager = context.applicationContext.getSystemService(SubscriptionManager::class.java)

    // READ_PHONE_STATE is declared by the app and a refusal is caught below, so an ungranted
    // permission simply leaves the SIM name unknown.
    @SuppressLint("MissingPermission")
    override fun info(subscriptionId: Int?): SimInfo {
        if (subscriptionId == null) return SimInfo(null, null)
        return try {
            val subscription = manager?.getActiveSubscriptionInfo(subscriptionId)
            SimInfo(
                label = subscription?.displayName?.toString()?.filterNot { it.isISOControl() }?.take(64)?.ifBlank { null },
                region = subscription?.countryIso?.uppercase()?.takeIf { it.length == 2 },
            )
        } catch (error: SecurityException) {
            SimInfo(null, null)
        }
    }
}
