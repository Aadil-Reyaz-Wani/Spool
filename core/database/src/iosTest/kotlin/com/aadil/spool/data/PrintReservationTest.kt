package com.aadil.spool.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.aadil.spool.core.model.*
import com.aadil.spool.data.dao.SpoolDao
import com.aadil.spool.data.entity.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.test.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)
class PrintReservationTest {
    private fun open(path: String) = getSpoolDatabase(Room.databaseBuilder<SpoolDatabase>(name = path,
        factory = { SpoolDatabaseConstructor.initialize() }))
    private suspend fun fixture(block: suspend (SpoolDatabase, String) -> Unit) {
        val path = NSTemporaryDirectory() + "spool-reservation-${Uuid.random()}.db"
        val db = open(path)
        try { block(db, path) } finally {
            db.close()
            listOf("", "-wal", "-shm").forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        }
    }
    private suspend fun seed(dao: SpoolDao, stock: Double = 165.0, owner: String = "a"): Filament {
        dao.insertSpool(Filament(brand = "Test", material = "PLA", colorName = "Black", colorHex = 0,
            totalWeight = 1000.0, currentWeight = stock, price = 20.0, priceKnown = true, currencyCode = "USD",
            ownerId = owner, note = "", weightVerification = WeightVerification(RollKind.SINGLE,
                WeightMeasurement(WeightSource.NET, WeightReason.CONFIRM, 1, null, stock)).encode()))
        return dao.getOwnedSpools(owner).first().first()
    }
    private suspend fun draft(dao: SpoolDao, spool: Filament, id: String = "attempt", grams: String = "120", reserve: String = "10") =
        dao.createPrintDraft(spool.ownerId, id, spool, grams, reserve, "Black PLA print", 10)

    @Test fun draftAndStartDoNotDeductStockOrQueueCloudWritesAndDuplicateStartHasOneHold() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao); val pending = dao.pendingInventoryChanges("a")
            assertTrue(draft(dao, spool)); assertTrue(draft(dao, spool))
            assertTrue(dao.printHolds("a", spool.uuid).isEmpty())
            assertTrue(dao.startPrintTracking("a", "attempt", "My print", false, 20))
            assertTrue(dao.startPrintTracking("a", "attempt", "Retry", false, 30))
            assertEquals(listOf("120"), dao.printHolds("a", spool.uuid))
            assertEquals("45", availablePrintGrams(165.0, dao.printHolds("a", spool.uuid)))
            assertEquals(spool, dao.ownedSpool("a", spool.id))
            assertTrue(dao.getSpoolUsage(spool.id).first().isEmpty())
            assertEquals(pending, dao.pendingInventoryChanges("a"))
            val attempt = dao.printAttempt("a", "attempt")!!
            assertEquals("My print", attempt.title); assertEquals(20L, attempt.startedAt)
            assertEquals(20.0, attempt.snapshot()!!.price); assertEquals("USD", attempt.snapshot()!!.currency)
        }
    }

    @Test fun newSelectionIdWithIdenticalInputsDoesNotDuplicateAnOpenDraft() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao)
            assertTrue(draft(dao,spool,"one")); assertTrue(draft(dao,spool,"double-tap"))
            assertEquals(listOf("one"),dao.openPrintAttempts("a").first().map { it.id })
            assertTrue(dao.startPrintTracking("a","one","First",false,20))
            assertTrue(draft(dao,spool,"next-job",grams = "30"))
            assertTrue(dao.startPrintTracking("a","next-job","Second",false,21))
            assertEquals(listOf("120","30").sorted(),dao.printHolds("a",spool.uuid).sorted())
            assertEquals("15",availablePrintGrams(165.0,dao.printHolds("a",spool.uuid)))
        }
    }

    @Test fun competingDraftsAndConcurrentStartsCannotOverReserve() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao)
            assertTrue(draft(dao, spool, "one")); assertTrue(draft(dao, spool, "two", grams = "121"))
            val results = coroutineScope {
                listOf(async { dao.startPrintTracking("a", "one", "One", false, 20) },
                    async { dao.startPrintTracking("a", "two", "Two", false, 20) }).map { it.await() }
            }
            assertEquals(1, results.count { it }); assertEquals(1, dao.printHolds("a", spool.uuid).size)
            assertEquals(2, dao.openPrintAttempts("a").first().size)
            assertEquals(165.0, dao.getCurrentWeight(spool.id))
        }
    }

    @Test fun tightNeedsExplicitAcknowledgementAndShortCannotBeForced() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao, 125.0)
            assertTrue(draft(dao, spool)); assertFalse(dao.startPrintTracking("a", "attempt", "Print", false, 20))
            assertTrue(dao.startPrintTracking("a", "attempt", "Print", true, 20))
            assertFalse(draft(dao, spool, "short"))
            assertEquals(listOf("120"), dao.printHolds("a", spool.uuid))
        }
    }

    @Test fun staleIdentityWeightPriceCurrencyOrVerificationRetainsDraftAndRejectsStart() = runBlocking {
        for (change in listOf("weight", "price", "currency", "archive", "identity", "verification", "delete")) fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao); assertTrue(draft(dao, spool))
            if (change == "delete") dao.deleteSpool(spool) else dao.updateSpool(when (change) {
                "weight" -> spool.copy(currentWeight = 164.0)
                "price" -> spool.copy(price = 25.0)
                "currency" -> spool.copy(currencyCode = "INR")
                "archive" -> spool.copy(archivedAt = 20)
                "identity" -> spool.copy(uuid = Uuid.random().toString())
                else -> spool.copy(weightVerification = null)
            })
            assertFalse(dao.startPrintTracking("a", "attempt", "Print", true, 20), change)
            assertEquals(PrintAttempt.DRAFT, dao.printAttempt("a", "attempt")!!.state)
            assertTrue(dao.printHolds("a", spool.uuid).isEmpty())
        }
    }

    @Test fun cancellationRequiresUnusedConfirmationAndIsIdempotentWithoutUsage() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao); assertTrue(draft(dao, spool))
            assertTrue(dao.startPrintTracking("a", "attempt", "Print", false, 20))
            assertFalse(dao.cancelPrintAttempt("a", "attempt", false))
            assertTrue(dao.cancelPrintAttempt("a", "attempt", true)); assertTrue(dao.cancelPrintAttempt("a", "attempt", true))
            assertFalse(dao.startPrintTracking("a", "attempt", "Print", false, 30))
            assertTrue(dao.openPrintAttempts("a").first().isEmpty()); assertTrue(dao.printHolds("a", spool.uuid).isEmpty())
            assertEquals(spool, dao.ownedSpool("a", spool.id)); assertTrue(dao.getSpoolUsage(spool.id).first().isEmpty())
        }
    }

    @Test fun manualLoggingAndHistoryIncreasesRespectHoldsButFreeStockStillWorks() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao)
            fun log(grams: Double) = UsageLog(spoolId = spool.id, title = "Manual", gramsUsed = grams,
                timestamp = 1, isFailure = false, pricePerPrint = materialCost(20.0,1000.0,grams)!!,
                currencyCode = "USD", priceKnown = true, costBasisAmount = "20.0", costBasisGrams = "1000.0")
            assertTrue(draft(dao, spool)); assertTrue(dao.startPrintTracking("a", "attempt", "Print", false, 20))
            assertFalse(dao.insertOwnedLogAndDeductWeight("a", log(46.0)))
            assertTrue(dao.insertOwnedLogAndDeductWeight("a", log(40.0)))
            val old = dao.getSpoolUsage(spool.id).first().single()
            assertFalse(dao.editLogAndRestoreCurrentWeight(old.copy(gramsUsed = 46.0, pricePerPrint = 0.92)))
            assertTrue(dao.editLogAndRestoreCurrentWeight(old.copy(gramsUsed = 45.0, pricePerPrint = 0.9)))
            assertEquals(120.0, dao.getCurrentWeight(spool.id))
            assertEquals(listOf("120"), dao.printHolds("a", spool.uuid))
        }
    }

    @Test fun holdsUseDecimalArithmeticAndOtherOwnerCannotReadRenameStartOrCancel() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao,0.3)
            assertTrue(draft(dao,spool,grams = "0,2",reserve = "0.1"))
            assertFalse(dao.createPrintDraft("b", "wrong", spool, "0.2", "0.1", "Print", 10))
            assertNull(dao.printAttempt("b", "attempt")); assertTrue(dao.openPrintAttempts("b").first().isEmpty())
            assertEquals(0, dao.renamePrintDraft("b", "attempt", "Wrong"))
            assertFalse(dao.startPrintTracking("b", "attempt", "Wrong",true,20)); assertFalse(dao.cancelPrintAttempt("b","attempt",true))
            assertTrue(dao.startPrintTracking("a", "attempt", "Print",false,20))
            assertEquals("0.1",availablePrintGrams(0.3,dao.printHolds("a",spool.uuid)))
        }
    }

    @Test fun failedTransactionCannotCreateAHalfStartedHold() = runBlocking {
        fixture { db, path ->
            val dao = db.spoolDao(); val spool = seed(dao); assertTrue(draft(dao,spool))
            BundledSQLiteDriver().open(path).use { it.execSQL("CREATE TRIGGER fail_start BEFORE UPDATE ON print_attempts BEGIN SELECT RAISE(ABORT,'test'); END") }
            assertFails { dao.startPrintTracking("a","attempt","Print",false,20) }
            assertEquals(PrintAttempt.DRAFT,dao.printAttempt("a","attempt")!!.state)
            assertTrue(dao.printHolds("a",spool.uuid).isEmpty()); assertEquals(spool,dao.ownedSpool("a",spool.id))
        }
    }

    @Test fun reopenGuestImportAndAccountPurgeKeepOwnershipAndDurability() = runBlocking {
        fixture { db, path ->
            val dao = db.spoolDao(); val guest = seed(dao,owner = ""); assertTrue(draft(dao,guest))
            assertEquals(1,dao.renamePrintDraft("","attempt","Saved draft title"))
            dao.importGuestInventory("a")
            assertTrue(dao.openPrintAttempts("").first().isEmpty()); assertEquals("a",dao.printAttempt("a","attempt")!!.ownerId)
            assertTrue(dao.startPrintTracking("a","attempt","Saved draft title",false,20))
            db.close()
            val reopened = open(path)
            try {
                val stored = reopened.spoolDao().printAttempt("a","attempt")!!
                assertEquals(PrintAttempt.TRACKING,stored.state); assertEquals("Saved draft title",stored.title)
                assertEquals(listOf("120"),reopened.spoolDao().printHolds("a",guest.uuid))
                reopened.inventorySyncDao().purgeDeletedAccount("b")
                assertNotNull(reopened.spoolDao().printAttempt("a","attempt"))
                reopened.inventorySyncDao().purgeDeletedAccount("a")
                assertNull(reopened.spoolDao().printAttempt("a","attempt"))
            } finally { reopened.close() }
        }
    }

    @Test fun invalidInputsUnverifiedAndArchivedStockCannotCreateDrafts() = runBlocking {
        fixture { db, _ ->
            val dao = db.spoolDao(); val spool = seed(dao)
            for (grams in listOf("0","-1","NaN","1..2","999")) assertFalse(draft(dao,spool,grams = grams))
            assertFalse(draft(dao,spool,reserve = "-1"))
            assertFalse(dao.createPrintDraft("a","bad",spool,"120","10","",1))
            assertFalse(draft(dao,spool.copy(currentWeight = 1.0)))
            dao.updateSpool(spool.copy(weightVerification = null))
            assertFalse(draft(dao,dao.ownedSpool("a",spool.id)!!))
            dao.updateSpool(spool.copy(archivedAt = 1))
            assertFalse(draft(dao,dao.ownedSpool("a",spool.id)!!))
            assertTrue(dao.openPrintAttempts("a").first().isEmpty())
        }
    }
}
