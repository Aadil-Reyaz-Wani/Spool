package com.aadil.spool.utils

import kotlin.math.abs
import kotlin.math.roundToLong

fun Double.formatAsCurrency(currencyCode: String): String {
    val symbol = when (currencyCode.uppercase()) {
        "USD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        "JPY" -> "¥"
        "INR" -> "₹"
        "CAD" -> "$"
        "AUD" -> "$"
        else -> "$currencyCode "
    }
    val cents = if (isNaN()) 0L else (this * 100.0).roundToLong()
    val sign = if (cents < 0) "-" else ""
    val integerPart = abs(cents / 100)
    val fracStr = abs(cents % 100).toString().padStart(2, '0')
    return "$symbol$sign$integerPart.$fracStr"
}

fun Double.formatToInternationalStandard(maxDecimals: Int = 1): String {
    val factor = when (maxDecimals) {
        0 -> 1.0
        1 -> 10.0
        2 -> 100.0
        else -> 10.0
    }
    val scaled = this * factor
    val rounded = (if (scaled.isNaN()) 0L else scaled.roundToLong()) / factor
    return rounded.toString()
}

fun String.toParseLocalizedDouble(): Double? {
    if (this.isBlank()) return null
    return this.replace(",", ".").toDoubleOrNull()
}

fun String.toParseLocalizedInt(): Int? {
    if (this.isBlank()) return null
    return this.replace(",", "").toIntOrNull()
}

fun String.toParseCurrencyToDouble(): Double? {
    if (this.isBlank()) return null
    val clean = this.filter { it.isDigit() || it == '.' || it == '-' }
    return clean.toDoubleOrNull() ?: this.toParseLocalizedDouble()
}
