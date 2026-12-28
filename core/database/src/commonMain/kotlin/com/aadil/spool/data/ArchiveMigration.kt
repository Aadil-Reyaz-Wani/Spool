package com.aadil.spool.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_25_26 = object : Migration(25, 26) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE filaments ADD COLUMN archived_at INTEGER")
        // Existing inventory stays active. Never rewrite pending or frozen upload bytes.
        for (name in listOf("outbox_spool_insert", "outbox_spool_update", "outbox_spool_delete",
            "outbox_log_insert", "outbox_log_update", "outbox_log_delete", "recovery_spool_delete")) {
            connection.execSQL("DROP TRIGGER IF EXISTS $name")
        }
        installInventoryOutbox(connection, checkpoints = true, currencies = true, archives = true)
        installInventoryRecovery(connection, checkpoints = true, currencies = true, archives = true)
    }
}
