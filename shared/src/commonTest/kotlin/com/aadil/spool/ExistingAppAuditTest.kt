package com.aadil.spool

import com.aadil.spool.feature.entry.toSpoolEntryUiState
import com.aadil.spool.feature.entry.toFilament
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import com.aadil.spool.core.data.repository.NotificationPreferencesRepository
import com.aadil.spool.core.model.computeRemainingWeight
import com.aadil.spool.core.model.moistureVerdict
import com.aadil.spool.core.model.MoistureLevel
import com.aadil.spool.core.model.preferences.NotificationPrefs
import com.aadil.spool.core.model.preferences.SpoolAlertConfig
import com.aadil.spool.core.model.preferences.safeReorderUrl
import com.aadil.spool.feature.dashboard.FitCheckViewModel
import com.aadil.spool.feature.dashboard.DashboardViewModel
import com.aadil.spool.feature.dashboard.FilterType
import com.aadil.spool.feature.dashboard.SpoolSort
import com.aadil.spool.feature.details.LowStockAlertsViewModel
import com.aadil.spool.feature.details.SpoolDetailsViewModel
import com.aadil.spool.feature.history.PrintHistoryViewModel
import com.aadil.spool.data.entity.UsageLog
import com.aadil.spool.notifications.NotificationPoster
import com.aadil.spool.notifications.LowStockItem
import com.aadil.spool.notifications.runLowStockCheck
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ExistingAppAuditTest {
    private val stores = mutableListOf<ViewModelStore>()
    @BeforeTest fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun cleanup() { stores.forEach { it.clear() }; Dispatchers.resetMain() }
    private fun <T : ViewModel> keep(vm: T): T = vm.also {
        stores += ViewModelStore().also { store -> store.put("test", vm) }
    }
    private fun restore(handle: SavedStateHandle) = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })

    @Test fun combinedFiltersSortAndSavedStateWorkForFiveHundredRolls() = runTest {
        val rows = (0 until 500).map { i -> testSpool().copy(id = i + 1, uuid = "roll-$i",
            brand = if (i % 2 == 0) "Zebra" else "alpha", material = if (i % 3 == 0) "PLA" else "PETG",
            currentWeight = i.toDouble()) }
        val repo = FakeSpoolRepository(rows)
        val saved = SavedStateHandle()
        val vm = keep(DashboardViewModel(repo, saved))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.applyFilter("alpha", FilterType.BRAND)
        vm.applyFilter("PLA", FilterType.MATERIAL)
        vm.sortBy(SpoolSort.BRAND)
        advanceUntilIdle()
        assertEquals(rows.filter { it.brand == "alpha" && it.material == "PLA" }.sortedBy { it.currentWeight }, vm.uiState.value.spools)
        val recreated = keep(DashboardViewModel(repo, restore(saved)))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recreated.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(vm.uiState.value, recreated.uiState.value)
        recreated.applyFilter("", FilterType.ALL)
        advanceUntilIdle()
        assertEquals(500, recreated.uiState.value.spools.size)
        assertEquals("alpha", recreated.uiState.value.spools.first().brand)
        assertEquals(SpoolSort.BRAND, recreated.uiState.value.sort)
        recreated.applyFilter("No such manufacturer", FilterType.BRAND)
        advanceUntilIdle()
        assertTrue(recreated.uiState.value.loaded)
        assertTrue(recreated.uiState.value.spools.isEmpty())
        assertEquals(2, recreated.uiState.value.brands.size)
    }

    @Test fun zeroScaleResultIsAcceptedButInvalidMeasurementsAreNot() {
        assertEquals(0.0, computeRemainingWeight(140.0, 140.0))
        assertEquals(0.0, computeRemainingWeight(0.0, 0.0))
        for ((gross, tare) in listOf(139.9 to 140.0, Double.NaN to 0.0, Double.POSITIVE_INFINITY to 0.0, 400.0 to Double.NaN, 400.0 to -1.0)) {
            assertNull(computeRemainingWeight(gross, tare))
        }
        assertEquals(MoistureLevel.UNKNOWN, moistureVerdict("PLA", 500.0, 405.0, 140.0, 220.0).level)
        assertEquals(MoistureLevel.UNKNOWN, moistureVerdict("PLA", 500.0, 405.0, null, null).level)
    }

    @Test fun editingHistoryUsesItsStoredRateAfterPurchasePriceChanges() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(price = 300.0, currentWeight = 900.0)))
        val log = UsageLog(id = 3, spoolId = 7, title = "Print", gramsUsed = 100.0, pricePerPrint = 20.0, timestamp = 1, isFailure = false)
        repo.logs.value = listOf(log)
        val vm = keep(SpoolDetailsViewModel(repo))
        vm.prepareEditLog(log)
        vm.quickDeductionUpdateField("50,5", "Corrected", false)
        vm.deductCurrentWeight(7, "50,5")
        advanceUntilIdle()
        assertEquals(10.1, repo.logs.value.single().pricePerPrint, 0.000001)
        assertEquals(949.5, repo.spools.value.single().currentWeight)
    }

    @Test fun newPrintAndHistoryCorrectionShareDecimalCalculation() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(price = 0.1, totalWeight = 1.0,
            currentWeight = 1.0, currencyCode = "USD")))
        val vm = keep(SpoolDetailsViewModel(repo))
        vm.quickDeductionUpdateField("0,2", "Decimal print", false)
        vm.deductCurrentWeight(7, "0,2")
        advanceUntilIdle()
        // The fake does not assign Room's auto-generated ID on insertion.
        val saved = repo.logs.value.single().copy(id = 3)
        repo.logs.value = listOf(saved)
        assertEquals(0.02, saved.pricePerPrint)
        assertEquals("USD", saved.currencyCode)
        repo.spools.value = repo.spools.value.map { it.copy(price = 99.0, currencyCode = "INR") }
        vm.prepareEditLog(saved)
        vm.quickDeductionUpdateField("0.3", "Corrected", false)
        vm.deductCurrentWeight(7, "0.3")
        advanceUntilIdle()
        assertEquals(0.03, repo.logs.value.single().pricePerPrint)
        assertEquals("USD", repo.logs.value.single().currencyCode)
    }

    @Test fun newZeroCostPrintKeepsFreeSeparateFromUnknown() = runTest {
        for (state in listOf<Boolean?>(null,false,true)) {
            val repo = FakeSpoolRepository(listOf(testSpool().copy(price=0.0,priceKnown=state)))
            val vm=keep(SpoolDetailsViewModel(repo))
            vm.quickDeductionUpdateField("10","Zero cost",false)
            vm.deductCurrentWeight(7,"10")
            advanceUntilIdle()
            val log=repo.logs.value.single()
            assertEquals(state==true,log.priceKnown)
            assertEquals(if (state==true) "0.0" else null,log.costBasisAmount)
            assertEquals(if (state==true) "1000.0" else null,log.costBasisGrams)
            assertEquals(0.0,log.pricePerPrint)
        }
    }

    @Test fun repeatedEditsAlwaysUseTheSavedOriginalBasis() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(price = 99.0, currencyCode = "INR")))
        val saved = UsageLog(id = 3, spoolId = 7, title = "Original", gramsUsed = 1.0,
            pricePerPrint = 1.0 / 3.0, timestamp = 1, isFailure = false, currencyCode = "USD",
            priceKnown = true, costBasisAmount = "1.0", costBasisGrams = "3.0")
        repo.logs.value = listOf(saved)
        val vm = keep(SpoolDetailsViewModel(repo))
        for (grams in listOf("2", "0.1", "3")) {
            vm.prepareEditLog(repo.logs.value.single())
            vm.quickDeductionUpdateField(grams, "Edited", false)
            vm.deductCurrentWeight(7, grams)
            advanceUntilIdle()
            assertEquals("1.0", repo.logs.value.single().costBasisAmount)
            assertEquals("3.0", repo.logs.value.single().costBasisGrams)
            assertEquals("USD", repo.logs.value.single().currencyCode)
        }
        assertEquals(1.0, repo.logs.value.single().pricePerPrint)
    }

    @Test fun knownPurchaseWithInvalidBasisCannotSaveAFalseFreePrint() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(totalWeight=0.0,price=20.0)))
        val vm = keep(SpoolDetailsViewModel(repo))
        vm.quickDeductionUpdateField("10","Invalid legacy basis",false)
        vm.deductCurrentWeight(7,"10")
        advanceUntilIdle()
        assertTrue(repo.logs.value.isEmpty())
        assertEquals("SAVE_FAILED",vm.isError.value)
    }

    @Test fun blankAndExplicitZeroPurchasePricesRemainDifferentAfterEditing() {
        val fields = testSpool().toSpoolEntryUiState()
        val unknown = fields.copy(price = "").toFilament(testSpool())
        val free = fields.copy(price = "0").toFilament(testSpool())
        assertEquals(false, unknown.priceKnown)
        assertEquals(true, free.priceKnown)
        assertEquals("", unknown.toSpoolEntryUiState().price)
        assertEquals("0.0", free.toSpoolEntryUiState().price)
        assertEquals("", testSpool().copy(price = 0.0).toSpoolEntryUiState().price)
    }

    @Test fun legacyZeroGramHistoryDoesNotTakeTodaysPurchasePrice() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(price = 300.0)))
        val saved = UsageLog(id = 3, spoolId = 7, title = "Legacy", gramsUsed = 0.0,
            pricePerPrint = 2.5, timestamp = 1, isFailure = false)
        repo.logs.value = listOf(saved)
        val vm = keep(SpoolDetailsViewModel(repo))
        vm.prepareEditLog(saved)
        vm.quickDeductionUpdateField("50", "Corrected", false)
        vm.deductCurrentWeight(7, "50")
        advanceUntilIdle()
        assertEquals(2.5, repo.logs.value.single().pricePerPrint)
        assertNull(repo.logs.value.single().currencyCode)
    }

    @Test fun failedHistoryDeletionCanBeRetriedAfterRecreation() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool().copy(currentWeight = 900.0)))
        val log = UsageLog(id = 3, spoolId = 7, title = "Print", gramsUsed = 100.0, timestamp = 1, isFailure = false)
        repo.logs.value = listOf(log)
        repo.failSaving = true
        val saved = SavedStateHandle()
        val vm = keep(PrintHistoryViewModel(repo, saved))
        vm.deletePrintItem(log)
        advanceUntilIdle()
        assertTrue(vm.deletionFailed.value)
        assertEquals(listOf(log), repo.logs.value)
        repo.failSaving = false
        val recreated = keep(PrintHistoryViewModel(repo, restore(saved)))
        recreated.retryDelete()
        advanceUntilIdle()
        assertFalse(recreated.deletionFailed.value)
        assertNull(recreated.pendingDeleteId.value)
        assertTrue(repo.logs.value.isEmpty())
        assertEquals(1000.0, repo.spools.value.single().currentWeight)
        recreated.retryDelete()
        assertEquals(1000.0, repo.spools.value.single().currentWeight)
    }

    @Test fun repeatedPrintConfirmationWhileSavingDeductsOnlyOnce() = runTest {
        val repo = FakeSpoolRepository(listOf(testSpool())).apply { saveGate = CompletableDeferred() }
        val vm = keep(SpoolDetailsViewModel(repo))
        vm.quickDeductionUpdateField("100", "One print", false)
        vm.deductCurrentWeight(7, "100")
        vm.deductCurrentWeight(7, "100")
        repo.saveGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, repo.logs.value.size)
        assertEquals(900.0, repo.spools.value.single().currentWeight)
    }

    @Test fun archiveViewAndFitCheckFollowLiveInventoryAndRestoreSavedMode() = runTest {
        val active=testSpool()
        val retired=active.copy(id=8,uuid="00000000-0000-4000-8000-000000000008",brand="Archived",archivedAt=123)
        val repo=FakeSpoolRepository(listOf(active,retired))
        val state=SavedStateHandle()
        val dashboard=keep(DashboardViewModel(repo,state))
        val fit=keep(FitCheckViewModel(repo,SavedStateHandle()))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { dashboard.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { fit.uiState.collect {} }
        fit.initialize(100.0)
        fit.updateMaterial("PLA")
        fit.check()
        advanceUntilIdle()
        assertEquals(listOf(active),dashboard.uiState.value.spools)
        assertEquals(listOf(active),fit.uiState.value.results.map { it.spool })
        dashboard.showArchived(true)
        advanceUntilIdle()
        assertEquals(listOf(retired),dashboard.uiState.value.spools)
        assertEquals(listOf("Archived"),dashboard.uiState.value.brands)
        val reopened=keep(DashboardViewModel(repo,restore(state)))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reopened.uiState.collect {} }
        advanceUntilIdle()
        assertTrue(reopened.uiState.value.showArchived)
        assertEquals(listOf(retired),reopened.uiState.value.spools)
        repo.spools.value=listOf(active.copy(archivedAt=124),retired)
        advanceUntilIdle()
        assertTrue(fit.uiState.value.results.isEmpty())
        dashboard.showArchived(false)
        advanceUntilIdle()
        assertTrue(dashboard.uiState.value.spools.isEmpty())
    }

    @Test fun archiveFailureCanRetryAndRepeatedTapsWriteOnlyOnce() = runTest {
        val original=testSpool()
        val repo=FakeSpoolRepository(listOf(original)).apply { failSaving=true }
        val vm=keep(SpoolDetailsViewModel(repo))
        vm.setArchived(original,true)
        advanceUntilIdle()
        assertTrue(vm.archiveError.value)
        assertEquals(original,repo.spools.value.single())
        repo.failSaving=false
        repo.saveGate=CompletableDeferred()
        vm.setArchived(original,true)
        vm.setArchived(original,true)
        assertTrue(vm.archiveBusy.value)
        repo.saveGate!!.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.archiveError.value)
        assertFalse(vm.archiveBusy.value)
        assertEquals(1,repo.writes)
        val archived=repo.spools.value.single()
        assertEquals(original.copy(archivedAt=123),archived)
        vm.setArchived(archived,false)
        advanceUntilIdle()
        assertEquals(original,repo.spools.value.single())
    }

    @Test fun newPrintOnAnArchivedRollKeepsDraftAndDoesNotDeductStock() = runTest {
        val archived=testSpool().copy(archivedAt=123)
        val repo=FakeSpoolRepository(listOf(archived))
        val vm=keep(SpoolDetailsViewModel(repo))
        vm.quickDeductionUpdateField("100","Keep draft",false)
        vm.deductCurrentWeight(7,"100")
        advanceUntilIdle()
        assertEquals("ARCHIVED_ROLL",vm.isError.value)
        assertEquals("Keep draft",vm.printObjectUiState.value.printTitle)
        assertEquals(archived,repo.spools.value.single())
        assertTrue(repo.logs.value.isEmpty())
        assertEquals(0,repo.writes)
    }

    @Test fun archivedLowStockNeverPostsOrConsumesNotificationQuota() = runTest {
        val alerts = FakeAlerts()
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val quietMinute = (now.hour * 60 + now.minute + 720) % 1440
        alerts.prefsFlow.value = alerts.prefsFlow.value.copy(quietStartMinutes=quietMinute,quietEndMinutes=quietMinute)
        val poster = object : NotificationPoster {
            override fun post(items: List<LowStockItem>, batched: Boolean, actionLabel: String) = error("Archived roll must not notify")
        }
        runLowStockCheck(FakeSpoolRepository(listOf(testSpool().copy(currentWeight=10.0,archivedAt=123))),alerts,poster)
        assertEquals(0,alerts.prefsFlow.value.todayCount)
        assertEquals(0L,alerts.config.lastNotifiedAt)
        assertFalse(alerts.config.alertedWhileLow)
    }

    @Test fun deniedNotificationsDoNotConsumeQuotaOrCooldown() = runTest {
        val alerts = FakeAlerts()
        val poster = object : NotificationPoster {
            override suspend fun canPost() = false
            override fun post(items: List<LowStockItem>, batched: Boolean, actionLabel: String) = error("Must not post")
        }
        runLowStockCheck(FakeSpoolRepository(listOf(testSpool().copy(currentWeight = 10.0))), alerts, poster)
        assertEquals(0, alerts.prefsFlow.value.todayCount)
        assertEquals(0L, alerts.config.lastNotifiedAt)
        assertFalse(alerts.config.alertedWhileLow)
    }

    @Test fun linksAllowWebDestinationsAndRejectOtherSchemesAndCredentials() {
        assertEquals("https://example.com/filament?q=PLA", safeReorderUrl(" https://example.com/filament?q=PLA "))
        for (url in listOf("javascript:alert(1)", "file:///tmp/a", "intent://example.com", "https://user:pass@example.com", "https://", "https://ex ample.com", "https://example.com\\evil", "https://example.com:99999")) {
            assertNull(safeReorderUrl(url), url)
        }
    }

    @Test fun alertDraftRestoresAndSavePreservesCurrentCooldown() = runTest {
        val repo = FakeAlerts()
        val saved = SavedStateHandle()
        val vm = keep(LowStockAlertsViewModel(repo, saved))
        vm.load(7)
        advanceUntilIdle()
        vm.edit(threshold = "120,5", url = "https://example.com/filament")
        val recreated = keep(LowStockAlertsViewModel(repo, restore(saved)))
        recreated.load(7)
        advanceUntilIdle()
        assertEquals("120,5", recreated.state.value.threshold)
        repo.config = repo.config.copy(lastNotifiedAt = 123, alertedWhileLow = true)
        recreated.save()
        advanceUntilIdle()
        assertEquals(120.5, repo.config.thresholdGrams)
        assertEquals(123L, repo.config.lastNotifiedAt)
        assertTrue(repo.config.alertedWhileLow)
        assertTrue(recreated.state.value.saved)
        recreated.edit(threshold = "NaN")
        recreated.save()
        advanceUntilIdle()
        assertEquals(120.5, repo.config.thresholdGrams)
        recreated.edit(threshold = "100", url = "javascript:alert(1)")
        recreated.save()
        advanceUntilIdle()
        assertEquals("https://example.com/filament", repo.config.reorderUrl)
        recreated.edit(url = "https://example.org")
        repo.failSaving = true
        recreated.save()
        advanceUntilIdle()
        assertTrue(recreated.state.value.error)
        assertEquals("https://example.org", recreated.state.value.reorderUrl)
    }
}

private class FakeAlerts : NotificationPreferencesRepository {
    var config = SpoolAlertConfig(7)
    var failSaving = false
    override val prefsFlow = MutableStateFlow(NotificationPrefs())
    override suspend fun loadPrefs() = prefsFlow.value
    override suspend fun updatePrefs(transform: (NotificationPrefs) -> NotificationPrefs) { prefsFlow.value = transform(prefsFlow.value) }
    override fun spoolConfigs() = MutableStateFlow(mapOf(7 to config))
    override suspend fun loadSpoolConfig(spoolId: Int) = config
    override suspend fun saveSpoolConfig(config: SpoolAlertConfig) { check(!failSaving); this.config = config }
}
