package com.aadil.spool.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_24_25 = object : Migration(24, 25) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE filaments ADD COLUMN currency_code TEXT")
        connection.execSQL("ALTER TABLE usage_log ADD COLUMN currency_code TEXT")
        // Preserve amounts, unknown legacy currencies, queued operations and frozen request bytes.
        for (name in listOf("outbox_spool_insert", "outbox_spool_update", "outbox_spool_delete",
            "outbox_log_insert", "outbox_log_update", "outbox_log_delete", "recovery_spool_delete")) {
            connection.execSQL("DROP TRIGGER IF EXISTS $name")
        }
        installInventoryOutbox(connection, checkpoints = true, currencies = true)
        installInventoryRecovery(connection, checkpoints = true, currencies = true)
    }
}
