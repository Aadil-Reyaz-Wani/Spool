package com.aadil.spool.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aadil.spool.core.model.PrintRollSnapshot
import com.aadil.spool.core.model.decodePrintRollSnapshot

/** Local-only drafts and reservations. Retain an attempt if its spool is deleted remotely. */
@Entity(tableName = "print_attempts", indices = [Index(value = ["ownerId", "state", "spoolUuid"])])
data class PrintAttempt(
    @PrimaryKey val id: String,
    val ownerId: String,
    val spoolId: Int,
    val spoolUuid: String,
    val title: String,
    val grams: String,
    val reserve: String,
    val spoolSnapshot: String,
    val state: String = DRAFT,
    val createdAt: Long,
    val startedAt: Long? = null,
    val actualGrams: String? = null,
    val actualCost: Double? = null,
    val finishedAt: Long? = null,
    val usageUuid: String? = null,
) {
    val isFinished: Boolean get() = state == COMPLETED || state == FAILED
    fun snapshot(): PrintRollSnapshot? = decodePrintRollSnapshot(spoolSnapshot)
    companion object {
        const val DRAFT = "DRAFT"
        const val TRACKING = "TRACKING"
        const val CANCELLED = "CANCELLED"
        const val COMPLETED = "COMPLETED"
        const val FAILED = "FAILED"
    }
}

fun Filament.printSnapshot(): String? {
    if (!currentWeight.isFinite() || currentWeight < 0 || !totalWeight.isFinite() || totalWeight <= 0 ||
        !price.isFinite() || price < 0) return null
    return PrintRollSnapshot(brand, material, colorName, currentWeight, totalWeight,
        price, priceKnown, currencyCode, weightVerification).encode()
}
