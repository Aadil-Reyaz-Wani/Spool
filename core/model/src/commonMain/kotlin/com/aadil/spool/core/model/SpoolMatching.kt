package com.aadil.spool.core.model

import com.ionspin.kotlin.bignum.decimal.BigDecimal

private val matchNumber = Regex("(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)")

/** Strict job input: do not turn malformed text, units or scientific notation into a different weight. */
fun parseMatchGrams(text: String, allowZero: Boolean = false): String? {
    val value = text.trim()
    if (value.length !in 1..64 || !matchNumber.matches(value)) return null
    val normalized = value.replace(',', '.').let { if (it.startsWith('.')) "0$it" else it }
        .let { if (it.endsWith('.')) it + "0" else it }
    val number = normalized.toDoubleOrNull() ?: return null
    if (!number.isFinite() || number < 0 || (!allowZero && number == 0.0)) return null
    val decimal = BigDecimal.parseString(normalized)
    if (number == 0.0 && !decimal.isZero()) return null
    return decimal.toStringExpanded()
}

enum class MatchStockStatus { FIT, TIGHT, SHORT }

data class MatchStockBalance(
    val status: MatchStockStatus,
    val remainingGrams: String,
    val shortageGrams: String?,
    val reserveGapGrams: String?,
)

/** Compare exact decimal balances before any UI formatting; the reserve stays on the roll. */
fun matchStockBalance(stockGrams: Double, jobGrams: String, reserveGrams: String): MatchStockBalance? {
    if (!stockGrams.isFinite() || stockGrams < 0) return null
    return matchStockBalance(BigDecimal.parseString(stockGrams.toString()).toStringExpanded(), jobGrams, reserveGrams)
}

fun matchStockBalance(stockGrams: String, jobGrams: String, reserveGrams: String): MatchStockBalance? {
    val stock = BigDecimal.parseString(parseMatchGrams(stockGrams, allowZero = true) ?: return null)
    val job = BigDecimal.parseString(parseMatchGrams(jobGrams) ?: return null)
    val reserve = BigDecimal.parseString(parseMatchGrams(reserveGrams, allowZero = true) ?: return null)
    val balance = stock - job
    val status = when {
        balance < BigDecimal.ZERO -> MatchStockStatus.SHORT
        balance < reserve -> MatchStockStatus.TIGHT
        else -> MatchStockStatus.FIT
    }
    return MatchStockBalance(status, balance.toStringExpanded(),
        if (status == MatchStockStatus.SHORT) balance.abs().toStringExpanded() else null,
        if (status == MatchStockStatus.TIGHT) (reserve - balance).toStringExpanded() else null)
}

fun normalizedMatchLabel(text: String): String = text.trim().replace(Regex("\\s+"), " ").lowercase()
