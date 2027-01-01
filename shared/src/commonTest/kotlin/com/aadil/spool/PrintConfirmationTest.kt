package com.aadil.spool

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.aadil.spool.core.model.*
import com.aadil.spool.data.entity.*
import com.aadil.spool.feature.dashboard.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class PrintConfirmationTest {
    private val store = ViewModelStore()
    private var key = 0
    @BeforeTest fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun cleanup() { store.clear(); Dispatchers.resetMain() }
    private fun roll(id: Int = 1, stock: Double = 165.0) = testSpool().copy(id = id,
        uuid = "00000000-0000-4000-8000-${id.toString().padStart(12,'0')}", ownerId = "a",
        currentWeight = stock, price = 20.0, priceKnown = true, currencyCode = "USD",
        weightVerification = WeightVerification(RollKind.SINGLE,
            WeightMeasurement(WeightSource.NET,WeightReason.CONFIRM,1,null,stock)).encode())
    private fun vm(repo: FakeSpoolRepository, saved: SavedStateHandle = SavedStateHandle()) =
        FitCheckViewModel(repo,saved).also { store.put("vm-${key++}",it) }
    private fun attempt(roll: Filament, id: String = "attempt", grams: String = "120", state: String = PrintAttempt.TRACKING) =
        PrintAttempt(id,roll.ownerId,roll.id,roll.uuid,"Black PLA print",grams,"10",checkNotNull(roll.printSnapshot()),state,1,2)

    @Test fun useRollCarriesCheckedValuesAndSingleFlightPreventsDoubleTapWrites() = runTest {
        val spool = roll(); val repo = FakeSpoolRepository(listOf(spool)); val vm = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.updateMaterial("PLA");vm.updateGrams("120");vm.check();runCurrent()
        val result = vm.uiState.value.results.single()
        repo.saveGate = CompletableDeferred()
        vm.useRoll(result,"Black PLA print");vm.useRoll(result,"Duplicate");runCurrent()
        assertTrue(vm.uiState.value.printBusy)
        vm.updateGrams("15");runCurrent()
        repo.saveGate!!.complete(Unit);runCurrent()
        val draft = repo.attempts.value.single()
        assertEquals("120",draft.grams);assertEquals("10",draft.reserve)
        assertEquals(spool.uuid,draft.spoolUuid);assertEquals("a",draft.ownerId)
        assertEquals("USD",draft.snapshot()!!.currency);assertEquals(20.0,draft.snapshot()!!.price)
        assertEquals(1,repo.writes);assertEquals(listOf(spool),repo.spools.value);assertTrue(repo.logs.value.isEmpty())
        assertEquals(PrintAttempt.DRAFT,vm.uiState.value.attempts.single().state)
    }

    @Test fun savedTitleAndActiveAttemptSurviveNewViewModelsWithoutRecheckingAJob() = runTest {
        val spool = roll();val repo = FakeSpoolRepository(listOf(spool));repo.attempts.value = listOf(attempt(spool,state = PrintAttempt.DRAFT))
        val saved = SavedStateHandle();val vm = vm(repo,saved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent();vm.updatePrintTitle("attempt","  My bracket  ");runCurrent()
        val restored = vm(repo,saved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { restored.uiState.collect {} }
        runCurrent();assertEquals("  My bracket  ",restored.uiState.value.attemptTitles["attempt"])
        restored.savePrintTitle("attempt");runCurrent()
        assertEquals("My bracket",repo.attempts.value.single().title)
        assertEquals("My bracket",restored.uiState.value.attemptTitles["attempt"])
        restored.startPrint("attempt",false);runCurrent()
        val reopened = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reopened.uiState.collect {} }
        runCurrent();assertFalse(reopened.uiState.value.checked)
        assertEquals(PrintAttempt.TRACKING,reopened.uiState.value.attempts.single().state)
        assertEquals("165",reopened.uiState.value.attemptReviews.getValue("attempt").available)
        assertEquals("45",reopened.uiState.value.attemptReviews.getValue("attempt").balance!!.remainingGrams)
        assertEquals(listOf(spool),repo.spools.value);assertTrue(repo.logs.value.isEmpty())
    }

    @Test fun matchingSubtractsOnlyOwnedActiveHoldsAndSortsByAvailableRatherThanPhysicalStock() {
        val a = roll();val b = roll(2,60.0)
        val hold = attempt(a)
        val others = listOf(hold.copy(id = "other-account",ownerId = "b",grams = "999"),
            hold.copy(id = "draft",state = PrintAttempt.DRAFT,grams = "999"),
            hold.copy(id = "cancelled",state = PrintAttempt.CANCELLED,grams = "999"))
        val result = matchSpools(listOf(a,b),"40","0","PLA","",others + hold)
        assertEquals(listOf(1,2),result.map { it.spool.id })
        assertEquals(listOf("45","60"),result.map { it.availableGrams })
        assertTrue(result.first().recommended)
        val short = matchSpools(listOf(a),"50","0","PLA","",listOf(hold)).single()
        assertEquals(MatchStockStatus.SHORT,short.balance.status);assertEquals("5",short.balance.shortageGrams)
        val decimal = availablePrintGrams(0.3,listOf("0.2"))!!
        assertEquals(MatchStockStatus.FIT,matchStockBalance(decimal,"0.1","0")!!.status)
    }

    @Test fun reviewExcludesOwnHoldButDetectsCompetingHoldsChangedRollsAndMissingInventory() {
        val spool = roll();val active = attempt(spool)
        assertFalse(reviewPrintAttempt(active,listOf(spool),listOf(active)).changed)
        val draft = attempt(spool,id = "draft",grams = "40",state = PrintAttempt.DRAFT)
        val checked = reviewPrintAttempt(draft,listOf(spool),listOf(active,draft))
        assertEquals("45",checked.available);assertEquals(MatchStockStatus.TIGHT,checked.balance!!.status)
        for (changed in listOf(spool.copy(price = 30.0),spool.copy(currencyCode = "INR"),spool.copy(currentWeight = 164.0),
            spool.copy(archivedAt = 1),spool.copy(weightVerification = null),spool.copy(uuid = "different"))) {
            assertTrue(reviewPrintAttempt(draft,listOf(changed),listOf(draft)).changed)
        }
        assertTrue(reviewPrintAttempt(active,emptyList(),listOf(active)).changed)
        assertTrue(reviewPrintAttempt(active,listOf(spool.copy(currentWeight = 100.0)),listOf(active)).changed)
    }

    @Test fun writeFailureAndStaleSelectionRetainInventoryAndShowActionError() = runTest {
        val spool = roll();val repo = FakeSpoolRepository(listOf(spool));val vm = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.updateMaterial("PLA");vm.updateGrams("120");vm.check();runCurrent()
        val result = vm.uiState.value.results.single()
        repo.failSaving = true;vm.useRoll(result,"Print");runCurrent()
        assertEquals(PrintActionError.STORAGE,vm.uiState.value.printError)
        assertFalse(vm.uiState.value.printBusy);assertTrue(vm.uiState.value.attempts.isEmpty())
        vm.updateGrams("15");runCurrent();repo.failSaving = false
        vm.useRoll(result,"Stale result");runCurrent();assertTrue(repo.attempts.value.isEmpty())
        assertEquals(0,repo.writes);assertEquals(listOf(spool),repo.spools.value)
    }
    @Test fun completionDefaultsEstimateButFailureRequiresExplicitActualAndStateSurvivesRotation() = runTest {
        val spool = roll();val repo = FakeSpoolRepository(listOf(spool));repo.attempts.value = listOf(attempt(spool))
        val saved = SavedStateHandle();val vm = vm(repo,saved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent();vm.beginPrintOutcome("attempt",false);runCurrent()
        assertEquals("120",vm.uiState.value.outcomeDraft!!.grams);assertTrue(vm.uiState.value.outcomeDraft!!.valid)
        vm.updateActualGrams("130,5");runCurrent()
        val restored = vm(repo,saved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { restored.uiState.collect {} }
        runCurrent();assertEquals("130,5",restored.uiState.value.outcomeDraft!!.grams)
        restored.beginPrintOutcome("attempt",true);runCurrent()
        assertEquals("",restored.uiState.value.outcomeDraft!!.grams);assertFalse(restored.uiState.value.outcomeDraft!!.valid)
        restored.savePrintOutcome();runCurrent();assertEquals(0,repo.outcomeCalls)
        restored.updateActualGrams("0");runCurrent();assertTrue(restored.uiState.value.outcomeDraft!!.valid)
        restored.savePrintOutcome();runCurrent()
        assertNull(restored.uiState.value.outcomeDraft);assertEquals(PrintAttempt.FAILED,repo.attempts.value.single().state)
    }

    @Test fun outcomeFailureKeepsInputsAndHoldAndRapidSaveOnlyCallsRepositoryOnce() = runTest {
        val spool = roll();val repo = FakeSpoolRepository(listOf(spool));repo.attempts.value = listOf(attempt(spool))
        val vm = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent();vm.beginPrintOutcome("attempt",false);vm.updateActualGrams("15");runCurrent()
        repo.rejectOutcome = true;vm.savePrintOutcome();runCurrent()
        assertEquals("15",vm.uiState.value.outcomeDraft!!.grams);assertEquals(PrintActionError.CHANGED,vm.uiState.value.printError)
        repo.rejectOutcome = false;repo.failSaving = true;vm.savePrintOutcome();runCurrent()
        assertEquals("15",vm.uiState.value.outcomeDraft!!.grams);assertEquals(PrintActionError.STORAGE,vm.uiState.value.printError)
        repo.failSaving = false;repo.saveGate = CompletableDeferred()
        val before = repo.outcomeCalls
        vm.savePrintOutcome();vm.savePrintOutcome();runCurrent()
        assertEquals(before + 1,repo.outcomeCalls);assertTrue(vm.uiState.value.printBusy)
        vm.dismissPrintOutcome();runCurrent();assertNotNull(vm.uiState.value.outcomeDraft)
        repo.saveGate!!.complete(Unit);runCurrent()
        assertNull(vm.uiState.value.outcomeDraft);assertTrue(repo.attempts.value.single().isFinished)
        assertFalse(vm.uiState.value.printBusy)
    }

    @Test fun invalidActualsNeverReachRepositoryAndFinishedAttemptsCannotReopenOutcomeEditor() = runTest {
        val spool = roll();val repo = FakeSpoolRepository(listOf(spool));repo.attempts.value = listOf(attempt(spool))
        val vm = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent();vm.beginPrintOutcome("attempt",false);runCurrent()
        for (input in listOf("0","-1","12..5","NaN","1e3")) {
            vm.updateActualGrams(input);runCurrent();vm.savePrintOutcome();runCurrent()
        }
        assertEquals(0,repo.outcomeCalls)
        vm.updateActualGrams("100");runCurrent();vm.savePrintOutcome();runCurrent()
        vm.beginPrintOutcome("attempt",true);runCurrent();assertNull(vm.uiState.value.outcomeDraft)
        assertEquals(1,repo.outcomeCalls)
    }

    @Test fun receiptNavigationTracksDeletionRestorationAndArchivingWithoutChangingReceipt() = runTest {
        val spool = roll(); val receipt = attempt(spool, state = PrintAttempt.COMPLETED)
        val repo = FakeSpoolRepository(listOf(spool)); repo.attempts.value = listOf(receipt)
        val vm = vm(repo); val opened = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        assertEquals(mapOf(receipt.id to spool.id), vm.uiState.value.receiptRollIds)
        vm.openReceiptRoll(receipt.id, opened::add); runCurrent()
        assertEquals(listOf(spool.id), opened)
        repo.spools.value = listOf(spool.copy(archivedAt = 1)); runCurrent()
        vm.openReceiptRoll(receipt.id, opened::add); runCurrent()
        assertEquals(listOf(spool.id, spool.id), opened)
        repo.spools.value = emptyList(); runCurrent()
        assertTrue(vm.uiState.value.receiptRollIds.isEmpty())
        vm.openReceiptRoll(receipt.id, opened::add); runCurrent()
        assertEquals(2, opened.size)
        repo.spools.value = listOf(spool.copy(id = 99)); runCurrent()
        vm.openReceiptRoll(receipt.id, opened::add); runCurrent()
        assertEquals(99, opened.last())
        assertEquals(listOf(receipt), repo.attempts.value)
        assertEquals(0, repo.writes)
    }

    @Test fun receiptNavigationRejectsReusedIdsOtherOwnersAndStaleInventoryAtTap() = runTest {
        val spool = roll(); val receipt = attempt(spool, state = PrintAttempt.FAILED)
        val repo = FakeSpoolRepository(listOf(spool)); repo.attempts.value = listOf(receipt)
        val vm = vm(repo); val opened = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        // Change the source without waiting for combined UI state to update.
        repo.spools.value = emptyList()
        vm.openReceiptRoll(receipt.id, opened::add); runCurrent()
        assertTrue(opened.isEmpty())
        for (replacement in listOf(spool.copy(uuid = "another-roll"), spool.copy(ownerId = "b"))) {
            repo.spools.value = listOf(replacement); runCurrent()
            assertTrue(vm.uiState.value.receiptRollIds.isEmpty())
            vm.openReceiptRoll(receipt.id, opened::add); runCurrent()
        }
        assertTrue(opened.isEmpty())
        assertEquals(listOf(receipt), repo.attempts.value)
    }

}
