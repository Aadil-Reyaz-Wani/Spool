package com.aadil.spool

import com.aadil.spool.core.model.materialCost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MaterialCostTest {
    @Test fun decimalMultiplicationDoesNotIntroduceBinaryNoise() {
        assertEquals(0.02, materialCost(0.1, 1.0, 0.2))
        assertEquals(2.4, materialCost(20.0, 1000.0, 120.0))
        assertEquals(0.1, materialCost(0.3, 3.0, 1.0))
    }

    @Test fun recurringRateIsNotRoundedBeforeMultiplication() {
        assertEquals(1.0, materialCost(1.0, 3.0, 3.0))
        assertEquals(0.05, materialCost(0.1, 3.0, 1.5))
        assertEquals(1.0 / 3.0, materialCost(1.0, 3.0, 1.0))
    }

    @Test fun noCurrencyRoundingIsAppliedToStoredCost() {
        assertEquals(0.000001, materialCost(0.01, 1000.0, 0.1))
        assertEquals(12345.678, materialCost(123456.78, 1000.0, 100.0))
        assertEquals(0.0, materialCost(0.0, 1000.0, 50.0))
        assertEquals(0.0, materialCost(20.0, 1000.0, 0.0))
    }

    @Test fun invalidOrUnrepresentableCostsAreRejected() {
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1.0)) {
            assertNull(materialCost(invalid, 1000.0, 1.0))
            assertNull(materialCost(20.0, invalid, 1.0))
            assertNull(materialCost(20.0, 1000.0, invalid))
        }
        assertNull(materialCost(20.0, 0.0, 1.0))
        assertNull(materialCost(Double.MAX_VALUE, Double.MIN_VALUE, 1.0))
        assertNull(materialCost(Double.MIN_VALUE, 1.0, Double.MIN_VALUE))
    }
}
