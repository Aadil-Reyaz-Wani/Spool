package com.aadil.spool.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_27_28 = object : Migration(27, 28) {
    override fun migrate(connection: SQLiteConnection) {
        // Legacy identity and measurement ordering cannot be inferred. Keep saved data and requests intact.
        connection.execSQL("ALTER TABLE filaments ADD COLUMN weight_verification TEXT")
        for (name in listOf("outbox_spool_insert", "outbox_spool_update", "outbox_spool_delete",
            "outbox_log_insert", "outbox_log_update", "outbox_log_delete", "recovery_spool_delete")) {
            connection.execSQL("DROP TRIGGER IF EXISTS $name")
        }
        installInventoryOutbox(connection, checkpoints = true, currencies = true, archives = true, costs = true, weights = true)
        installInventoryRecovery(connection, checkpoints = true, currencies = true, archives = true, costs = true, weights = true)
    }
}
