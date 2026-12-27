package com.aadil.spool

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.aadil.spool.data.entity.UsageLog
import com.aadil.spool.core.data.repository.CurrencyPreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import com.aadil.spool.feature.details.SpoolDetailsViewModel
import com.aadil.spool.feature.entry.SpoolEntryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class CurrencySnapshotTest {
    private val store = ViewModelStore()
    @BeforeTest fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun teardown() { store.clear(); Dispatchers.resetMain() }

    @Test fun newPurchaseReadsPersistedDefaultInsteadOfStartupPlaceholder() = runTest {
        val repo = FakeSpoolRepository()
        val currencies = object : CurrencyPreferencesRepository {
            override val currencyCodeFlow = MutableStateFlow("INR")
            override suspend fun updateCurrencyCode(newCode: String) { currencyCodeFlow.value = newCode }
        }
        val vm = SpoolEntryViewModel(repo, SavedStateHandle(), currencies).also { store.put("entry",it) }
        vm.loadSpool(0,"USD")
        advanceUntilIdle()
        assertEquals("INR",vm.spoolEntryUiState.value.currencyCode)
        currencies.updateCurrencyCode("EUR")
        vm.loadSpool(0,"EUR")
        assertEquals("INR",vm.spoolEntryUiState.value.currencyCode,"An open draft retains its chosen currency")
    }

    @Test fun newPurchaseKeepsChosenCurrencyAfterDraftRestorationAndDefaultChanges() = runTest {
        val repo = FakeSpoolRepository()
        val state = SavedStateHandle()
        val first = SpoolEntryViewModel(repo, state).also { store.put("first", it) }
        first.loadSpool(0, "USD")
        first.update { copy(brand = "Test", material = "PLA", totalWeight = "1000", price = "20") }
        val restored = SavedStateHandle(state.keys().associateWith { state.get<Any?>(it) })
        val next = SpoolEntryViewModel(repo, restored).also { store.put("next", it) }
        next.loadSpool(0, "INR")
        next.saveOrUpdateSpool(0)
        advanceUntilIdle()
        assertEquals("USD", repo.spools.value.single().currencyCode)
        assertEquals(20.0, repo.spools.value.single().price)
    }

    @Test fun editingLegacyNoteDoesNotGuessCurrencyAndRestockHasItsOwnCurrency() = runTest {
        val original = testSpool()
        val repo = FakeSpoolRepository(listOf(original))
        val vm = SpoolEntryViewModel(repo, SavedStateHandle()).also { store.put("entry", it) }
        vm.loadSpool(7, "EUR")
        advanceUntilIdle()
        assertNull(vm.spoolEntryUiState.value.currencyCode)
        vm.update { copy(note = "Updated", addedWeight = "1000", addedPrice = "25") }
        vm.saveOrUpdateSpool(7)
        advanceUntilIdle()
        assertNull(repo.spools.value.first().currencyCode)
        assertEquals(original.copy(note = "Updated"), repo.spools.value.first())
        assertEquals("EUR", repo.spools.value.last().currencyCode)
    }

    @Test fun printEditsRetainRecordedCurrencyAndRateAfterPurchaseCorrection() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(price = 20.0, currencyCode = "USD")))
        val vm = SpoolDetailsViewModel(repo).also { store.put("details", it) }
        vm.quickDeductionUpdateField("100", "Example", false)
        vm.deductCurrentWeight(7, "100")
        advanceUntilIdle()
        val saved = repo.logs.value.single().copy(id = 1)
        repo.logs.value = listOf(saved)
        assertEquals("USD", saved.currencyCode)
        assertEquals(2.0, saved.pricePerPrint)
        repo.spools.value = repo.spools.value.map { it.copy(price = 3000.0, currencyCode = "INR") }
        vm.prepareEditLog(saved)
        vm.quickDeductionUpdateField("50", "Edited", false)
        vm.deductCurrentWeight(7, "50")
        advanceUntilIdle()
        assertEquals("USD", repo.logs.value.single().currencyCode)
        assertEquals(1.0, repo.logs.value.single().pricePerPrint)
        assertEquals(950.0, repo.spools.value.single().currentWeight)
    }

    @Test fun legacyPrintKeepsUnknownCurrencyEvenWhenPurchaseCurrencyIsConfirmed() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(currencyCode = "INR")))
        val legacy = UsageLog(id = 1, spoolId = 7, title = "Legacy", gramsUsed = 100.0,
            timestamp = 1, isFailure = false, pricePerPrint = 2.0)
        repo.logs.value = listOf(legacy)
        val vm = SpoolDetailsViewModel(repo).also { store.put("details", it) }
        vm.prepareEditLog(legacy)
        vm.quickDeductionUpdateField("50", "Legacy", false)
        vm.deductCurrentWeight(7, "50")
        advanceUntilIdle()
        assertNull(repo.logs.value.single().currencyCode)
        assertEquals(1.0, repo.logs.value.single().pricePerPrint)
    }
}
