package com.aadil.spool.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.aadil.spool.core.model.*
import com.aadil.spool.data.entity.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.test.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)
class PrintOutcomeTest {
    private fun open(path: String) = getSpoolDatabase(Room.databaseBuilder<SpoolDatabase>(name = path,
        factory = { SpoolDatabaseConstructor.initialize() }))
    private suspend fun fixture(block: suspend (SpoolDatabase, String, Filament) -> Unit) {
        val path = NSTemporaryDirectory() + "spool-outcome-${Uuid.random()}.db"
        val db = open(path)
        try {
            val spool = Filament(brand = "Test",material = "PLA",colorName = "Black",colorHex = 0,
                totalWeight = 1000.0,currentWeight = 165.0,price = 20.0,priceKnown = true,currencyCode = "USD",
                ownerId = "a",note = "",dryBaselineWeight = 165.0,dryBaselineTareGrams = 140.0,lastDriedAt = 1,
                weightVerification = WeightVerification(RollKind.SINGLE,
                    WeightMeasurement(WeightSource.NET,WeightReason.CONFIRM,1,null,165.0)).encode())
            val dao = db.spoolDao();dao.insertSpool(spool)
            val stored = dao.getOwnedSpools("a").first().single()
            assertTrue(dao.createPrintDraft("a","attempt",stored,"120","10","My print",10))
            assertTrue(dao.startPrintTracking("a","attempt","My print",false,20))
            block(db,path,stored)
        } finally {
            db.close();listOf("","-wal","-shm").forEach { NSFileManager.defaultManager.removeItemAtPath(path + it,null) }
        }
    }

    @Test fun completionReleasesHoldAndRecordsOneUsageAtSavedRateAndCurrency() = runBlocking {
        fixture { db,_,spool ->
            val dao = db.spoolDao();val receipt = assertNotNull(dao.finishPrintAttempt("a","attempt",false,"120",30))
            assertEquals(PrintAttempt.COMPLETED,receipt.state);assertEquals("120",receipt.actualGrams)
            assertEquals(2.4,receipt.actualCost);assertEquals(30L,receipt.finishedAt)
            val log = dao.getSpoolUsage(spool.id).first().single()
            assertEquals(receipt.usageUuid,log.uuid);assertEquals(120.0,log.gramsUsed);assertEquals(2.4,log.pricePerPrint)
            assertFalse(log.isFailure);assertFalse(log.stockCovered)
            assertEquals("20.0",log.costBasisAmount);assertEquals("1000.0",log.costBasisGrams);assertEquals("USD",log.currencyCode)
            assertEquals(45.0,dao.ownedSpool("a",spool.id)!!.currentWeight)
            assertEquals(45.0,dao.ownedSpool("a",spool.id)!!.dryBaselineWeight)
            assertTrue(dao.printHolds("a",spool.uuid).isEmpty());assertTrue(dao.openPrintAttempts("a").first().isEmpty())
            assertEquals(listOf(receipt),dao.visiblePrintAttempts("a").first())
        }
    }

    @Test fun failedPartialUsageAndZeroFailureAreDistinctAndRetryStartsFresh() = runBlocking {
        for (used in listOf("15","0")) fixture { db,_,spool ->
            val dao = db.spoolDao();val before = dao.pendingInventoryChanges("a")
            val receipt = assertNotNull(dao.finishPrintAttempt("a","attempt",true,used,30))
            assertEquals(PrintAttempt.FAILED,receipt.state);assertEquals(used,receipt.actualGrams)
            assertEquals(if (used == "15") 0.3 else 0.0,receipt.actualCost)
            assertEquals(if (used == "15") 150.0 else 165.0,dao.getCurrentWeight(spool.id))
            val logs = dao.getSpoolUsage(spool.id).first()
            if (used == "0") {
                assertTrue(logs.isEmpty());assertNull(receipt.usageUuid);assertEquals(before,dao.pendingInventoryChanges("a"))
            } else { assertTrue(logs.single().isFailure);assertEquals(15.0,logs.single().gramsUsed) }
            assertFalse(dao.startPrintTracking("a","attempt","Wrong retry",true,40))
            val current = dao.ownedSpool("a",spool.id)!!
            assertTrue(dao.createPrintDraft("a","retry",current,"120","10","Retry",40))
            assertTrue(dao.startPrintTracking("a","retry","Retry",false,41))
            assertEquals(listOf("120"),dao.printHolds("a",spool.uuid))
        }
    }

    @Test fun duplicateConcurrentAndRestartedCompletionReturnOriginalReceiptWithoutNewQueueEntries() = runBlocking {
        fixture { db,path,spool ->
            val dao = db.spoolDao()
            val results = coroutineScope {
                listOf(async { dao.finishPrintAttempt("a","attempt",false,"120",30) },
                    async { dao.finishPrintAttempt("a","attempt",true,"15",31) }).map { it.await() }
            }
            assertNotNull(results.first());assertEquals(results.first(),results.last())
            assertEquals(1,dao.getSpoolUsage(spool.id).first().size)
            val after = dao.pendingInventoryChanges("a")
            val batch = db.inventorySyncDao().prepareSpool("a",spool.uuid)
            assertEquals(batch,db.inventorySyncDao().prepareSpool("a",spool.uuid))
            assertEquals(results.first(),dao.finishPrintAttempt("a","attempt",false,"999",100))
            assertEquals(after,dao.pendingInventoryChanges("a"))
            db.close();val reopened = open(path)
            try {
                assertEquals(results.first(),reopened.spoolDao().finishPrintAttempt("a","attempt",true,"0",200))
                assertEquals(after,reopened.spoolDao().pendingInventoryChanges("a"))
                assertEquals(batch,reopened.inventorySyncDao().prepareSpool("a",spool.uuid))
                assertEquals(1,reopened.spoolDao().getSpoolUsage(spool.id).first().size)
            } finally { reopened.close() }
        }
    }

    @Test fun invalidUsageCannotConsumeOtherHoldsAndEstimateMayBeEdited() = runBlocking {
        fixture { db,_,spool ->
            val dao = db.spoolDao()
            for (input in listOf("0","-1","NaN","Infinity","1..2","166","1e2")) {
                assertNull(dao.finishPrintAttempt("a","attempt",false,input,30),input)
                assertEquals(PrintAttempt.TRACKING,dao.printAttempt("a","attempt")!!.state)
            }
            assertTrue(dao.createPrintDraft("a","other",spool,"30","10","Other",25))
            assertTrue(dao.startPrintTracking("a","other","Other",false,26))
            assertNull(dao.finishPrintAttempt("a","attempt",false,"136",30))
            val receipt = assertNotNull(dao.finishPrintAttempt("a","attempt",false,"130,5",30))
            assertEquals("130.5",receipt.actualGrams);assertEquals(2.61,receipt.actualCost)
            assertEquals(34.5,dao.getCurrentWeight(spool.id));assertEquals(listOf("30"),dao.printHolds("a",spool.uuid))
        }
    }

    @Test fun purchaseChangesDoNotRelabelFrozenRateOrCurrencyAndHistoryEditsCannotReplayReceipt() = runBlocking {
        fixture { db,_,spool ->
            val dao = db.spoolDao();dao.updateSpool(spool.copy(price = 50.0,totalWeight = 500.0,currencyCode = "INR"))
            val receipt = assertNotNull(dao.finishPrintAttempt("a","attempt",false,"120",30))
            val log = dao.getSpoolUsage(spool.id).first().single()
            assertEquals(2.4,log.pricePerPrint);assertEquals("USD",log.currencyCode)
            assertTrue(dao.updateOwnedLog("a",log.copy(gramsUsed = 100.0,pricePerPrint = 2.0),true))
            assertEquals(65.0,dao.getCurrentWeight(spool.id))
            assertEquals(receipt,dao.finishPrintAttempt("a","attempt",false,"120",40))
            dao.deleteOwnedLog("a",log,true)
            assertEquals(165.0,dao.getCurrentWeight(spool.id));assertTrue(dao.getSpoolUsage(spool.id).first().isEmpty())
            assertEquals(receipt,dao.finishPrintAttempt("a","attempt",false,"120",50))
            assertTrue(dao.getSpoolUsage(spool.id).first().isEmpty())
        }
    }

    @Test fun unknownAndExplicitFreePricesStayDifferentInReceiptsAndSyncedUsage() = runBlocking {
        for (known in listOf(false,true)) fixture { db,_,spool ->
            val dao = db.spoolDao();dao.cancelPrintAttempt("a","attempt",true)
            dao.updateSpool(spool.copy(price = 0.0,priceKnown = known,currencyCode = null))
            val current = dao.ownedSpool("a",spool.id)!!
            assertTrue(dao.createPrintDraft("a","fresh",current,"120","10","Print",25))
            assertTrue(dao.startPrintTracking("a","fresh","Print",false,26))
            val receipt = assertNotNull(dao.finishPrintAttempt("a","fresh",false,"120",30))
            assertEquals(if (known) 0.0 else null,receipt.actualCost)
            val log = dao.getSpoolUsage(spool.id).first().single()
            assertEquals(known,log.priceKnown);assertNull(log.currencyCode)
            assertEquals(if (known) "0.0" else null,log.costBasisAmount)
        }
    }

    @Test fun missingArchivedUnverifiedOrReweighedRollCannotDeductAndCrossOwnerCannotFinish() = runBlocking {
        for (change in listOf("delete","archive","verification","checkpoint","material","owner")) fixture { db,_,spool ->
            val dao = db.spoolDao()
            assertNull(dao.finishPrintAttempt("b","attempt",false,"120",30))
            if (change == "delete") dao.deleteSpool(spool) else dao.updateSpool(when (change) {
                "archive" -> spool.copy(archivedAt = 2)
                "verification" -> spool.copy(weightVerification = null)
                "material" -> spool.copy(material = "PETG")
                "owner" -> spool.copy(ownerId = "b")
                else -> spool.copy(weightVerification = WeightVerification(RollKind.SINGLE,
                    WeightMeasurement(WeightSource.NET,WeightReason.CONFIRM,25,165.0,45.0)).encode(),currentWeight = 45.0)
            })
            val before = dao.pendingInventoryChanges("a")
            assertNull(dao.finishPrintAttempt("a","attempt",false,"120",30),change)
            assertEquals(PrintAttempt.TRACKING,dao.printAttempt("a","attempt")!!.state)
            assertEquals(before,dao.pendingInventoryChanges("a"));assertTrue(dao.getSpoolUsage(spool.id).first().isEmpty())
        }
    }

    @Test fun logStockAndReceiptRollBackTogetherIfAnyWriteFails() = runBlocking {
        for (table in listOf("usage_log","filaments","print_attempts")) fixture { db,path,spool ->
            val dao = db.spoolDao();val before = dao.pendingInventoryChanges("a")
            val event = if (table == "usage_log") "INSERT" else "UPDATE"
            BundledSQLiteDriver().open(path).use { it.execSQL("CREATE TRIGGER fail_outcome BEFORE $event ON $table BEGIN SELECT RAISE(ABORT,'test'); END") }
            assertFails { dao.finishPrintAttempt("a","attempt",false,"120",30) }
            assertEquals(165.0,dao.getCurrentWeight(spool.id));assertTrue(dao.getSpoolUsage(spool.id).first().isEmpty())
            assertEquals(PrintAttempt.TRACKING,dao.printAttempt("a","attempt")!!.state)
            assertEquals(listOf("120"),dao.printHolds("a",spool.uuid));assertEquals(before,dao.pendingInventoryChanges("a"))
        }
    }

    @Test fun cancelledAndUnstartedAttemptsCannotFinishAndReceiptListIsBoundedWithoutLosingIds() = runBlocking {
        fixture { db,_,spool ->
            val dao = db.spoolDao();dao.cancelPrintAttempt("a","attempt",true)
            assertNull(dao.finishPrintAttempt("a","attempt",false,"120",30))
            assertTrue(dao.createPrintDraft("a","draft",spool,"120","10","Draft",25))
            assertNull(dao.finishPrintAttempt("a","draft",false,"120",30))
            for (i in 1..25) {
                assertTrue(dao.createPrintDraft("a","zero-$i",spool,"1","0","Zero",100L+i))
                assertTrue(dao.startPrintTracking("a","zero-$i","Zero",false,200L+i))
                assertNotNull(dao.finishPrintAttempt("a","zero-$i",true,"0",300L+i))
            }
            val visible = dao.visiblePrintAttempts("a").first()
            assertEquals(1,visible.count { it.state == PrintAttempt.DRAFT });assertEquals(20,visible.count { it.isFinished })
            assertNotNull(dao.printAttempt("a","zero-1"));assertTrue(dao.visiblePrintAttempts("b").first().isEmpty())
        }
    }
}
