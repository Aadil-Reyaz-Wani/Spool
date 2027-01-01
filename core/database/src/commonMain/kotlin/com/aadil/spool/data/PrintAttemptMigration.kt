package com.aadil.spool.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_28_29 = object : Migration(28, 29) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("""CREATE TABLE IF NOT EXISTS print_attempts (
            id TEXT NOT NULL PRIMARY KEY, ownerId TEXT NOT NULL, spoolId INTEGER NOT NULL,
            spoolUuid TEXT NOT NULL, title TEXT NOT NULL, grams TEXT NOT NULL, reserve TEXT NOT NULL,
            spoolSnapshot TEXT NOT NULL, state TEXT NOT NULL, createdAt INTEGER NOT NULL, startedAt INTEGER)""")
        connection.execSQL("CREATE INDEX IF NOT EXISTS index_print_attempts_ownerId_state_spoolUuid ON print_attempts (ownerId, state, spoolUuid)")
    }
}


val MIGRATION_29_30 = object : Migration(29, 30) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE print_attempts ADD COLUMN actualGrams TEXT")
        connection.execSQL("ALTER TABLE print_attempts ADD COLUMN actualCost REAL")
        connection.execSQL("ALTER TABLE print_attempts ADD COLUMN finishedAt INTEGER")
        connection.execSQL("ALTER TABLE print_attempts ADD COLUMN usageUuid TEXT")
    }
}
