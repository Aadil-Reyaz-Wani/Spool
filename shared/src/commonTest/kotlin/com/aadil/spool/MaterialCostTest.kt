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

    @Test fun decimalBasisHasBoundedValidationAndPreservesRecurringRates() {
        assertEquals(0.1, materialCost("0.3", "3.0", 1.0))
        assertEquals(0.0, materialCost("0", "1000", 50.0))
        assertEquals(true, com.aadil.spool.core.model.validCostBasis(null, null))
        for ((amount, grams) in listOf("1" to null, null to "1", "NaN" to "1", "1" to "0",
            "-1" to "1", "1" to "1e999", "1e-999" to "1", "1".repeat(65) to "1")) {
            assertEquals(false, com.aadil.spool.core.model.validCostBasis(amount, grams))
        }
        assertEquals(false, com.aadil.spool.core.model.hasRecordedPrice(0.0, null))
        assertEquals(true, com.aadil.spool.core.model.hasRecordedPrice(0.0, true))
        assertEquals(false, com.aadil.spool.core.model.hasRecordedPrice(0.0, false))
        assertEquals(true, com.aadil.spool.core.model.hasRecordedPrice(20.0, null))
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
