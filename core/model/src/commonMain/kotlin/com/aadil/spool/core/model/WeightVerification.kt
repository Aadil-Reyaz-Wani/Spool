package com.aadil.spool.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class RollKind { SINGLE, POOLED, UNCONFIRMED }

@Serializable
enum class WeightSource { NET, SCALE_CUSTOM, SCALE_PRESET }

@Serializable
enum class WeightReason { INITIAL, CONFIRM, CORRECTION, WEIGH, DRIED }

@Serializable
data class WeightMeasurement(
    val source: WeightSource,
    val reason: WeightReason,
    val at: Long,
    val previousGrams: Double?,
    val netGrams: Double,
    val grossGrams: Double? = null,
    val tareGrams: Double? = null,
) {
    fun isValid(): Boolean {
        fun weight(v: Double) = v.isFinite() && v >= 0
        if (at < 0 || !weight(netGrams) || previousGrams?.let { !weight(it) } == true) return false
        if (source == WeightSource.NET) return grossGrams == null && tareGrams == null
        val gross = grossGrams ?: return false
        val tare = tareGrams ?: return false
        return weight(gross) && weight(tare) && gross >= tare &&
            kotlin.math.abs((gross - tare) - netGrams) <= maxOf(1e-9, gross * 1e-12)
    }
}

@Serializable
data class WeightVerification(val kind: RollKind, val measurement: WeightMeasurement? = null) {
    fun encode(): String {
        require(measurement?.isValid() != false)
        return Json.encodeToString(serializer(), this)
    }

    // A dated measurement is evidence, not a guarantee of unrecorded usage or scale accuracy.
    val readyForMatch: Boolean get() = kind == RollKind.SINGLE && measurement != null &&
        measurement.isValid() && measurement.source != WeightSource.SCALE_PRESET
}

fun decodeWeightVerification(value: String?): WeightVerification? {
    if (value == null || value.length > 2048) return null
    return try {
        Json.decodeFromString(WeightVerification.serializer(), value).takeIf { it.measurement?.isValid() != false }
    } catch (_: Exception) { null }
}

fun validWeightVerification(value: String?): Boolean = value == null || decodeWeightVerification(value) != null
