package com.aadil.spool.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_23_24 = object : Migration(23, 24) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE usage_log ADD COLUMN stock_covered INTEGER NOT NULL DEFAULT 0")
        // Legacy readings have no reliable ordering. Conservatively preserve their current stock.
        for (name in listOf("outbox_spool_insert", "outbox_spool_update", "outbox_spool_delete",
            "outbox_log_insert", "outbox_log_update", "outbox_log_delete", "recovery_spool_delete")) {
            connection.execSQL("DROP TRIGGER IF EXISTS $name")
        }
        connection.execSQL("UPDATE usage_log SET stock_covered = 1 WHERE spoolId IN (SELECT id FROM filaments WHERE last_weighed_tare_grams IS NOT NULL OR last_dried_at IS NOT NULL)")
        installInventoryOutbox(connection, checkpoints = true)
        installInventoryRecovery(connection, checkpoints = true)
        // Do not rewrite frozen upload batches: their IDs and bytes are idempotency keys.
        // Queue current history so its checkpoint metadata follows any already frozen batch.
        connection.execSQL("UPDATE usage_log SET stock_covered = stock_covered WHERE spoolId IN (SELECT id FROM filaments WHERE owner_id != '')")
    }
}
