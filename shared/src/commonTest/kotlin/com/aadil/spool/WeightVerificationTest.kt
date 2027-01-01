package com.aadil.spool

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.aadil.spool.core.model.*
import com.aadil.spool.feature.details.SpoolDetailsViewModel
import com.aadil.spool.feature.dashboard.FitCheckViewModel
import kotlinx.coroutines.launch
import com.aadil.spool.feature.entry.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class WeightVerificationTest {
    private val store = ViewModelStore()
    @BeforeTest fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun cleanup() { store.clear(); Dispatchers.resetMain() }
    private fun vm(repo: FakeSpoolRepository, state: SavedStateHandle = SavedStateHandle()) =
        SpoolDetailsViewModel(repo, state).also { store.put("details-${state.hashCode()}", it) }
    private fun measurement(source: WeightSource = WeightSource.NET) = WeightMeasurement(source,
        WeightReason.CONFIRM, 123, 200.0, 140.0,
        if (source == WeightSource.NET) null else 280.0, if (source == WeightSource.NET) null else 140.0)

    @Test fun oldUnknownAndCombinedInventoryNeverBecomeVerifiedFromTheirSizeOrAge() {
        assertNull(decodeWeightVerification(null))
        assertFalse(WeightVerification(RollKind.SINGLE).readyForMatch)
        assertFalse(WeightVerification(RollKind.POOLED, measurement()).readyForMatch)
        assertFalse(WeightVerification(RollKind.UNCONFIRMED, measurement()).readyForMatch)
        assertFalse(WeightVerification(RollKind.SINGLE, measurement(WeightSource.SCALE_PRESET)).readyForMatch)
        assertTrue(WeightVerification(RollKind.SINGLE, measurement()).readyForMatch)
        assertTrue(WeightVerification(RollKind.SINGLE, measurement(WeightSource.SCALE_CUSTOM)).readyForMatch)
        val old = WeightVerification(RollKind.SINGLE, measurement().copy(at = 0))
        assertEquals(old, decodeWeightVerification(old.encode()))
        assertTrue(old.readyForMatch) // Time alone does not invalidate a measurement.
    }

    @Test fun rejectMalformedNonfiniteNegativeOrInconsistentMeasurementEvidence() {
        assertTrue(validWeightVerification(null))
        for (bad in listOf("", "{}", "null", "[]", "{\"kind\":\"SINGLE\",\"unexpected\":true}", "x".repeat(2049)))
            assertFalse(validWeightVerification(bad), bad.take(40))
        for (bad in listOf(measurement().copy(netGrams = Double.NaN), measurement().copy(previousGrams = -1.0),
            measurement().copy(at = -1), measurement().copy(tareGrams = 0.0),
            measurement(WeightSource.SCALE_CUSTOM).copy(grossGrams = 100.0),
            measurement(WeightSource.SCALE_CUSTOM).copy(netGrams = 280.0))) {
            assertFalse(bad.isValid())
            assertFails { WeightVerification(RollKind.SINGLE, bad).encode() }
        }
        assertTrue(measurement().copy(netGrams = 0.0).isValid())
    }

    @Test fun explicitNetConfirmationRetainsDraftAfterRecreationAndDoesNotCreatePrints() = runTest {
        val original = testSpool()
        val repo = FakeSpoolRepository(listOf(original)); val handle = SavedStateHandle()
        val first = vm(repo, handle); first.beginWeightCheck(original); first.weightDialogMode("net")
        first.updateWeightInput("12,5")
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        val second = vm(repo, restored)
        assertEquals("net", second.weightDialog.value); assertEquals("12,5", second.weightInput.value)
        second.confirmNetWeight(); advanceUntilIdle()
        val result = repo.spools.value.single()
        assertEquals(12.5, result.currentWeight)
        val record = decodeWeightVerification(result.weightVerification)!!
        assertEquals(original.currentWeight, record.measurement!!.previousGrams)
        assertEquals(WeightReason.CONFIRM, record.measurement!!.reason)
        assertTrue(record.readyForMatch); assertTrue(repo.logs.value.isEmpty())
        assertEquals(original.price, result.price); assertEquals(original.uuid, result.uuid)
        assertEquals("", second.weightDialog.value)
    }

    @Test fun concurrentStockChangeOrAccountSwitchDoesNotOverwriteInventory() = runTest {
        for (switchAccount in listOf(false, true)) {
            val original = testSpool(); val repo = FakeSpoolRepository(listOf(original)); val vm = vm(repo)
            vm.beginWeightCheck(original); vm.updateWeightInput("10")
            repo.spools.value = if (switchAccount) emptyList() else listOf(original.copy(currentWeight = 900.0))
            vm.confirmNetWeight(); advanceUntilIdle()
            assertTrue(vm.weightError.value); assertEquals(0, repo.writes)
        }
    }

    @Test fun clarifyingCombinedStockAndFailedSavesPreserveWeightAndHistory() = runTest {
        val original = testSpool(); val repo = FakeSpoolRepository(listOf(original)); val vm = vm(repo)
        vm.beginWeightCheck(original); vm.clarifyRoll(RollKind.POOLED); advanceUntilIdle()
        val marked = repo.spools.value.single()
        assertEquals(original, marked.copy(weightVerification = original.weightVerification))
        assertEquals(RollKind.POOLED, decodeWeightVerification(marked.weightVerification)!!.kind)
        vm.beginWeightCheck(marked); vm.updateWeightInput("100"); repo.failSaving = true
        vm.confirmNetWeight(); advanceUntilIdle()
        assertTrue(vm.weightError.value); assertEquals(marked, repo.spools.value.single())
        assertTrue(repo.logs.value.isEmpty())
    }

    @Test fun fitCheckSeparatesUnconfirmedPooledAndApproximateRollsFromConfirmedCandidates() = runTest {
        val verified = WeightVerification(RollKind.SINGLE, measurement()).encode()
        val rows = listOf(testSpool().copy(id = 1, currentWeight = 150.0, weightVerification = verified),
            testSpool().copy(id = 2, currentWeight = 1000.0),
            testSpool().copy(id = 3, currentWeight = 1000.0, weightVerification = WeightVerification(RollKind.POOLED, measurement()).encode()),
            testSpool().copy(id = 4, currentWeight = 1000.0, weightVerification = WeightVerification(RollKind.SINGLE, measurement(WeightSource.SCALE_PRESET)).encode()),
            testSpool().copy(id = 5, currentWeight = 0.0, weightVerification = verified),
            testSpool().copy(id = 6, archivedAt = 123, weightVerification = verified))
        val repo = FakeSpoolRepository(rows); val vm = FitCheckViewModel(repo, SavedStateHandle())
        store.put("fit", vm)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.updateMaterial("PLA"); vm.updateGrams("140"); vm.check(); runCurrent()
        assertEquals(listOf(1), vm.uiState.value.results.filter { it.fits }.map { it.spool.id })
        assertEquals(setOf(2,3,4), vm.uiState.value.results.filter { it.needsVerification }.map { it.spool.id }.toSet())
        assertEquals(4, vm.uiState.value.results.size)
        repo.spools.value = rows.map { if (it.id == 1) it.copy(currentWeight = 139.9) else it }
        runCurrent(); assertTrue(vm.uiState.value.results.none { it.fits })
    }

    @Test fun duplicateTapsWaitForOneSaveAndOpeningAnotherRollClearsTheDraft() = runTest {
        val original = testSpool(); val repo = FakeSpoolRepository(listOf(original)); val vm = vm(repo)
        repo.saveGate = kotlinx.coroutines.CompletableDeferred()
        vm.beginWeightCheck(original); vm.updateWeightInput("100")
        vm.confirmNetWeight(); vm.confirmNetWeight(); runCurrent()
        assertTrue(vm.weightBusy.value); assertEquals(0, repo.writes)
        repo.saveGate!!.complete(Unit); advanceUntilIdle()
        assertEquals(1, repo.writes); assertEquals(100.0, repo.spools.value.single().currentWeight)
        vm.beginWeightCheck(repo.spools.value.single()); vm.updateWeightInput("42")
        vm.loadSpool(original.id + 1)
        assertEquals("", vm.weightInput.value); assertEquals("", vm.weightDialog.value)
    }

    @Test fun initialScaleEvidenceSurvivesEntryDraftAndManualTypingClearsScaleClaim() = runTest {
        val repo = FakeSpoolRepository(); val handle = SavedStateHandle()
        val vm = SpoolEntryViewModel(repo, handle).also { store.put("entry", it) }
        vm.update { copy(brand = "Test", material = "PLA", totalWeight = "1000", colorName = "Black") }
        vm.applyScaleMeasurement(140.0, 140.0, true)
        val row = vm.spoolEntryUiState.value.toFilament()
        assertEquals(WeightSource.SCALE_PRESET, decodeWeightVerification(row.weightVerification)!!.measurement!!.source)
        assertFalse(decodeWeightVerification(row.weightVerification)!!.readyForMatch)
        vm.update { copy(currentWeight = "130") }
        val manual = decodeWeightVerification(vm.spoolEntryUiState.value.toFilament().weightVerification)!!
        assertEquals(WeightSource.NET, manual.measurement!!.source)
        assertEquals(130.0, manual.measurement!!.netGrams)
    }
}
