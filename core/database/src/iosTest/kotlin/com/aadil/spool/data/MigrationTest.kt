package com.aadil.spool.data

import androidx.room.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.aadil.spool.data.entity.PrintAttempt
import com.aadil.spool.data.entity.Filament
import com.aadil.spool.data.entity.UsageLog
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.posix.getenv
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalForeignApi::class, ExperimentalUuidApi::class)
class MigrationTest {
    private val driver = BundledSQLiteDriver()

    @Test fun everySupportedVersionPreservesInventoryAndReopenKeepsIdentities() = runBlocking {
        for (version in 10..29) withDatabaseFile { path ->
            createLegacy(path, version, populated = true)
            val before = snapshot(path, version)
            val database = open(path)
            val spools: List<Filament>
            val logs: List<UsageLog>
            try {
                spools = database.spoolDao().getAllSpools().first().sortedBy { it.id }
                logs = spools.flatMap { database.spoolDao().getSpoolUsage(it.id).first() }.sortedBy { it.id }
                assertEquals(listOf(7, 19), spools.map { it.id }, "Version $version")
                assertEquals(if (version == 10) emptyList() else listOf(31, 32, 33), logs.map { it.id })
                spools.forEach { assertEquals("", it.ownerId, "Existing inventory remains guest-owned") }
                val uuids = spools.map { it.uuid } + logs.map { it.uuid }
                uuids.forEach(::assertUuid)
                assertEquals(uuids.size, uuids.toSet().size)
                if (version < 15) spools.forEach {
                    assertNull(it.dryBaselineWeight)
                    assertNull(it.dryBaselineTareGrams)
                    assertNull(it.lastWeighedTareGrams)
                    assertNull(it.lastDriedAt)
                }
                if (version < 14) spools.forEach { assertEquals(0L, it.timestamp) }
                // The existing 11 -> 12 -> 13 chain intentionally removes and re-adds cost.
                if (version == 11 || version == 12) logs.forEach { assertEquals(0.0, it.pricePerPrint) }
            } finally {
                database.close()
            }
            assertEquals(before, snapshot(path, version), "All pre-existing fields from version $version")
            driver.open(path).use {
                assertEquals(listOf(listOf("30")), it.rows("PRAGMA user_version"))
                assertTrue(it.rows("PRAGMA foreign_key_check").isEmpty())
                assertEquals(listOf(listOf("ok")), it.rows("PRAGMA integrity_check"))
            }
            val reopened = open(path)
            try {
                assertEquals(spools, reopened.spoolDao().getAllSpools().first().sortedBy { it.id })
                assertEquals(logs, spools.flatMap { reopened.spoolDao().getSpoolUsage(it.id).first() }.sortedBy { it.id })
            } finally {
                reopened.close()
            }
        }
    }

    @Test fun emptyMigrationAndFreshDatabasePersistGeneratedIdentities() = runBlocking {
        for (migrate in listOf(true, false)) withDatabaseFile { path ->
            if (migrate) createLegacy(path, 15, populated = false)
            val database = open(path)
            val spool = newSpool()
            val storedSpool: Filament
            val storedLog: UsageLog
            try {
                val dao = database.spoolDao()
                assertTrue(dao.getAllSpools().first().isEmpty())
                dao.insertSpool(spool)
                storedSpool = dao.getAllSpools().first().single()
                assertEquals(spool.copy(id = storedSpool.id), storedSpool)
                val log = UsageLog(spoolId = storedSpool.id, title = "New print", gramsUsed = 20.5, timestamp = 456, isFailure = false)
                dao.insertUsageLog(log)
                storedLog = dao.getSpoolUsage(storedSpool.id).first().single()
                assertEquals(log.copy(id = storedLog.id), storedLog)
                assertUuid(storedSpool.uuid)
                assertUuid(storedLog.uuid)
                assertTrue(storedSpool.uuid != storedLog.uuid)
            } finally {
                database.close()
            }
            val reopened = open(path)
            try {
                assertEquals(storedSpool, reopened.spoolDao().getSpool(storedSpool.id).first())
                assertEquals(storedLog, reopened.spoolDao().getUsageLogById(storedLog.id).first())
            } finally {
                reopened.close()
            }
        }
    }

    @Test fun migratedAndFreshSchemasEnforceUuidConstraintsAndKeepSqlDefaults() = runBlocking {
        for (migrate in listOf(true, false)) withDatabaseFile { path ->
            if (migrate) createLegacy(path, 15, populated = false)
            val database = open(path)
            try {
                database.spoolDao().getAllSpools().first()
            } finally {
                database.close()
            }
            driver.open(path).use { connection ->
                connection.execSQL("PRAGMA foreign_keys = ON")
                val spoolUuid = Uuid.random().toString()
                val logUuid = Uuid.random().toString()
                connection.execSQL("INSERT INTO filaments (id, brand, material, color_name, color_hex, uuid) VALUES (1, 'Defaults', 'PLA', 'Black', 0, '$spoolUuid')")
                connection.execSQL("INSERT INTO usage_log (id, spoolId, title, grams_used, timestamp, is_failure, uuid) VALUES (1, 1, 'Print', 1, 1, 0, '$logUuid')")
                for (table in listOf("filaments", "usage_log")) {
                    val columns = schema(16)["entities"]!!.jsonArray
                        .single { it.jsonObject["tableName"]!!.jsonPrimitive.content == table }
                        .jsonObject["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
                    // INSERT and UPDATE both reject duplicate UUIDs; omission and NULL cannot create unidentified rows.
                    fun insertWith(uuidExpression: String?) {
                        val included = columns.filter { it != "id" && (uuidExpression != null || it != "uuid") }
                        val selected = included.map { if (it == "uuid") uuidExpression!! else "`$it`" }
                        connection.execSQL("INSERT INTO `$table` (${included.joinToString { "`$it`" }}) SELECT ${selected.joinToString()} FROM `$table` WHERE id = 1")
                    }
                    assertFailsWith<SQLiteException> { insertWith("uuid") }
                    assertFailsWith<SQLiteException> { insertWith("NULL") }
                    assertFailsWith<SQLiteException> { insertWith(null) }
                    insertWith("'${Uuid.random()}'")
                    assertFailsWith<SQLiteException> {
                        connection.execSQL("UPDATE `$table` SET uuid = (SELECT uuid FROM `$table` WHERE id = 1) WHERE id != 1")
                    }
                    assertEquals(2, connection.rows("SELECT * FROM `$table`").size)
                }
                assertFailsWith<SQLiteException> {
                    connection.execSQL("UPDATE usage_log SET spoolId = 999 WHERE id = 1")
                }
            }
            val reopened = open(path)
            try {
                val spool = assertNotNull(reopened.spoolDao().getSpool(1).first())
                assertEquals(0.0, spool.totalWeight)
                assertEquals(0.0, spool.currentWeight)
                assertEquals(0, spool.tempBed)
                assertEquals(0, spool.tempNozzle)
                assertEquals("", spool.note)
                assertEquals(0.0, spool.price)
                assertEquals(0L, spool.timestamp)
                assertNull(spool.dryBaselineWeight)
                assertNull(spool.dryBaselineTareGrams)
                assertNull(spool.lastWeighedTareGrams)
                assertNull(spool.lastDriedAt)
                assertEquals(0.0, reopened.spoolDao().getUsageLogById(1).first()!!.pricePerPrint)
            } finally {
                reopened.close()
            }
        }
    }

    @Test fun migratedEntitiesKeepIdentitiesThroughWritesAndCascadeStillWorks() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 15, populated = true)
            val database = open(path)
            try {
                val dao = database.spoolDao()
                val original = assertNotNull(dao.getSpool(7).first())
                val log = assertNotNull(dao.getUsageLogById(31).first())
                assertFailsWith<SQLiteException> { dao.insertUsageLog(log.copy(id = 0, title = "Duplicate UUID")) }
                assertEquals(log, dao.getUsageLogById(31).first())
                dao.updateSpool(original.copy(note = "Edited", price = 40.0))
                dao.updateCurrentWeightWithTare(7, 730.0, 142.0)
                dao.markAsDried(7, 725.0, 143.0, 789)
                assertEquals(original.uuid, dao.getSpool(7).first()!!.uuid)
                assertEquals(log.uuid, dao.getUsageLogById(31).first()!!.uuid)
                assertTrue(dao.editLogAndRestoreCurrentWeight(log.copy(title = "Edited print", gramsUsed = 12.5)))
                assertEquals(log.copy(title = "Edited print", gramsUsed = 12.5), dao.getUsageLogById(31).first())

                dao.insertSpool(newSpool())
                val added = dao.getAllSpools().first().single { it.id !in listOf(7, 19) }
                assertTrue(added.id > 900, "Deleted spool IDs must not be reused")
                dao.insertUsageLog(UsageLog(spoolId = added.id, title = "New", gramsUsed = 1.0, timestamp = 1, isFailure = false))
                assertTrue(dao.getSpoolUsage(added.id).first().single().id > 1200, "Deleted log IDs must not be reused")

                dao.deleteSpool(original)
                assertTrue(dao.getSpoolUsage(7).first().isEmpty())
                assertNull(dao.getUsageLogById(31).first())
                assertNull(dao.getUsageLogById(32).first())
                assertNotNull(dao.getUsageLogById(33).first())
                assertNotNull(dao.getSpool(19).first())
            } finally {
                database.close()
            }
        }
    }

    @Test fun accountInventoryIsQueuedOnceOnUpgradeWithoutChangingStoredValues() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 17, populated = true)
            driver.open(path).use { it.execSQL("UPDATE filaments SET owner_id = 'account-a' WHERE id = 7") }
            val before = snapshot(path, 17)
            val db = open(path)
            val queued = try {
                val changes = db.spoolDao().pendingInventoryChanges("account-a")
                assertEquals(5, changes.size)
                assertEquals(listOf("spool", "usage_log", "usage_log", "usage_log", "usage_log"), changes.map { it.entityType })
                assertTrue(changes.all { it.operation == "upsert" })
                assertTrue(db.spoolDao().pendingInventoryChanges("").isEmpty())
                changes
            } finally { db.close() }
            assertEquals(before, snapshot(path, 17))
            val reopened = open(path)
            try { assertEquals(queued, reopened.spoolDao().pendingInventoryChanges("account-a")) }
            finally { reopened.close() }
        }
    }

    @Test fun version18PendingOperationsKeepBytesAndIdsBeforeCheckpointMetadataIsQueued() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 18, populated = true)
            driver.open(path).use { it.execSQL("UPDATE filaments SET owner_id = 'account-a' WHERE id = 7") }
            val before = snapshot(path, 18)
            val db = open(path)
            try {
                val pending = db.spoolDao().pendingInventoryChanges("account-a")
                assertEquals(5, pending.size)
                assertTrue(pending.all { it.acknowledgedAt == null })
                assertNull(db.inventorySyncDao().serverRevision("account-a", pending.first().spoolUuid))
            } finally { db.close() }
            assertCheckpointMigrationPreserves(before, snapshot(path, 18))
            driver.open(path).use {
                assertEquals(listOf(listOf("900")), it.rows("SELECT seq FROM sqlite_sequence WHERE name = 'filaments'"))
                assertEquals(listOf(listOf("1200")), it.rows("SELECT seq FROM sqlite_sequence WHERE name = 'usage_log'"))
                assertTrue(it.rows("PRAGMA foreign_key_check").isEmpty())
            }
        }
    }

    @Test fun version19PreservesFrozenBatchesRevisionsAndPendingOperations() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 19, populated = true)
            driver.open(path).use {
                it.execSQL("UPDATE filaments SET owner_id = 'account-a' WHERE id = 7")
                it.execSQL("INSERT INTO inventory_sync_state SELECT owner_id, uuid, 9 FROM filaments WHERE id = 7")
                it.execSQL("INSERT INTO inventory_upload_batches SELECT owner_id, uuid, 'saved-batch', 9, '{}', '[]', NULL FROM filaments WHERE id = 7")
                it.execSQL("DROP TABLE inventory_remote_apply")
            }
            val before = snapshot(path, 19)
            val db = open(path)
            try {
                assertEquals(5, db.spoolDao().pendingInventoryChanges("account-a").size)
                val spool = db.spoolDao().getAllSpools().first().single { it.id == 7 }
                assertEquals(9L, db.inventorySyncDao().serverRevision("account-a", spool.uuid))
                assertEquals("saved-batch", db.inventorySyncDao().batch("account-a", spool.uuid)?.batchId)
            } finally { db.close() }
            assertCheckpointMigrationPreserves(before, snapshot(path, 19))
        }
    }

    @Test fun version20PreservesConflictCursorAndAllExistingInventory() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 20, populated = true)
            driver.open(path).use {
                it.execSQL("UPDATE filaments SET owner_id = 'account-a' WHERE id = 7")
                it.execSQL("INSERT INTO inventory_sync_state SELECT owner_id, uuid, 9 FROM filaments WHERE id = 7")
                it.execSQL("INSERT INTO inventory_upload_batches SELECT owner_id, uuid, 'conflicted-batch', 9, '{}', '[]', 'saved-conflict' FROM filaments WHERE id = 7")
                it.execSQL("INSERT INTO inventory_pull_state VALUES ('account-a', 99)")
            }
            val before = snapshot(path, 20)
            val db = open(path)
            try {
                assertEquals(99L, db.inventorySyncDao().pullCursor("account-a"))
                assertEquals(1, db.inventorySyncDao().conflictCount("account-a"))
                assertTrue(db.inventorySyncDao().resolutions("account-a").isEmpty())
            } finally { db.close() }
            assertCheckpointMigrationPreserves(before, snapshot(path, 20))
        }
    }

    @Test fun version21BackfillsAcknowledgedDeletesWithoutChangingExistingState() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 21, populated = true)
            driver.open(path).use {
                it.execSQL("PRAGMA foreign_keys=ON")
                it.execSQL("UPDATE filaments SET owner_id='account-a' WHERE id=7")
                it.execSQL("INSERT INTO inventory_pull_state VALUES ('account-a',77)")
                it.execSQL("INSERT INTO inventory_conflict_resolutions VALUES ('old-copy','account-a','saved-uuid','cloud','{}','{}',123)")
                it.execSQL("DELETE FROM filaments WHERE id=7")
                it.execSQL("UPDATE pending_inventory_changes SET acknowledged_at=555")
            }
            val before = snapshot(path, 21)
            val db = open(path)
            try {
                assertEquals(77L, db.inventorySyncDao().pullCursor("account-a"))
                assertEquals(1, db.inventorySyncDao().resolutions("account-a").size)
                val sources = db.inventoryRecoveryDao().observeSources("account-a").first()
                assertEquals(3, sources.size)
                val deleted = sources.single { it.kind == "deleted_device" }
                val payload = Json.parseToJsonElement(deleted.snapshot).jsonObject
                assertEquals("Prusament", payload.getValue("spool").jsonObject.getValue("brand").jsonPrimitive.content)
                assertEquals(setOf("Benchy Test", "Failed print"), payload.getValue("logs").jsonArray.map {
                    it.jsonObject.getValue("title").jsonPrimitive.content
                }.toSet())
                assertNull(deleted.restoredUuid)
                assertTrue(db.inventoryRecoveryDao().observeSources("other").first().isEmpty())
                assertTrue(db.spoolDao().pendingInventoryChanges("account-a").isEmpty())
            } finally { db.close() }
            assertEquals(before, snapshot(path, 21))
            val reopened = open(path)
            try { assertEquals(3, reopened.inventoryRecoveryDao().observeSources("account-a").first().size) }
            finally { reopened.close() }
        }
    }

    @Test fun version22PreservesRecoveryAndReceiptsThenInstallsRemovalSuppression() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 22, populated = true)
            driver.open(path).use {
                it.execSQL("INSERT INTO inventory_recovery_versions VALUES ('account-a','deleted:cloud:old','deleted_cloud','{}',123)")
                it.execSQL("INSERT INTO inventory_recovery_restores VALUES ('account-a','deleted:cloud:old','restored-uuid',456)")
                it.execSQL("INSERT INTO inventory_conflict_resolutions VALUES ('old-copy','account-a','saved-uuid','cloud','{}','{}',123)")
            }
            val before = snapshot(path, 22)
            val db = open(path)
            try { assertEquals(3, db.inventoryRecoveryDao().observeSources("account-a").first().size) }
            finally { db.close() }
            assertEquals(before, snapshot(path, 22))
            val reopened = open(path)
            try {
                assertTrue(reopened.inventoryRecoveryDao().remove("account-a", "deleted:cloud:old"))
                reopened.inventorySyncDao().saveDeletedCloud("account-a", "old", "{}", 999)
                assertNull(reopened.inventoryRecoveryDao().source("account-a", "deleted:cloud:old"))
                assertTrue(reopened.inventoryRecoveryDao().isRemoved("account-a", "deleted:cloud:old"))
            } finally { reopened.close() }
            driver.open(path).use {
                assertEquals(listOf(listOf("restored-uuid")), it.rows("SELECT spool_uuid FROM inventory_recovery_restores"))
                assertTrue(it.rows("PRAGMA foreign_key_check").isEmpty())
            }
        }
    }

    @Test fun archiveAndRestoreAreOwnedAtomicAndKeepStockHistoryAndCurrency() = runBlocking {
        withDatabaseFile { path ->
            val db = open(path)
            try {
                val dao = db.spoolDao()
                dao.insertSpool(newSpool().copy(ownerId="a",currentWeight=1000.0,totalWeight=1000.0,currencyCode="USD"))
                val original = dao.getOwnedSpools("a").first().single()
                val usage = UsageLog(spoolId=original.id,title="Keep",gramsUsed=100.0,timestamp=1,isFailure=false,pricePerPrint=2.0,currencyCode="USD")
                assertTrue(dao.insertOwnedLogAndDeductWeight("a",usage))
                val current = dao.getOwnedSpools("a").first().single()
                val history = dao.getSpoolUsage(current.id).first()
                assertFalse(dao.setOwnedArchived("b",current,true,123))
                assertTrue(dao.setOwnedArchived("a",current,true,123))
                val archived = dao.getOwnedSpools("a").first().single()
                assertEquals(current.copy(archivedAt=123),archived)
                assertEquals(history,dao.getSpoolUsage(current.id).first())
                assertFalse(dao.insertOwnedLogAndDeductWeight("a",usage.copy(uuid="new-print")))
                assertFalse(dao.updateOwnedSpoolFromDraft("a",current,current))
                assertFalse(dao.setOwnedArchived("a",current,false,124),"Stale editor cannot restore")
                assertEquals(900.0,dao.getCurrentWeight(current.id))
                val queued = dao.pendingInventoryChanges("a").last()
                assertEquals("123",Json.parseToJsonElement(queued.payload).jsonObject.getValue("archived_at").jsonPrimitive.content)
                assertTrue(dao.setOwnedArchived("a",archived,false,124))
                assertEquals(current,dao.getOwnedSpools("a").first().single())
                assertEquals(history,dao.getSpoolUsage(current.id).first())
                assertTrue(dao.insertOwnedLogAndDeductWeight("a",usage.copy(uuid="new-print")))
            } finally { db.close() }
        }
    }

    @Test fun archiveUpgradePreservesInventoryAndFrozenQueueBytes() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path,25,populated=true)
            driver.open(path).use {
                it.execSQL("UPDATE filaments SET owner_id='a' WHERE id=7")
                it.execSQL("INSERT INTO inventory_upload_batches SELECT owner_id,uuid,'frozen-archive',0,'unchanged request','[]',NULL FROM filaments WHERE id=7")
            }
            val before=snapshot(path,25)
            val db=open(path)
            try {
                assertTrue(db.spoolDao().getAllSpools().first().all { it.archivedAt==null })
            } finally { db.close() }
            assertEquals(before,snapshot(path,25))
        }
    }

    @Test fun stalePrintCurrencyCannotRelabelCostsOrDeductStock() = runBlocking {
        withDatabaseFile { path ->
            val db = open(path)
            try {
                val dao = db.spoolDao()
                dao.insertSpool(newSpool().copy(totalWeight=1000.0,currentWeight=1000.0,price=20.0,currencyCode="USD"))
                val spool = dao.getAllSpools().first().single()
                val stale = UsageLog(spoolId=spool.id,title="Stale",gramsUsed=100.0,timestamp=1,isFailure=false,pricePerPrint=2.0,currencyCode="EUR")
                assertTrue(!dao.insertOwnedLogAndDeductWeight("", stale))
                assertEquals(1000.0,dao.getCurrentWeight(spool.id))
                assertTrue(dao.getSpoolUsage(spool.id).first().isEmpty())
                assertTrue(dao.insertOwnedLogAndDeductWeight("", stale.copy(currencyCode="USD")))
                val log = dao.getSpoolUsage(spool.id).first().single()
                assertTrue(!dao.editLogAndRestoreCurrentWeight(log.copy(currencyCode="EUR",gramsUsed=50.0,pricePerPrint=1.0)))
                assertEquals(log,dao.getSpoolUsage(spool.id).first().single())
                assertEquals(900.0,dao.getCurrentWeight(spool.id))
            } finally { db.close() }
        }
    }

    @Test fun currencyUpgradePreservesLegacyAmountsAndFrozenRequestsThenQueuesCurrency() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 24, populated = true)
            driver.open(path).use {
                it.execSQL("UPDATE filaments SET owner_id='account-a' WHERE id=7")
                it.execSQL("INSERT INTO inventory_upload_batches SELECT owner_id,uuid,'frozen-currency',0,'original bytes','[]',NULL FROM filaments WHERE id=7")
            }
            val before = snapshot(path, 24)
            val db = open(path)
            try {
                val dao = db.spoolDao()
                val spool = dao.getSpool(7).first()!!
                assertNull(spool.currencyCode)
                assertTrue(dao.getSpoolUsage(7).first().all { it.currencyCode == null })
            } finally { db.close() }
            assertEquals(before, snapshot(path, 24), "No rewrites or extra queue entries on migration")
            val reopened = open(path)
            try {
                val dao = reopened.spoolDao()
                val spool = dao.getSpool(7).first()!!
                dao.updateSpool(spool.copy(currencyCode="USD"))
                val payload = Json.parseToJsonElement(dao.pendingInventoryChanges("account-a").last().payload).jsonObject
                assertEquals("USD", payload.getValue("currency_code").jsonPrimitive.content)
                assertEquals("original bytes", reopened.inventorySyncDao().batch("account-a",spool.uuid)!!.request)
            } finally { reopened.close() }
        }
    }

    @Test fun weightUpgradePreservesLegacyRowsQueueAndFrozenBytesWithoutInferringVerification() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 27, populated = true)
            driver.open(path).use {
                it.execSQL("UPDATE filaments SET owner_id='account-a' WHERE id=7")
                it.execSQL("INSERT INTO inventory_upload_batches SELECT owner_id,uuid,'frozen-weight',0,'original weight request','[]',NULL FROM filaments WHERE id=7")
            }
            val before = snapshot(path, 27)
            val db = open(path)
            try {
                val spool = db.spoolDao().getSpool(7).first()!!
                assertNull(spool.weightVerification)
                assertEquals("original weight request", db.inventorySyncDao().batch("account-a", spool.uuid)!!.request)
                assertEquals(before, snapshot(path, 27))
                db.spoolDao().updateSpool(spool.copy(note = "Weight metadata still unknown"))
                val payload = Json.parseToJsonElement(db.spoolDao().pendingInventoryChanges("account-a").last().payload).jsonObject
                assertTrue("weight_verification" in payload)
            } finally { db.close() }
        }
    }

    @Test fun costBasisUpgradeKeepsLegacyAmountsQueueAndFrozenBytes() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path, 26, populated = true)
            driver.open(path).use {
                it.execSQL("UPDATE filaments SET owner_id='account-a',price=0 WHERE id=7")
                it.execSQL("INSERT INTO inventory_upload_batches SELECT owner_id,uuid,'frozen-cost',0,'original bytes','[]',NULL FROM filaments WHERE id=7")
            }
            val before = snapshot(path, 26)
            val db = open(path)
            try {
                val spool = db.spoolDao().getSpool(7).first()!!
                assertNull(spool.priceKnown)
                db.spoolDao().getSpoolUsage(7).first().forEach {
                    assertNull(it.priceKnown); assertNull(it.costBasisAmount); assertNull(it.costBasisGrams)
                }
            } finally { db.close() }
            assertEquals(before, snapshot(path, 26))
        }
    }

    @Test fun ownedCostSnapshotsCannotBeReplacedAndSurviveRecoverySerialization() = runBlocking {
        withDatabaseFile { path ->
            val db = open(path)
            try {
                val dao = db.spoolDao()
                dao.insertSpool(newSpool().copy(ownerId="a",price=20.0,totalWeight=1000.0,currentWeight=1000.0,
                    currencyCode="USD",priceKnown=true))
                val spool = dao.getAllSpools().first().single()
                val draft = UsageLog(spoolId=spool.id,title="Print",gramsUsed=100.0,timestamp=1,isFailure=false,
                    pricePerPrint=2.0,currencyCode="USD",priceKnown=true,costBasisAmount="20.0",costBasisGrams="1000.0")
                assertFalse(dao.insertOwnedLogAndDeductWeight("a",draft.copy(costBasisAmount="30.0",pricePerPrint=3.0)))
                assertEquals(1000.0,dao.getCurrentWeight(spool.id))
                assertTrue(dao.insertOwnedLogAndDeductWeight("a",draft))
                val saved = dao.getSpoolUsage(spool.id).first().single()
                dao.updateSpool(spool.copy(price=30.0,currentWeight=900.0))
                assertFalse(dao.editLogAndRestoreCurrentWeight(saved.copy(costBasisAmount="30.0")))
                assertFalse(dao.editLogAndRestoreCurrentWeight(saved.copy(costBasisAmount=null,costBasisGrams=null)))
                assertFalse(dao.editLogAndRestoreCurrentWeight(saved.copy(priceKnown=false)))
                assertTrue(dao.editLogAndRestoreCurrentWeight(saved.copy(gramsUsed=50.5,pricePerPrint=1.01)))
                val updated=dao.getSpoolUsage(spool.id).first().single()
                assertEquals("20.0",updated.costBasisAmount)
                val payload=Json.parseToJsonElement(dao.pendingInventoryChanges("a").last().payload).jsonObject
                assertEquals("20.0",payload.getValue("cost_basis_amount").jsonPrimitive.content)
                assertEquals("true",updated.priceKnown.toString())
                dao.deleteOwnedSpool("a",dao.getSpool(spool.id).first()!!)
                val recovery=db.inventorySyncDao().currentSpoolSnapshot("a",spool.uuid)
                assertNull(recovery)
                driver.open(path).use { connection ->
                    val versions=connection.rows("SELECT snapshot FROM inventory_recovery_versions WHERE owner_id='a'")
                    assertTrue(versions.single().single()!!.contains("cost_basis_amount"))
                }
            } finally { db.close() }
        }
    }

    @Test fun version28AddsOnlyLocalAttemptsWithoutChangingSavedInventoryQueueOrRecovery() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path,28,populated = true)
            driver.open(path).use { c ->
                c.execSQL("UPDATE filaments SET owner_id='account-a', currency_code='INR', price_known=1 WHERE id=7")
                c.execSQL("UPDATE filaments SET weight_verification='saved-verification-bytes' WHERE id=7")
            }
            val before = snapshot(path,28)
            val migrated = open(path)
            try {
                assertEquals(before,snapshot(path,28),"All pre-existing columns and queue payloads stay identical")
                assertTrue(migrated.spoolDao().openPrintAttempts("account-a").first().isEmpty())
                driver.open(path).use { c ->
                    assertEquals(listOf(listOf("30")),c.rows("PRAGMA user_version"))
                    assertTrue(c.rows("PRAGMA foreign_key_check").isEmpty())
                    assertEquals(listOf(listOf("ok")),c.rows("PRAGMA integrity_check"))
                }
            } finally { migrated.close() }
        }
    }

    @Test fun version29PreservesActiveHoldsCancelledReceiptsAndAllPreviousTables() = runBlocking {
        withDatabaseFile { path ->
            createLegacy(path,29,populated = true)
            driver.open(path).use { c ->
                c.execSQL("""INSERT INTO print_attempts VALUES ('active','',7,'00000000-0000-4000-8000-000000000007',
                    'Saved print','120','10','{}','TRACKING',1,2)""")
                c.execSQL("""INSERT INTO print_attempts VALUES ('cancelled','',19,'00000000-0000-4000-8000-000000000019',
                    'Cancelled print','20','10','{}','CANCELLED',1,2)""")
            }
            val before = snapshot(path,29)
            val migrated = open(path)
            try {
                assertEquals(before,snapshot(path,29))
                val active = migrated.spoolDao().printAttempt("","active")!!
                assertEquals(PrintAttempt.TRACKING,active.state)
                assertNull(active.actualGrams);assertNull(active.actualCost);assertNull(active.finishedAt);assertNull(active.usageUuid)
                assertEquals(listOf("120"),migrated.spoolDao().printHolds("",active.spoolUuid))
            } finally { migrated.close() }
        }
    }

    private fun open(path: String) = getSpoolDatabase(Room.databaseBuilder<SpoolDatabase>(
        name = path,
        factory = { SpoolDatabaseConstructor.initialize() },
    ))

    private fun assertCheckpointMigrationPreserves(before: Map<String, List<List<String?>>>, after: Map<String, List<List<String?>>>) {
        for ((table, rows) in before) {
            if (table == "pending_inventory_changes") {
                val current = after.getValue(table)
                assertEquals(rows, current.take(rows.size), "Existing operation IDs and bytes stay unchanged")
                val added = current.drop(rows.size)
                assertEquals(2, added.size, "Only the two owned history checkpoints are queued")
                assertTrue(added.all { it[2] == "account-a" && it[3] == "usage_log" &&
                    Json.parseToJsonElement(it[7]!!).jsonObject.getValue("stock_covered").jsonPrimitive.content == "1" })
            } else assertEquals(rows, after[table], table)
        }
    }

    private fun schema(version: Int): JsonObject {
        val directory = checkNotNull(getenv("SPOOL_SCHEMA_DIR")?.toKString()) { "Run via :core:database:iosSimulatorArm64Test" }
        val text = checkNotNull(NSString.stringWithContentsOfFile(
            "$directory/com.aadil.spool.data.SpoolDatabase/$version.json", NSUTF8StringEncoding, null,
        ))
        return Json.parseToJsonElement(text).jsonObject["database"]!!.jsonObject
    }

    private fun createLegacy(path: String, version: Int, populated: Boolean) {
        val schema = schema(version)
        driver.open(path).use { connection ->
            connection.execSQL("PRAGMA foreign_keys = ON")
            for (entity in schema["entities"]!!.jsonArray) {
                val table = entity.jsonObject["tableName"]!!.jsonPrimitive.content
                connection.execSQL(entity.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                if (populated && table in listOf("filaments", "usage_log")) {
                    val columns = entity.jsonObject["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
                    val fixtures = if (table == "filaments") spoolRows else logRows
                    fixtures.forEach { fixture ->
                        val row = mapOf("owner_id" to "''", "stock_covered" to "0", "currency_code" to "NULL", "archived_at" to "NULL", "price_known" to "NULL", "cost_basis_amount" to "NULL", "cost_basis_grams" to "NULL", "weight_verification" to "NULL") + fixture + ("uuid" to "'00000000-0000-4000-8000-${fixture.getValue("id").padStart(12, '0')}'")
                        connection.execSQL("INSERT INTO `$table` (${columns.joinToString { "`$it`" }}) VALUES (${columns.joinToString { row.getValue(it) }})")
                    }
                    connection.execSQL("UPDATE sqlite_sequence SET seq = ${if (table == "filaments") 900 else 1200} WHERE name = '$table'")
                }
            }
            if (version >= 16) {
                for (entity in schema["entities"]!!.jsonArray) {
                    val table = entity.jsonObject["tableName"]!!.jsonPrimitive.content
                    entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                        connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    }
                }
            }
            if (version >= 18) installInventoryOutbox(connection)
            if (version >= 22) installInventoryRecovery(connection)
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("PRAGMA user_version = $version")
        }
    }

    private fun snapshot(path: String, version: Int): Map<String, List<List<String?>>> =
        driver.open(path).use { connection ->
            schema(version)["entities"]!!.jsonArray.associate { entity ->
                val table = entity.jsonObject["tableName"]!!.jsonPrimitive.content
                val columns = entity.jsonObject["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
                    .filterNot { version == 11 && table == "usage_log" && it == "price_per_print" }
                table to connection.rows("SELECT ${columns.joinToString { "`$it`" }} FROM `$table` ORDER BY `${columns.first()}`")
            }
        }

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { statement ->
        buildList {
            while (statement.step()) add(List(statement.getColumnCount()) { index ->
                if (statement.isNull(index)) null else statement.getText(index)
            })
        }
    }

    private suspend fun withDatabaseFile(block: suspend (String) -> Unit) {
        val path = NSTemporaryDirectory() + "spool-migration-${Uuid.random()}.db"
        try {
            block(path)
        } finally {
            listOf("", "-wal", "-shm").forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        }
    }

    private fun assertUuid(value: String) {
        assertEquals(value, Uuid.parse(value).toString())
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(value))
    }

    private fun newSpool() = Filament(brand = "New", material = "PLA", colorName = "Black", colorHex = 0, note = "")

    private val spoolRows = listOf(
        mapOf(
            "id" to "7", "brand" to "'Prusament'", "material" to "'PLA'", "color_name" to "'Galaxy Black'",
            "color_hex" to "4280821800", "total_weight" to "1000.0", "current_weight" to "750.25",
            "temp_nozzle" to "215", "temp_bed" to "60", "note" to "'Production spool: it''s dry\n第二行'",
            "price" to "29.99", "timestamp" to "1700000000000", "dry_baseline_weight" to "745.5",
            "dry_baseline_tare_grams" to "140.25", "last_weighed_tare_grams" to "141.5", "last_dried_at" to "1700000002000",
        ),
        mapOf(
            "id" to "19", "brand" to "'Other'", "material" to "'PETG'", "color_name" to "'White'",
            "color_hex" to "4294967295", "total_weight" to "500.5", "current_weight" to "0.0",
            "temp_nozzle" to "0", "temp_bed" to "0", "note" to "''", "price" to "0.0", "timestamp" to "1",
            "dry_baseline_weight" to "NULL", "dry_baseline_tare_grams" to "NULL", "last_weighed_tare_grams" to "NULL", "last_dried_at" to "NULL",
        ),
    )
    private val logRows = listOf(
        mapOf("id" to "31", "spoolId" to "7", "title" to "'Benchy Test'", "grams_used" to "15.5", "timestamp" to "1700000001000", "is_failure" to "0", "price_per_print" to "0.46"),
        mapOf("id" to "32", "spoolId" to "7", "title" to "'Failed print'", "grams_used" to "234.25", "timestamp" to "1700000002000", "is_failure" to "1", "price_per_print" to "7.0251575"),
        mapOf("id" to "33", "spoolId" to "19", "title" to "'Other spool'", "grams_used" to "500.5", "timestamp" to "1700000003000", "is_failure" to "0", "price_per_print" to "0.0"),
    )
}
