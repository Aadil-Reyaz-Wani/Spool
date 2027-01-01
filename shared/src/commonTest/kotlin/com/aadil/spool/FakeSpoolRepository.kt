package com.aadil.spool

import com.aadil.spool.core.data.repository.SpoolRepository
import com.aadil.spool.data.entity.PrintAttempt
import com.aadil.spool.data.entity.printSnapshot
import com.aadil.spool.data.entity.Filament
import com.aadil.spool.data.entity.UsageLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal class FakeSpoolRepository(initial: List<Filament> = emptyList()) : SpoolRepository {
    val spools = MutableStateFlow(initial)
    val attempts = MutableStateFlow<List<PrintAttempt>>(emptyList())
    val logs = MutableStateFlow<List<UsageLog>>(emptyList())
    var writes = 0
    var rejectOutcome = false
    var outcomeCalls = 0
    var failSaving = false
    var saveGate: CompletableDeferred<Unit>? = null

    private suspend fun beforeWrite() {
        saveGate?.await()
        check(!failSaving) { "Storage unavailable" }
        writes++
    }

    override fun getPrintAttempts() = attempts
    override suspend fun createPrintDraft(id: String, expected: Filament, grams: String, reserve: String, title: String): Boolean {
        if (spools.value.none { it == expected }) return false
        beforeWrite()
        attempts.value += PrintAttempt(id,expected.ownerId,expected.id,expected.uuid,title,grams,reserve,
            checkNotNull(expected.printSnapshot()),createdAt = 1)
        return true
    }
    override suspend fun renamePrintDraft(id: String, title: String): Boolean {
        beforeWrite()
        attempts.value = attempts.value.map { if (it.id == id) it.copy(title = title.trim()) else it }
        return true
    }
    override suspend fun startPrintTracking(id: String, title: String, allowTight: Boolean): Boolean {
        beforeWrite()
        attempts.value = attempts.value.map { if (it.id == id) it.copy(state = PrintAttempt.TRACKING,title = title,startedAt = 2) else it }
        return true
    }
    override suspend fun finishPrintAttempt(id: String, failed: Boolean, actualGrams: String): PrintAttempt? {
        outcomeCalls++
        val attempt = attempts.value.find { it.id == id } ?: return null
        if (attempt.isFinished) return attempt
        if (rejectOutcome) return null
        beforeWrite()
        val snapshot = attempt.snapshot()!!
        val cost = if (com.aadil.spool.core.model.hasRecordedPrice(snapshot.price,snapshot.priceKnown))
            com.aadil.spool.core.model.materialCost(snapshot.price,snapshot.totalWeight,actualGrams.replace(',','.').toDouble()) else null
        val receipt = attempt.copy(state = if (failed) PrintAttempt.FAILED else PrintAttempt.COMPLETED,
            actualGrams = actualGrams, actualCost = cost, finishedAt = 3)
        attempts.value = attempts.value.map { if (it.id == id) receipt else it }
        return receipt
    }
    override suspend fun cancelPrintAttempt(id: String, confirmedUnused: Boolean): Boolean {
        beforeWrite()
        attempts.value = attempts.value.filterNot { it.id == id }
        return true
    }
    override fun getAllSpools() = spools
    override fun getSpool(id: Int) = spools.map { rows -> rows.find { it.id == id } }
    override suspend fun insertSpool(filament: Filament) {
        beforeWrite()
        spools.value += filament.copy(id = (spools.value.maxOfOrNull { it.id } ?: 0) + 1)
    }
    override suspend fun updateSpool(filament: Filament) {
        beforeWrite()
        spools.value = spools.value.map { if (it.id == filament.id) filament else it }
    }
    override suspend fun updateSpoolFromDraft(filament: Filament, expected: Filament, newRoll: Filament?): Boolean {
        if (spools.value.find { it.id == filament.id } != expected) return false
        updateSpool(filament)
        if (newRoll != null && spools.value.none { it.uuid == newRoll.uuid }) insertSpool(newRoll)
        return true
    }
    override suspend fun recordWeightVerification(expected: Filament, kind: com.aadil.spool.core.model.RollKind,
        measurement: com.aadil.spool.core.model.WeightMeasurement?): Boolean {
        beforeWrite()
        if (spools.value.find { it.id == expected.id } != expected) return false
        val prior = com.aadil.spool.core.model.decodeWeightVerification(expected.weightVerification)
        val verification = com.aadil.spool.core.model.WeightVerification(kind, measurement ?: prior?.measurement).encode()
        spools.value = spools.value.map { if (it.id == expected.id) it.copy(
            currentWeight = measurement?.netGrams ?: it.currentWeight, weightVerification = verification) else it }
        return true
    }
    override suspend fun setArchived(expected: Filament, archived: Boolean): Boolean {
        if (spools.value.find { it.id == expected.id } != expected) return false
        beforeWrite()
        spools.value = spools.value.map { if (it.id == expected.id) it.copy(archivedAt = if (archived) 123L else null) else it }
        return true
    }
    override suspend fun deleteSpool(filament: Filament) { spools.value = spools.value.filterNot { it.id == filament.id } }
    override suspend fun getCurrentWeight(id: Int) = spools.value.first { it.id == id }.currentWeight
    override suspend fun updateCurrentWeight(id: Int, currentWeight: Double) {
        updateSpool(spools.value.first { it.id == id }.copy(currentWeight = currentWeight))
    }
    override suspend fun updateCurrentWeightWithTare(id: Int, currentWeight: Double, tareGrams: Double) = error("Unused")
    override suspend fun markAsDried(id: Int, baselineWeight: Double, tareGrams: Double, driedAt: Long) = error("Unused")
    override fun getUniqueBrand() = spools.map { rows -> rows.map { it.brand }.distinct() }
    override fun getUniqueMaterialType() = spools.map { rows -> rows.map { it.material }.distinct() }
    override fun getUniqueColorHex() = spools.map { rows -> rows.map { it.colorHex }.distinct() }
    override fun getSpoolsByBrand(brand: String) = spools.map { rows -> rows.filter { it.brand == brand } }
    override fun getSpoolsByMaterialType(material: String) = spools.map { rows -> rows.filter { it.material == material } }
    override fun getSpoolsByColorHex(colorHex: Long) = spools.map { rows -> rows.filter { it.colorHex == colorHex } }
    override suspend fun insertLogAndDeductWeight(log: UsageLog): Boolean {
        val spool = spools.value.firstOrNull { it.id == log.spoolId } ?: return false
        if (log.gramsUsed > spool.currentWeight) return false
        beforeWrite()
        spools.value = spools.value.map { if (it.id == spool.id) it.copy(currentWeight = it.currentWeight - log.gramsUsed) else it }
        logs.value += log
        return true
    }
    override suspend fun insertUsageLog(log: UsageLog) { beforeWrite(); logs.value += log }
    override suspend fun deleteUsageLog(log: UsageLog) { logs.value = logs.value.filterNot { it.id == log.id } }
    override suspend fun updateUsageLog(log: UsageLog) {
        logs.value = logs.value.map { if (it.id == log.id) log else it }
    }
    override fun getSpoolUsage(spoolId: Int) = logs.map { rows -> rows.filter { it.spoolId == spoolId } }
    override fun getUsageLogById(id: Int) = logs.map { rows -> rows.find { it.id == id } }
    override suspend fun getCurrentLogWeight(id: Int) = logs.value.first { it.id == id }.gramsUsed
    override suspend fun deleteLogAndRestoreCurrentWeight(usageLog: UsageLog) {
        beforeWrite()
        val stored = logs.value.firstOrNull { it.id == usageLog.id } ?: return
        spools.value = spools.value.map { if (it.id == stored.spoolId) it.copy(currentWeight = it.currentWeight + stored.gramsUsed) else it }
        logs.value = logs.value.filterNot { it.id == stored.id }
    }
    override suspend fun editLogAndRestoreCurrentWeight(usageLog: UsageLog): Boolean {
        val old = logs.value.first { it.id == usageLog.id }
        val remaining = getCurrentWeight(usageLog.spoolId) + old.gramsUsed - usageLog.gramsUsed
        if (remaining < 0) return false
        updateCurrentWeight(usageLog.spoolId, remaining)
        updateUsageLog(usageLog)
        return true
    }
}

internal fun testSpool() = Filament(
    id = 7, brand = "TestCo", material = "PLA", colorName = "Black", colorHex = 0xFF000000,
    totalWeight = 1000.0, currentWeight = 1000.0, note = "Original note", price = 200.0,
    timestamp = 100, dryBaselineWeight = 995.0, dryBaselineTareGrams = 140.0,
    lastWeighedTareGrams = 140.0, lastDriedAt = 90,
)
