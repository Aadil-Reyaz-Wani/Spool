package com.aadil.spool.feature.dashboard

import com.aadil.spool.core.model.comparePrintGrams
import com.aadil.spool.core.model.availablePrintGrams
import com.aadil.spool.data.entity.PrintAttempt
import com.aadil.spool.data.entity.printSnapshot
import com.aadil.spool.core.model.MatchStockBalance
import com.aadil.spool.core.model.MatchStockStatus
import com.aadil.spool.core.model.decodeWeightVerification
import com.aadil.spool.core.model.hasRecordedPrice
import com.aadil.spool.core.model.matchStockBalance
import com.aadil.spool.core.model.materialCost
import com.aadil.spool.core.model.normalizedMatchLabel
import com.aadil.spool.core.model.parseMatchGrams
import com.aadil.spool.data.entity.Filament

data class FitCheckResult(
    val spool: Filament,
    val balance: MatchStockBalance,
    val needsVerification: Boolean,
    val rollLabel: String,
    val estimatedCost: Double?,
    val recommended: Boolean = false,
    val availableGrams: String = spool.currentWeight.toString(),
) {
    val fits: Boolean get() = !needsVerification && balance.status == MatchStockStatus.FIT
    val excess: Double get() = balance.remainingGrams.toDouble()
}

/** One candidate is one physical roll. Checking never writes stock or history. */
fun matchSpools(spools: List<Filament>, grams: String, reserve: String, material: String, color: String, attempts: List<PrintAttempt> = emptyList()): List<FitCheckResult> {
    val job = parseMatchGrams(grams) ?: return emptyList()
    if (parseMatchGrams(reserve, allowZero = true) == null || material.isBlank()) return emptyList()
    val requestedMaterial = normalizedMatchLabel(material)
    val requestedColor = normalizedMatchLabel(color)
    val identities = spools.map { it.uuid }.distinct().associateWith { it.replace("-", "") }
    val labels = identities.mapValues { (identity, uuid) ->
        // Extend a colliding short UUID instead of giving identical rolls the same label.
        val length = (8..uuid.length).firstOrNull { length ->
            identities.none { (otherIdentity, otherLabel) -> otherIdentity != identity && otherLabel.take(length) == uuid.take(length) }
        } ?: uuid.length
        uuid.take(length)
    }
    val candidates = spools.asSequence()
        .filter { it.archivedAt == null && it.currentWeight.isFinite() && it.currentWeight > 0 }
        .filter { normalizedMatchLabel(it.material) == requestedMaterial }
        .filter { requestedColor.isEmpty() || normalizedMatchLabel(it.colorName) == requestedColor }
        .mapNotNull { spool ->
            val holds = attempts.filter { it.ownerId == spool.ownerId && it.spoolUuid == spool.uuid && it.state == PrintAttempt.TRACKING }.map { it.grams }
            val available = availablePrintGrams(spool.currentWeight, holds) ?: return@mapNotNull null
            val balance = matchStockBalance(available, job, reserve) ?: return@mapNotNull null
            val known = hasRecordedPrice(spool.price, spool.priceKnown)
            FitCheckResult(spool, balance,
                decodeWeightVerification(spool.weightVerification)?.readyForMatch != true,
                labels.getValue(spool.uuid),
                if (known) materialCost(spool.price, spool.totalWeight, job.toDouble()) else null, availableGrams = available)
        }.toList()
    val sorted = candidates.sortedWith(compareBy<FitCheckResult> {
        if (it.needsVerification) 3 else when (it.balance.status) {
            MatchStockStatus.FIT -> 0
            MatchStockStatus.TIGHT -> 1
            MatchStockStatus.SHORT -> 2
        }
    }.thenComparator { left, right ->
        comparePrintGrams(left.availableGrams, right.availableGrams) * if (left.fits) 1 else -1
    }.thenByDescending { decodeWeightVerification(it.spool.weightVerification)?.measurement?.at ?: Long.MIN_VALUE }
        .thenBy { it.spool.uuid }.thenBy { it.spool.id })
    val recommendation = sorted.indexOfFirst { it.fits }
    return sorted.mapIndexed { index, result -> result.copy(recommended = index == recommendation) }
}


data class PrintAttemptReview(val available: String?, val balance: MatchStockBalance?, val changed: Boolean)

fun reviewPrintAttempt(attempt: PrintAttempt, spools: List<Filament>, attempts: List<PrintAttempt>): PrintAttemptReview {
    val spool = spools.find { it.ownerId == attempt.ownerId && it.uuid == attempt.spoolUuid && it.id == attempt.spoolId }
        ?: return PrintAttemptReview(null, null, true)
    val otherHolds = attempts.filter { it.ownerId == attempt.ownerId && it.spoolUuid == attempt.spoolUuid &&
        it.state == PrintAttempt.TRACKING && it.id != attempt.id }.map { it.grams }
    val available = availablePrintGrams(spool.currentWeight, otherHolds)
    val balance = available?.let { matchStockBalance(it, attempt.grams, attempt.reserve) }
    val changed = spool.archivedAt != null || decodeWeightVerification(spool.weightVerification)?.readyForMatch != true ||
        (attempt.state == PrintAttempt.DRAFT && spool.printSnapshot() != attempt.spoolSnapshot) ||
        balance == null || balance.status == MatchStockStatus.SHORT
    return PrintAttemptReview(available, balance, changed)
}
