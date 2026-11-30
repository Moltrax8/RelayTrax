package com.moltrax.relaytrax.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        SmsRuleEntity::class,
        ConsentEntity::class,
        RecipientApprovalEntity::class,
        EventEntity::class,
        DeliveryEntity::class,
        AuditEventEntity::class,
        UpdateHistoryEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class RelayDatabase : RoomDatabase() {
    abstract fun consentDao(): ConsentDao
    abstract fun recipientApprovalDao(): RecipientApprovalDao
    abstract fun smsRuleDao(): SmsRuleDao
    abstract fun eventDao(): EventDao
    abstract fun deliveryDao(): DeliveryDao
    abstract fun auditEventDao(): AuditEventDao
    abstract fun updateHistoryDao(): UpdateHistoryDao

    companion object {
        const val NAME: String = "relaytrax.db"
    }
}
