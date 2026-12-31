package com.aadil.spool.core.model

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.decimal.DecimalMode
import com.ionspin.kotlin.bignum.decimal.RoundingMode

/** Decimal calculation; convert only at the existing Double storage/display boundary. */
fun materialCost(amount: Double, basisGrams: Double, usedGrams: Double): Double? {
    if (!amount.isFinite() || amount < 0 || !basisGrams.isFinite() || basisGrams <= 0 ||
        !usedGrams.isFinite() || usedGrams < 0) return null
    return materialCost(amount.toString(), basisGrams.toString(), usedGrams)
}

fun hasRecordedPrice(amount: Double, known: Boolean?): Boolean = known ?: (amount > 0.0)

fun validPriceState(amount: Double, known: Boolean?): Boolean =
    amount.isFinite() && amount >= 0 && (known != false || amount == 0.0)

private val basisNumber = Regex("[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]{1,3})?")

/** Bound parser work for cloud/recovery inputs before arbitrary-precision arithmetic. */
fun validCostBasis(amount: String?, grams: String?): Boolean {
    if (amount == null || grams == null) return amount == null && grams == null
    fun number(text: String) = text.length <= 64 && basisNumber.matches(text) &&
        text.toDoubleOrNull()?.let { it.isFinite() && it >= 0 &&
            (it > 0 || BigDecimal.parseString(text).isZero()) } == true
    return number(amount) && number(grams) && grams.toDouble() > 0
}

fun materialCost(amount: String, basisGrams: String, usedGrams: Double): Double? {
    if (!validCostBasis(amount, basisGrams) || !usedGrams.isFinite() || usedGrams < 0) return null
    // Multiply before dividing so a recurring per-gram rate is not rounded prematurely.
    val product = BigDecimal.parseString(amount) * BigDecimal.parseString(usedGrams.toString())
    val cost = product.divide(BigDecimal.parseString(basisGrams),
        DecimalMode(decimalPrecision = 34, roundingMode = RoundingMode.ROUND_HALF_TO_EVEN))
    return cost.toString().toDoubleOrNull()?.takeIf {
        it.isFinite() && (it != 0.0 || BigDecimal.parseString(amount).isZero() || usedGrams == 0.0)
    }
}
