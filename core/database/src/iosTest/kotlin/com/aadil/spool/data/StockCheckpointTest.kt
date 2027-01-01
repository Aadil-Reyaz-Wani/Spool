package com.aadil.spool.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.aadil.spool.core.model.*
import com.aadil.spool.core.model.RemoteInventoryLog
import com.aadil.spool.core.model.RemoteInventorySnapshot
import com.aadil.spool.core.model.RemoteInventorySpool
import com.aadil.spool.data.entity.Filament
import com.aadil.spool.data.entity.UsageLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.test.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)
class StockCheckpointTest {
    private suspend fun fixture(block: suspend (SpoolDatabase, String) -> Unit) {
        val path = NSTemporaryDirectory() + "spool-checkpoint-${Uuid.random()}.db"
        val db = getSpoolDatabase(Room.databaseBuilder<SpoolDatabase>(name = path, factory = { SpoolDatabaseConstructor.initialize() }))
        try { block(db, path) } finally {
            db.close()
            listOf("", "-wal", "-shm").forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        }
    }
    private fun spool() = Filament(brand = "Test", material = "PLA", colorName = "Black", colorHex = 0,
        totalWeight = 1000.0, currentWeight = 1000.0, note = "", ownerId = "a")
    private fun log(id: Int) = UsageLog(spoolId = id, title = "Print", gramsUsed = 100.0,
        timestamp = 123, isFailure = false, pricePerPrint = 2.0)

    @Test fun weighInCoversOldHistoryButLaterPrintsStillAdjustStock() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao()
            dao.insertSpool(spool())
            val parent = dao.getOwnedSpools("a").first().single()
            assertTrue(dao.insertOwnedLogAndDeductWeight("a", log(parent.id)))
            val staleEditor = dao.getOwnedUsage("a", parent.id).first().single()
            dao.updateOwnedWeightWithTare("a", parent.id, 850.0, 140.0)
            assertTrue(dao.updateOwnedLog("a", staleEditor.copy(gramsUsed = 50.0), true))
            assertEquals(850.0, dao.getCurrentWeight(parent.id))
            assertTrue(dao.ownedLog("a", staleEditor.id)!!.stockCovered)
            // Identical timestamps cannot confuse the checkpoint, including backdated new prints.
            assertTrue(dao.insertOwnedLogAndDeductWeight("a", log(parent.id).copy(timestamp = 0)))
            val after = dao.getOwnedUsage("a", parent.id).first().single { it.id != staleEditor.id }
            assertFalse(after.stockCovered)
            assertEquals(750.0, dao.getCurrentWeight(parent.id))
            assertTrue(dao.updateOwnedLog("a", after.copy(gramsUsed = 50.0), true))
            assertEquals(800.0, dao.getCurrentWeight(parent.id))
            dao.deleteOwnedLog("a", after, true) // Stored 50g, stale caller still says 100g.
            assertEquals(850.0, dao.getCurrentWeight(parent.id))
            dao.deleteOwnedLog("a", after, true)
            dao.deleteOwnedLog("a", staleEditor, true)
            assertEquals(850.0, dao.getCurrentWeight(parent.id))
            assertEquals(140.0, dao.ownedSpool("a", parent.id)!!.lastWeighedTareGrams)
            assertTrue(dao.getOwnedUsage("a", parent.id).first().isEmpty())
        }
    }

    @Test fun manualCorrectionsAndDryingCoverHistoryButOrdinaryEditsDoNot() = runBlocking {
        for (correction in listOf("manual", "draft", "dry")) fixture { db, _ ->
            val dao = db.spoolDao(); dao.insertSpool(spool())
            val parent = dao.getOwnedSpools("a").first().single()
            dao.insertOwnedLogAndDeductWeight("a", log(parent.id))
            val old = dao.getOwnedUsage("a", parent.id).first().single()
            val current = dao.ownedSpool("a", parent.id)!!
            assertTrue(dao.updateOwnedSpoolFromDraft("a", current.copy(price = 25.0), current))
            assertFalse(dao.ownedLog("a", old.id)!!.stockCovered)
            when (correction) {
                "manual" -> dao.updateOwnedWeight("a", parent.id, 850.0)
                "draft" -> {
                    val latest = dao.ownedSpool("a", parent.id)!!
                    assertTrue(dao.updateOwnedSpoolFromDraft("a", latest.copy(currentWeight = 850.0), latest))
                }
                else -> dao.markOwnedAsDried("a", parent.id, 850.0, 140.0, 1234)
            }
            assertFalse(dao.updateOwnedLog("b", old.copy(gramsUsed = 1.0), true))
            assertFalse(dao.updateOwnedLog("a", old.copy(uuid = "wrong"), true))
            assertFalse(dao.updateOwnedLog("a", old.copy(gramsUsed = Double.NaN), true))
            assertTrue(dao.updateOwnedLog("a", old.copy(gramsUsed = 2000.0), true))
            dao.deleteOwnedLog("a", old, true)
            assertEquals(850.0, dao.getCurrentWeight(parent.id))
            if (correction == "dry") {
                assertEquals(850.0, dao.ownedSpool("a", parent.id)!!.dryBaselineWeight)
                dao.insertOwnedLogAndDeductWeight("a", log(parent.id))
                val newer = dao.getOwnedUsage("a", parent.id).first().single()
                assertEquals(750.0, dao.ownedSpool("a", parent.id)!!.dryBaselineWeight)
                dao.updateOwnedLog("a", newer.copy(title = "Renamed"), true)
                assertEquals(750.0, dao.ownedSpool("a", parent.id)!!.dryBaselineWeight)
                dao.deleteOwnedLog("a", newer, true)
                assertEquals(850.0, dao.ownedSpool("a", parent.id)!!.dryBaselineWeight)
                assertEquals(1234L, dao.ownedSpool("a", parent.id)!!.lastDriedAt)
            }
        }
    }

    @Test fun checkpointAndOutboxRollBackTogetherAndRejectCrossAccountCorrections() = runBlocking {
        fixture { db, path ->
            val dao = db.spoolDao(); dao.insertSpool(spool())
            val parent = dao.getOwnedSpools("a").first().single()
            dao.insertOwnedLogAndDeductWeight("a", log(parent.id))
            val before = dao.pendingInventoryChanges("a")
            dao.updateOwnedWeightWithTare("b", parent.id, 1.0, 0.0)
            assertEquals(900.0, dao.getCurrentWeight(parent.id))
            assertFalse(dao.getOwnedUsage("a", parent.id).first().single().stockCovered)
            BundledSQLiteDriver().open(path).use {
                it.execSQL("CREATE TRIGGER fail_checkpoint BEFORE UPDATE ON usage_log BEGIN SELECT RAISE(ABORT,'test'); END")
            }
            assertFails { dao.updateOwnedWeightWithTare("a", parent.id, 850.0, 140.0) }
            assertEquals(900.0, dao.getCurrentWeight(parent.id))
            assertEquals(before, dao.pendingInventoryChanges("a"))
        }
    }

    @Test fun checkpointSurvivesOutboxRemoteApplyAndLegacySnapshots() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); dao.insertSpool(spool())
            val parent = dao.getOwnedSpools("a").first().single()
            dao.insertOwnedLogAndDeductWeight("a", log(parent.id))
            val old = dao.getOwnedUsage("a", parent.id).first().single()
            dao.updateOwnedWeightWithTare("a", parent.id, 850.0, 140.0)
            val queued = dao.pendingInventoryChanges("a").last { it.entityType == "usage_log" }
            assertEquals("1", Json.parseToJsonElement(queued.payload).jsonObject.getValue("stock_covered").jsonPrimitive.content)
            val remoteSpool = RemoteInventorySpool("a", parent.uuid, 1, null, "Test", "PLA", "Black", 0,
                1000.0, 850.0, 0, 0, "", 0.0, 0, null, null, 140.0, null)
            val remoteLog = RemoteInventoryLog("a", old.uuid, parent.uuid, null, "Print", 100.0, 123, false, 2.0, true)
            val sync = db.inventorySyncDao()
            sync.applyRemoteSnapshot("a", RemoteInventorySnapshot(remoteSpool, listOf(remoteLog)))
            assertTrue(dao.ownedLog("a", old.id)!!.stockCovered)
            sync.applyRemoteSnapshot("a", RemoteInventorySnapshot(remoteSpool.copy(revision = 2), listOf(remoteLog.copy(stockCovered = null))))
            assertTrue(dao.ownedLog("a", old.id)!!.stockCovered)
            // A different device downloads explicit false for a print made after the reading.
            val fresh = remoteLog.copy(uuid = Uuid.random().toString(), stockCovered = false)
            sync.applyRemoteSnapshot("a", RemoteInventorySnapshot(remoteSpool.copy(revision = 3), listOf(remoteLog, fresh)))
            assertFalse(sync.logByUuid(fresh.uuid)!!.stockCovered)
        }
    }
    @Test fun firstDownloadOfUnmodifiedLegacyCloudDataProtectsKnownMeasurements() = runBlocking {
        for (measured in listOf(true, false)) fixture { db, _ ->
            val parent = RemoteInventorySpool("a", "legacy-parent", 1, null, "Legacy", "PLA", "Black", 0,
                1000.0, 850.0, 0, 0, "", 20.0, 123, null, null, if (measured) 140.0 else null, null)
            val old = RemoteInventoryLog("a", "legacy-print", parent.uuid, null, "Original", 100.0, 123, false, 2.0)
            val sync = db.inventorySyncDao()
            sync.applyRemoteSnapshot("a", RemoteInventorySnapshot(parent, listOf(old)))
            val stored = sync.logByUuid(old.uuid)!!
            assertEquals(measured, stored.stockCovered)
            assertEquals(2.0, stored.pricePerPrint)
            assertTrue(db.spoolDao().pendingInventoryChanges("a").isEmpty())
            db.spoolDao().deleteOwnedLog("a", stored, true)
            assertEquals(if (measured) 850.0 else 950.0, db.spoolDao().getCurrentWeight(stored.spoolId))
        }
    }

    @Test fun verifiedMeasurementsAreAtomicOwnerCheckedAndPreservedInOutboxRecoveryAndPull() = runBlocking {
        fixture { db, path ->
            val dao = db.spoolDao()
            dao.insertOwnedSpool("a", spool())
            val original = dao.getOwnedSpools("a").first().single()
            assertTrue(dao.insertOwnedLogAndDeductWeight("a", log(original.id)))
            val expected = dao.ownedSpool("a", original.id)!!
            val m = WeightMeasurement(WeightSource.SCALE_CUSTOM, WeightReason.WEIGH, 1234, expected.currentWeight, 140.0, 280.0, 140.0)
            assertFalse(dao.recordOwnedWeightVerification("b", expected, RollKind.SINGLE, m))
            assertFalse(dao.recordOwnedWeightVerification("a", original, RollKind.SINGLE, m))
            assertFalse(dao.recordOwnedWeightVerification("a", expected, RollKind.SINGLE, m.copy(netGrams = 200.0)))
            val queued = dao.pendingInventoryChanges("a")
            BundledSQLiteDriver().open(path).use {
                it.execSQL("CREATE TRIGGER fail_weight_checkpoint BEFORE UPDATE ON usage_log BEGIN SELECT RAISE(ABORT,'test'); END")
            }
            assertFails { dao.recordOwnedWeightVerification("a", expected, RollKind.SINGLE, m) }
            assertEquals(expected, dao.ownedSpool("a", expected.id))
            assertEquals(queued, dao.pendingInventoryChanges("a"))
            BundledSQLiteDriver().open(path).use { it.execSQL("DROP TRIGGER fail_weight_checkpoint") }
            assertTrue(dao.recordOwnedWeightVerification("a", expected, RollKind.SINGLE, m))
            val measured = dao.ownedSpool("a", expected.id)!!
            assertEquals(140.0, measured.currentWeight)
            assertEquals(m, decodeWeightVerification(measured.weightVerification)!!.measurement)
            val savedLog = dao.getOwnedUsage("a", expected.id).first().single()
            assertTrue(savedLog.stockCovered)
            assertEquals(2.0, savedLog.pricePerPrint)
            assertEquals(measured.weightVerification,
                Json.parseToJsonElement(db.inventorySyncDao().currentSpoolSnapshot("a", measured.uuid)!!).jsonObject.getValue("weight_verification").jsonPrimitive.content)
            dao.deleteOwnedLog("a", savedLog, true)
            assertEquals(140.0, dao.getCurrentWeight(expected.id))
            dao.deleteOwnedSpool("a", measured)
            val deleted = dao.pendingInventoryChanges("a").last { it.entityType == "spool" && it.operation == "delete" }
            assertEquals(measured.weightVerification, Json.parseToJsonElement(deleted.payload).jsonObject.getValue("weight_verification").jsonPrimitive.content)
        }
    }

    @Test fun manualEditsAndPoolClarificationNeverInventConsumptionOrConfirmLegacyIdentity() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); dao.insertSpool(spool())
            var stored = dao.getOwnedSpools("a").first().single()
            assertTrue(dao.recordOwnedWeightVerification("a", stored, RollKind.POOLED, null))
            stored = dao.ownedSpool("a", stored.id)!!
            assertEquals(1000.0, stored.currentWeight)
            assertTrue(dao.getOwnedUsage("a", stored.id).first().isEmpty())
            assertTrue(dao.updateOwnedSpoolFromDraft("a", stored.copy(currentWeight = 1500.0), stored))
            stored = dao.ownedSpool("a", stored.id)!!
            val record = decodeWeightVerification(stored.weightVerification)!!
            assertEquals(RollKind.POOLED, record.kind)
            assertEquals(WeightReason.CORRECTION, record.measurement!!.reason)
            assertFalse(record.readyForMatch)
            val before = stored.weightVerification
            assertTrue(dao.updateOwnedSpoolFromDraft("a", stored.copy(note = "Unrelated note"), stored))
            assertEquals(before, dao.ownedSpool("a", stored.id)!!.weightVerification)
        }
    }

    @Test fun verifiedDryingTracksLaterUsageAndNetConfirmationInvalidatesTheComparison() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); dao.insertSpool(spool())
            val first = dao.getOwnedSpools("a").first().single()
            assertTrue(dao.insertOwnedLogAndDeductWeight("a", log(first.id)))
            val expected = dao.ownedSpool("a", first.id)!!
            val dried = WeightMeasurement(WeightSource.SCALE_CUSTOM, WeightReason.DRIED, 1234,
                expected.currentWeight, 800.0, 940.0, 140.0)
            assertTrue(dao.recordOwnedWeightVerification("a", expected, RollKind.SINGLE, dried))
            var stored = dao.ownedSpool("a", first.id)!!
            assertEquals(800.0, stored.dryBaselineWeight)
            assertEquals(140.0, stored.dryBaselineTareGrams)
            assertEquals(1234L, stored.lastDriedAt)
            assertTrue(dao.getOwnedUsage("a", first.id).first().single().stockCovered)
            assertTrue(dao.insertOwnedLogAndDeductWeight("a", log(first.id)))
            stored = dao.ownedSpool("a", first.id)!!
            assertEquals(700.0, stored.currentWeight)
            assertEquals(700.0, stored.dryBaselineWeight)
            assertEquals(dried, decodeWeightVerification(stored.weightVerification)!!.measurement)
            val net = WeightMeasurement(WeightSource.NET, WeightReason.CONFIRM, 2345, stored.currentWeight, 650.0)
            assertTrue(dao.recordOwnedWeightVerification("a", stored, RollKind.SINGLE, net))
            stored = dao.ownedSpool("a", first.id)!!
            assertEquals(650.0, stored.currentWeight)
            assertEquals(null, stored.dryBaselineWeight)
            assertEquals(null, stored.dryBaselineTareGrams)
            assertEquals(null, stored.lastWeighedTareGrams)
            assertEquals(null, stored.lastDriedAt)
            assertEquals(2, dao.getOwnedUsage("a", first.id).first().size)
            assertTrue(dao.getOwnedUsage("a", first.id).first().all { it.stockCovered && it.pricePerPrint == 2.0 })
        }
    }

}
