package com.aadil.spool.core.model

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PrintRollSnapshot(
    val brand: String, val material: String, val color: String,
    val stock: Double, val totalWeight: Double, val price: Double,
    val priceKnown: Boolean?, val currency: String?, val verification: String?,
) {
    fun encode(): String = Json.encodeToString(this)
}

fun decodePrintRollSnapshot(value: String): PrintRollSnapshot? =
    runCatching { Json.decodeFromString<PrintRollSnapshot>(value) }.getOrNull()

fun comparePrintGrams(left: String, right: String): Int =
    BigDecimal.parseString(left).compareTo(BigDecimal.parseString(right))

/** Holds belong to this installation. They do not change the measured stock. */
fun availablePrintGrams(stock: Double, holds: List<String>): String? {
    if (!stock.isFinite() || stock < 0) return null
    var available = BigDecimal.parseString(stock.toString())
    for (hold in holds) available -= BigDecimal.parseString(parseMatchGrams(hold) ?: return null)
    return maxOf(BigDecimal.ZERO, available).toStringExpanded()
}
