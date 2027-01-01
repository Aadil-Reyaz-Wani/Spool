package com.aadil.spool.feature.entry

import com.aadil.spool.core.model.toParseLocalizedInt
import com.aadil.spool.data.entity.Filament
import kotlinx.serialization.Serializable

@Serializable
data class SpoolEntryUiState(
    val id: Int = 0,
    val brand: String = "",
    val material: String = "",
    val totalWeight: String = "",
    val colorName: String = "",
    val colorHex: Long = 0xFF000000,
    val currentWeight: String = "",
    val tempNozzle: String = "",
    val tempBed: String = "",
    val note: String = "",
    val price: String = "",
    val addedWeight: String = "",
    val addedPrice: String = "",
    val currencyCode: String? = null,
    val recordedWeightVerification: String? = null,
    val scaleMeasurement: com.aadil.spool.core.model.WeightMeasurement? = null,
    val addedCurrencyCode: String? = null
)

fun SpoolEntryUiState.toFilament(existing: Filament? = null): Filament {
    require(id == 0 || existing?.id == id) { "Editing a spool requires its stored entity" }
    val base = existing ?: Filament(
        brand = brand,
        material = material,
        colorName = colorName,
        colorHex = colorHex,
        note = note,
    )
    return base.copy(
        id = id,
        brand = brand,
        material = material,
        totalWeight = totalWeight.entryNumber() ?: 0.0,
        currentWeight = if (currentWeight.isBlank() && existing == null) {
            totalWeight.entryNumber() ?: 0.0
        } else currentWeight.entryNumber() ?: 0.0,
        colorHex = colorHex,
        colorName = colorName,
        tempNozzle = tempNozzle.toParseLocalizedInt() ?: 0,
        tempBed = tempBed.toParseLocalizedInt() ?: 0,
        note = note,
        price = price.entryNumber() ?: 0.0,
        priceKnown = if (existing != null && price == existing.toSpoolEntryUiState().price) existing.priceKnown else price.isNotBlank(),
        currencyCode = currencyCode,
        weightVerification = scaleMeasurement?.takeIf { it.isValid() && it.netGrams == (currentWeight.entryNumber() ?: totalWeight.entryNumber()) }?.let {
            com.aadil.spool.core.model.WeightVerification(
                if (existing == null) com.aadil.spool.core.model.RollKind.SINGLE else
                    com.aadil.spool.core.model.decodeWeightVerification(existing.weightVerification)?.kind
                        ?: com.aadil.spool.core.model.RollKind.UNCONFIRMED, it).encode()
        } ?: existing?.weightVerification ?: if (existing == null) {
            com.aadil.spool.core.model.WeightVerification(com.aadil.spool.core.model.RollKind.SINGLE,
                com.aadil.spool.core.model.WeightMeasurement(com.aadil.spool.core.model.WeightSource.NET,
                    com.aadil.spool.core.model.WeightReason.INITIAL, com.aadil.spool.core.model.currentTimeMillis(), null,
                    if (currentWeight.isBlank()) totalWeight.entryNumber() ?: 0.0 else currentWeight.entryNumber() ?: 0.0)).encode()
        } else null,
    )
}

fun Filament.toSpoolEntryUiState(): SpoolEntryUiState {
    return SpoolEntryUiState(
        id = id,
        brand = brand,
        material = material,
        totalWeight = totalWeight.toString(),
        currentWeight = currentWeight.toString(),
        recordedWeightVerification = weightVerification,
        colorHex = colorHex,
        colorName = colorName,
        tempNozzle = tempNozzle.toString(),
        tempBed = tempBed.toString(),
        note = note,
        price = if (com.aadil.spool.core.model.hasRecordedPrice(price, priceKnown)) price.toString() else "",
        currencyCode = currencyCode
    )
}
