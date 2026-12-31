package com.aadil.spool.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_26_27 = object : Migration(26, 27) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE filaments ADD COLUMN price_known INTEGER")
        connection.execSQL("ALTER TABLE usage_log ADD COLUMN price_known INTEGER")
        connection.execSQL("ALTER TABLE usage_log ADD COLUMN cost_basis_amount TEXT")
        connection.execSQL("ALTER TABLE usage_log ADD COLUMN cost_basis_grams TEXT")
        // Never infer lost rates, label legacy zeroes free, or rewrite frozen requests.
        for (name in listOf("outbox_spool_insert", "outbox_spool_update", "outbox_spool_delete",
            "outbox_log_insert", "outbox_log_update", "outbox_log_delete", "recovery_spool_delete")) {
            connection.execSQL("DROP TRIGGER IF EXISTS $name")
        }
        installInventoryOutbox(connection, checkpoints = true, currencies = true, archives = true, costs = true)
        installInventoryRecovery(connection, checkpoints = true, currencies = true, archives = true, costs = true)
    }
}
