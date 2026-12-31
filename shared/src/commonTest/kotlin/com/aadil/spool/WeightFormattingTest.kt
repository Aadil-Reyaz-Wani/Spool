package com.aadil.spool

import com.aadil.spool.utils.formatToInternationalStandard
import kotlin.test.Test
import kotlin.test.assertEquals

class WeightFormattingTest {
    @Test fun initialDetailsLoadingRetainsItsZeroPercentageDisplay() {
        assertEquals("0.0", (0.0 / 0.0).formatToInternationalStandard())
        assertEquals("0.0", Double.NaN.formatToInternationalStandard(2))
    }

    @Test fun fractionalHistoryEditsDoNotLoseAnotherDisplayedTenth() {
        assertEquals("0.8", (2.3 - 1.5).formatToInternationalStandard())
        assertEquals("949.5", 949.5.formatToInternationalStandard())
        assertEquals("1000.0", 1000.0.formatToInternationalStandard())
        assertEquals("1.3", 1.26.formatToInternationalStandard())
        assertEquals("1.24", 1.239.formatToInternationalStandard(2))
        assertEquals("2.0", 1.9.formatToInternationalStandard(0))
    }
}
