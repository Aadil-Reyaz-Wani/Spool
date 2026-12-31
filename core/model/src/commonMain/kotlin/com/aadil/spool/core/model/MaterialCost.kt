package com.aadil.spool.core.model

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.decimal.DecimalMode
import com.ionspin.kotlin.bignum.decimal.RoundingMode

/** Decimal calculation; convert only at the existing Double storage/display boundary. */
fun materialCost(amount: Double, basisGrams: Double, usedGrams: Double): Double? {
    if (!amount.isFinite() || amount < 0 || !basisGrams.isFinite() || basisGrams <= 0 ||
        !usedGrams.isFinite() || usedGrams < 0) return null
    // Multiply before dividing so a recurring per-gram rate is not rounded prematurely.
    val product = BigDecimal.parseString(amount.toString()) * BigDecimal.parseString(usedGrams.toString())
    val cost = product.divide(BigDecimal.parseString(basisGrams.toString()),
        DecimalMode(decimalPrecision = 34, roundingMode = RoundingMode.ROUND_HALF_TO_EVEN))
    return cost.toString().toDoubleOrNull()?.takeIf {
        it.isFinite() && (it != 0.0 || amount == 0.0 || usedGrams == 0.0)
    }
}
