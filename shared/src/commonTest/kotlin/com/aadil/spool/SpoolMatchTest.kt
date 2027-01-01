package com.aadil.spool

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.aadil.spool.core.model.MatchStockStatus
import com.aadil.spool.core.model.RollKind
import com.aadil.spool.core.model.WeightMeasurement
import com.aadil.spool.core.model.WeightReason
import com.aadil.spool.core.model.WeightSource
import com.aadil.spool.core.model.WeightVerification
import com.aadil.spool.core.model.matchStockBalance
import com.aadil.spool.core.model.parseMatchGrams
import com.aadil.spool.feature.dashboard.FitCheckViewModel
import com.aadil.spool.feature.dashboard.MatchInputError
import com.aadil.spool.feature.dashboard.matchSpools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class SpoolMatchTest {
    private val store = ViewModelStore()
    @BeforeTest fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun cleanup() { store.clear(); Dispatchers.resetMain() }

    private fun roll(id: Int, stock: Double = 150.0, material: String = "PLA", color: String = "Black", at: Long = 123) =
        testSpool().copy(id = id, uuid = "10000000-0000-4000-8000-${id.toString().padStart(12, '0')}",
            material = material, colorName = color, currentWeight = stock, price = 20.0, priceKnown = true, currencyCode = "USD",
            weightVerification = WeightVerification(RollKind.SINGLE,
                WeightMeasurement(WeightSource.NET, WeightReason.CONFIRM, at, null, stock.takeIf { it.isFinite() && it >= 0 } ?: 0.0)).encode())
    private fun vm(repo: FakeSpoolRepository, state: SavedStateHandle = SavedStateHandle()) =
        FitCheckViewModel(repo, state).also { store.put("match-${state.hashCode()}", it) }

    @Test fun reserveBoundariesAreComparedBeforeRounding() {
        assertEquals(MatchStockStatus.FIT, matchStockBalance(150.0, "140", "10")!!.status)
        assertEquals(MatchStockStatus.TIGHT, matchStockBalance(149.9, "140", "10")!!.status)
        assertEquals(MatchStockStatus.SHORT, matchStockBalance(139.9, "140", "10")!!.status)
        assertEquals(MatchStockStatus.TIGHT, matchStockBalance(149.99999999999997, "140", "10")!!.status)
        assertEquals(MatchStockStatus.FIT, matchStockBalance(0.3, "0.2", "0.1")!!.status)
        assertEquals(MatchStockStatus.TIGHT, matchStockBalance(150.0, "140.000000000000000001", "10")!!.status)
        assertEquals(MatchStockStatus.FIT, matchStockBalance(140.0, "140", "0")!!.status)
        assertEquals(0.1, matchStockBalance(139.9, "140", "10")!!.shortageGrams!!.toDouble())
        assertEquals(0.1, matchStockBalance(149.9, "140", "10")!!.reserveGapGrams!!.toDouble())
    }

    @Test fun strictLocalizedInputRejectsMalformedAndUnboundedValues() {
        for (input in listOf("12.5", "12,5", " 12.5 ", ".5", "12.", "00012.500"))
            assertNotNull(parseMatchGrams(input), input)
        assertEquals(parseMatchGrams("12.5"), parseMatchGrams("12,5"))
        for (input in listOf("", " ", "0", "-1", "-0", "NaN", "Infinity", "1e3", "1e309", "12g", "12..5", "1,2.3", "12 5", "1/2", "9".repeat(65))) {
            assertNull(parseMatchGrams(input), input)
        }
        assertEquals(0.0, parseMatchGrams("0", allowZero = true)!!.toDouble())
        assertNull(parseMatchGrams("-0", allowZero = true))
        assertNull(matchStockBalance(Double.NaN, "1", "0"))
        assertNull(matchStockBalance(Double.POSITIVE_INFINITY, "1", "0"))
        assertNull(matchStockBalance(-1.0, "1", "0"))
    }

    @Test fun prdExampleRecommendsSmallestSufficientSurplusAndNeverBillsReserve() {
        val rows = listOf(roll(1, 145.0, color = "White"), roll(2, 125.0, color = "Green"),
            roll(3, 850.0), roll(4, 80.0, color = "Red"))
        val result = matchSpools(rows, "120", "10", "PLA", "")
        assertEquals(listOf(1,3,2,4), result.map { it.spool.id })
        assertEquals(listOf(1), result.filter { it.recommended }.map { it.spool.id })
        assertEquals(listOf(MatchStockStatus.FIT,MatchStockStatus.FIT,MatchStockStatus.TIGHT,MatchStockStatus.SHORT), result.map { it.balance.status })
        assertEquals(listOf(25.0,730.0,5.0,-40.0), result.map { it.excess })
        assertTrue(result.all { it.estimatedCost == 2.4 && it.spool.currencyCode == "USD" })
        assertEquals(2.4, matchSpools(rows, "120", "0", "PLA", "").first().estimatedCost)
    }

    @Test fun materialAndColorAreExactAfterCaseAndWhitespaceNormalization() {
        val rows = listOf(roll(1, material = "  pLa  ", color = "  Dark   Red  "),
            roll(2, material = "PLA+", color = "Dark Red"), roll(3, material = "PETG", color = "Dark Red"),
            roll(4, material = "PLA", color = "Blue"))
        assertEquals(listOf(1), matchSpools(rows, "100", "10", " PLA ", "dark red").map { it.spool.id })
        assertEquals(listOf(1,4).toSet(), matchSpools(rows, "100", "10", "PLA", "").map { it.spool.id }.toSet())
        assertTrue(matchSpools(rows, "100", "10", "PLA", "Green").isEmpty())
        assertEquals(listOf(2), matchSpools(rows, "100", "10", "pla+", "dark red").map { it.spool.id })
        assertTrue(matchSpools(rows, "100", "10", "", "").isEmpty())
    }

    @Test fun neverAddsTwoSmallRollsAndExcludesArchivedEmptyInvalidStock() {
        val rows = listOf(roll(1,80.0), roll(2,80.0), roll(3,1000.0).copy(archivedAt = 123),
            roll(4,0.0), roll(5,-1.0), roll(6,Double.NaN), roll(7,Double.POSITIVE_INFINITY))
        val result = matchSpools(rows, "120", "10", "PLA", "")
        assertEquals(2, result.size)
        assertTrue(result.all { it.balance.status == MatchStockStatus.SHORT && !it.recommended })
    }

    @Test fun uncertainPooledApproximateAndMissingTareNeverQualify() {
        val good = roll(1)
        val approximate = WeightVerification(RollKind.SINGLE, WeightMeasurement(WeightSource.SCALE_PRESET,
            WeightReason.WEIGH,123,null,150.0,290.0,140.0)).encode()
        val rows = listOf(good,roll(2).copy(weightVerification = null),
            roll(3).copy(weightVerification = WeightVerification(RollKind.POOLED).encode()),
            roll(4).copy(weightVerification = approximate),
            roll(5).copy(weightVerification = """{"kind":"SINGLE","measurement":{"source":"SCALE_CUSTOM","reason":"WEIGH","at":123,"previousGrams":null,"netGrams":150,"grossGrams":290}}"""))
        val result = matchSpools(rows,"140","10","PLA","")
        assertEquals(listOf(1), result.filter { it.recommended }.map { it.spool.id })
        assertEquals(setOf(2,3,4,5), result.filter { it.needsVerification }.map { it.spool.id }.toSet())
        assertTrue(result.filter { it.needsVerification }.none { it.fits })
    }

    @Test fun tiesPreferLatestVerificationThenStableIdentityAndLabelsDistinguishIdenticalRolls() {
        val a = roll(1,150.0,at = 100)
        val b = roll(2,150.0,at = 200)
        val c = roll(3,150.0,at = 200)
        val first = matchSpools(listOf(c,a,b),"140","10","PLA","")
        val reordered = matchSpools(listOf(b,c,a),"140","10","PLA","")
        assertEquals(listOf(2,3,1), first.map { it.spool.id })
        assertEquals(first, reordered)
        assertEquals(3,first.map { it.rollLabel }.distinct().size)
        assertEquals(listOf(2),first.filter { it.recommended }.map { it.spool.id })
    }

    @Test fun unknownLegacyZeroAndExplicitFreePricesStayDistinct() {
        val rows = listOf(roll(1).copy(price = 0.0,priceKnown = null), roll(2).copy(price = 0.0,priceKnown = false),
            roll(3).copy(price = 0.0,priceKnown = true), roll(4).copy(currencyCode = null), roll(5).copy(currencyCode = "INR"))
        val result = matchSpools(rows,"120","10","PLA","").associateBy { it.spool.id }
        assertNull(result.getValue(1).estimatedCost); assertNull(result.getValue(2).estimatedCost)
        assertEquals(0.0,result.getValue(3).estimatedCost)
        assertNull(result.getValue(4).spool.currencyCode)
        assertEquals("INR",result.getValue(5).spool.currencyCode)
        assertEquals(2.4,result.getValue(5).estimatedCost)
    }

    @Test fun everyInputEditInvalidatesResultsAndInventoryChangesRecalculateWithoutWrites() = runTest {
        val repo = FakeSpoolRepository(listOf(roll(1))); val vm = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.updateGrams("140");vm.updateMaterial("PLA");vm.check();runCurrent()
        assertEquals(1,vm.uiState.value.results.count { it.recommended })
        repo.spools.value = listOf(roll(1,149.9));runCurrent()
        assertTrue(vm.uiState.value.results.none { it.recommended })
        assertEquals(MatchStockStatus.TIGHT,vm.uiState.value.results.single().balance.status)
        for (edit in listOf<() -> Unit>({ vm.updateGrams("120") },{ vm.updateReserve("0") },
            { vm.updateColor("Black") },{ vm.updateMaterial("PETG") })) {
            edit();runCurrent();assertFalse(vm.uiState.value.checked);assertTrue(vm.uiState.value.results.isEmpty())
            vm.check();runCurrent()
        }
        assertEquals(0,repo.writes);assertTrue(repo.logs.value.isEmpty())
    }

    @Test fun recreationRetainsAllInputAndRecalculatesAgainstLatestStock() = runTest {
        val original = roll(1,150.0);val repo = FakeSpoolRepository(listOf(original));val saved = SavedStateHandle();val first = vm(repo,saved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { first.uiState.collect {} }
        first.initialize(140.0);first.updateMaterial("PLA");first.updateColor("Black");first.updateReserve("10,0");first.check();runCurrent()
        val restored = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        repo.spools.value = listOf(original.copy(currentWeight = 139.9))
        val second = vm(repo,restored)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { second.uiState.collect {} }
        second.initialize(999.0);runCurrent()
        assertEquals("140.0",second.uiState.value.gramsText);assertEquals("10,0",second.uiState.value.reserveText)
        assertEquals("PLA",second.uiState.value.material);assertEquals("Black",second.uiState.value.color)
        assertEquals(MatchStockStatus.SHORT,second.uiState.value.results.single().balance.status)
        assertTrue(second.uiState.value.results.none { it.recommended });assertEquals(0,repo.writes)
    }

    @Test fun invalidInputsGiveSpecificErrorsAndNeverExposeStaleResults() = runTest {
        val repo = FakeSpoolRepository(listOf(roll(1)));val vm = vm(repo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.check();runCurrent();assertEquals(MatchInputError.GRAMS,vm.uiState.value.error)
        vm.updateGrams("120");vm.updateReserve("bad");vm.check();runCurrent()
        assertEquals(MatchInputError.RESERVE,vm.uiState.value.error)
        vm.updateReserve("0");vm.check();runCurrent();assertEquals(MatchInputError.MATERIAL,vm.uiState.value.error)
        vm.updateMaterial("PLA");vm.updateColor("Green");vm.check();runCurrent()
        assertNull(vm.uiState.value.error);assertTrue(vm.uiState.value.results.isEmpty())
        assertEquals("Green",vm.uiState.value.color) // Never relax an unavailable colour silently.
        assertEquals(0,repo.writes)
    }
}
