package com.aadil.spool.data.dao

import com.aadil.spool.data.entity.PrintAttempt
import com.aadil.spool.data.entity.printSnapshot
import com.aadil.spool.core.model.*
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy.Companion.IGNORE
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.aadil.spool.data.entity.PendingInventoryChange
import com.aadil.spool.data.entity.Filament
import com.aadil.spool.data.entity.UsageLog
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

@Dao
interface SpoolDao {

    @Query("SELECT * FROM print_attempts WHERE ownerId = :ownerId AND state IN ('DRAFT', 'TRACKING') ORDER BY createdAt DESC, id")
    fun openPrintAttempts(ownerId: String): Flow<List<PrintAttempt>>

    @Query("SELECT * FROM print_attempts WHERE ownerId = :ownerId AND id = :id")
    suspend fun printAttempt(ownerId: String, id: String): PrintAttempt?

    @Query("SELECT grams FROM print_attempts WHERE ownerId = :ownerId AND spoolUuid = :uuid AND state = 'TRACKING'")
    suspend fun printHolds(ownerId: String, uuid: String): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM print_attempts WHERE ownerId = :ownerId AND spoolUuid = :uuid AND grams = :grams AND reserve = :reserve AND spoolSnapshot = :snapshot AND state = 'DRAFT')")
    suspend fun hasEquivalentPrintDraft(ownerId: String, uuid: String, grams: String, reserve: String, snapshot: String): Boolean

    @Insert
    suspend fun insertPrintAttempt(attempt: PrintAttempt)

    @Query("UPDATE print_attempts SET title = :title WHERE ownerId = :ownerId AND id = :id AND state = 'DRAFT'")
    suspend fun renamePrintDraft(ownerId: String, id: String, title: String): Int

    @Query("UPDATE print_attempts SET state = 'TRACKING', title = :title, startedAt = :at WHERE ownerId = :ownerId AND id = :id AND state = 'DRAFT'")
    suspend fun markPrintTracking(ownerId: String, id: String, title: String, at: Long): Int

    @Query("UPDATE print_attempts SET state = 'CANCELLED' WHERE ownerId = :ownerId AND id = :id AND state IN ('DRAFT', 'TRACKING')")
    suspend fun markPrintCancelled(ownerId: String, id: String)

    @Transaction
    suspend fun createPrintDraft(ownerId: String, id: String, expected: Filament, grams: String, reserve: String, title: String, at: Long): Boolean {
        if (id.isBlank() || id.length > 64 || title.isBlank() || title.length > 160 || at < 0) return false
        val job = parseMatchGrams(grams) ?: return false
        val keep = parseMatchGrams(reserve, allowZero = true) ?: return false
        val snapshot = expected.printSnapshot() ?: return false
        printAttempt(ownerId, id)?.let {
            return it.spoolUuid == expected.uuid && it.grams == job && it.reserve == keep && it.spoolSnapshot == snapshot
        }
        val spool = ownedSpool(ownerId, expected.id) ?: return false
        if (spool != expected || spool.ownerId != ownerId || spool.archivedAt != null ||
            decodeWeightVerification(spool.weightVerification)?.readyForMatch != true) return false
        val available = availablePrintGrams(spool.currentWeight, printHolds(ownerId, spool.uuid)) ?: return false
        val balance = matchStockBalance(available, job, keep) ?: return false
        if (balance.status == MatchStockStatus.SHORT) return false
        // A second tap after the first commit reopens the existing draft rather than creating another one.
        if (hasEquivalentPrintDraft(ownerId, spool.uuid, job, keep, snapshot)) return true
        insertPrintAttempt(PrintAttempt(id, ownerId, spool.id, spool.uuid, title.trim(), job, keep, snapshot, createdAt = at))
        return true
    }

    @Transaction
    suspend fun startPrintTracking(ownerId: String, id: String, title: String, allowTight: Boolean, at: Long): Boolean {
        val attempt = printAttempt(ownerId, id) ?: return false
        if (attempt.state == PrintAttempt.TRACKING) return true // Retry returns the existing hold.
        if (attempt.state != PrintAttempt.DRAFT || title.isBlank() || title.length > 160 || at < 0) return false
        val spool = ownedSpool(ownerId, attempt.spoolId) ?: return false
        if (spool.uuid != attempt.spoolUuid || spool.archivedAt != null || spool.printSnapshot() != attempt.spoolSnapshot ||
            decodeWeightVerification(spool.weightVerification)?.readyForMatch != true) return false
        val available = availablePrintGrams(spool.currentWeight, printHolds(ownerId, spool.uuid)) ?: return false
        val balance = matchStockBalance(available, attempt.grams, attempt.reserve) ?: return false
        if (balance.status == MatchStockStatus.SHORT || (balance.status == MatchStockStatus.TIGHT && !allowTight)) return false
        return markPrintTracking(ownerId, id, title.trim(), at) == 1
    }

    @Transaction
    suspend fun cancelPrintAttempt(ownerId: String, id: String, confirmedUnused: Boolean): Boolean {
        val attempt = printAttempt(ownerId, id) ?: return false
        if (attempt.state == PrintAttempt.CANCELLED) return true
        if (attempt.state == PrintAttempt.TRACKING && !confirmedUnused) return false
        if (attempt.state != PrintAttempt.DRAFT && attempt.state != PrintAttempt.TRACKING) return false
        markPrintCancelled(ownerId, id)
        return true
    }

    @Query("""SELECT * FROM print_attempts WHERE ownerId = :ownerId AND
        (state IN ('DRAFT','TRACKING') OR id IN (SELECT id FROM print_attempts WHERE ownerId = :ownerId
        AND state IN ('COMPLETED','FAILED') ORDER BY finishedAt DESC, id LIMIT 20))
        ORDER BY CASE WHEN state IN ('DRAFT','TRACKING') THEN 0 ELSE 1 END, createdAt DESC, id""")
    fun visiblePrintAttempts(ownerId: String): Flow<List<PrintAttempt>>

    @Update
    suspend fun updatePrintAttempt(attempt: PrintAttempt)

    @OptIn(ExperimentalUuidApi::class)
    @Transaction
    suspend fun finishPrintAttempt(ownerId: String, id: String, failed: Boolean, actualGrams: String, at: Long): PrintAttempt? {
        val attempt = printAttempt(ownerId, id) ?: return null
        // A receipt remains authoritative even if its history was later edited or deleted.
        if (attempt.isFinished) return attempt
        if (attempt.state != PrintAttempt.TRACKING || at < (attempt.startedAt ?: return null)) return null
        val actual = parseMatchGrams(actualGrams, allowZero = failed) ?: return null
        val used = actual.toDouble()
        val snapshot = attempt.snapshot() ?: return null
        val known = hasRecordedPrice(snapshot.price, snapshot.priceKnown)
        val cost = if (known) materialCost(snapshot.price, snapshot.totalWeight, used) ?: return null else null
        var usageUuid: String? = null
        if (used > 0) {
            val spool = ownedSpool(ownerId, attempt.spoolId) ?: return null
            // A new physical checkpoint may already include this print. Never deduct it again silently.
            if (spool.uuid != attempt.spoolUuid || spool.archivedAt != null ||
                spool.material != snapshot.material || spool.weightVerification != snapshot.verification ||
                decodeWeightVerification(spool.weightVerification)?.readyForMatch != true) return null
            val otherHolds = openPrintAttempts(ownerId).first().filter {
                it.id != id && it.spoolUuid == spool.uuid && it.state == PrintAttempt.TRACKING
            }.map { it.grams }
            val available = availablePrintGrams(spool.currentWeight, otherHolds) ?: return null
            if (matchStockBalance(available, actual, "0")?.status != MatchStockStatus.FIT) return null
            usageUuid = Uuid.random().toString()
            insertUsageLog(UsageLog(spoolId = spool.id, title = attempt.title, gramsUsed = used, timestamp = at,
                isFailure = failed, pricePerPrint = cost ?: 0.0, uuid = usageUuid, currencyCode = snapshot.currency,
                priceKnown = known, costBasisAmount = if (known) snapshot.price.toString() else null,
                costBasisGrams = if (known) snapshot.totalWeight.toString() else null))
            deductUsageWeight(spool.id, used)
        }
        val receipt = attempt.copy(state = if (failed) PrintAttempt.FAILED else PrintAttempt.COMPLETED,
            actualGrams = actual, actualCost = cost, finishedAt = at, usageUuid = usageUuid)
        updatePrintAttempt(receipt)
        return receipt
    }

    @Query("SELECT * FROM pending_inventory_changes WHERE owner_id = :ownerId AND acknowledged_at IS NULL ORDER BY id LIMIT :limit")
    suspend fun pendingInventoryChanges(ownerId: String, limit: Int = 100): List<PendingInventoryChange>

    @Transaction
    suspend fun insertOwnedLogAndDeductWeight(ownerId: String, log: UsageLog): Boolean {
        if (log.id != 0 || !log.gramsUsed.isFinite() || log.gramsUsed <= 0) return false
        val spool = ownedSpool(ownerId, log.spoolId) ?: return false
        if (spool.archivedAt != null) return false
        val remaining = spool.currentWeight - log.gramsUsed
        if (remaining < 0) return false
        val available = availablePrintGrams(spool.currentWeight, printHolds(ownerId, spool.uuid)) ?: return false
        val usage = availablePrintGrams(log.gramsUsed, emptyList()) ?: return false
        if (matchStockBalance(available, usage, "0")?.status != MatchStockStatus.FIT) return false
        // A concurrent purchase-currency correction must not relabel a stale cost estimate.
        if (log.currencyCode != spool.currencyCode ||
            !com.aadil.spool.core.model.validPriceState(log.pricePerPrint, log.priceKnown) ||
            !com.aadil.spool.core.model.validCostBasis(log.costBasisAmount, log.costBasisGrams)) return false
        if (log.priceKnown != null && log.priceKnown != com.aadil.spool.core.model.hasRecordedPrice(spool.price, spool.priceKnown)) return false
        if (log.costBasisAmount != null) {
            if (log.costBasisAmount.toDouble() != spool.price || log.costBasisGrams?.toDouble() != spool.totalWeight ||
                !com.aadil.spool.core.model.hasRecordedPrice(spool.price, spool.priceKnown) ||
                com.aadil.spool.core.model.materialCost(log.costBasisAmount, checkNotNull(log.costBasisGrams), log.gramsUsed) != log.pricePerPrint) return false
        }
        insertUsageLog(log.copy(stockCovered = false, currencyCode = spool.currencyCode))
        deductUsageWeight(spool.id, log.gramsUsed)
        return true
    }

    @Insert(onConflict = IGNORE)
    suspend fun insertSpool(filament: Filament)

    @Update
    suspend fun updateSpool(filament: Filament)

    @Delete
    suspend fun deleteSpool(filament: Filament)

    @Query("SELECT * FROM filaments ORDER BY timestamp DESC")
    fun getAllSpools(): Flow<List<Filament>>

    @Query("SELECT * FROM filaments WHERE id = :id")
    fun getSpool(id: Int): Flow<Filament?>

    @Query("SELECT current_weight FROM filaments WHERE id = :id")
    suspend fun getCurrentWeight(id: Int): Double

    // Keep the expected post-drying weight in step with recorded consumption.
    @Query("UPDATE filaments SET current_weight = current_weight - :grams, dry_baseline_weight = CASE WHEN dry_baseline_weight IS NULL THEN NULL ELSE MAX(0, dry_baseline_weight - :grams) END WHERE id = :id")
    suspend fun deductUsageWeight(id: Int, grams: Double)

    @Query("UPDATE filaments SET weight_verification = NULL, current_weight = :currentWeight, dry_baseline_weight = NULL, dry_baseline_tare_grams = NULL, last_dried_at = NULL WHERE id = :id")
    suspend fun setUpdateCurrentWeight(id: Int, currentWeight: Double)

    @Transaction
    suspend fun updateCurrentWeight(id: Int, currentWeight: Double) {
        setUpdateCurrentWeight(id, currentWeight)
        coverHistory(id)
    }

    @Query("UPDATE filaments SET weight_verification = NULL, current_weight = :currentWeight, last_weighed_tare_grams = :tareGrams WHERE id = :id")
    suspend fun setUpdateCurrentWeightWithTare(id: Int, currentWeight: Double, tareGrams: Double)

    @Transaction
    suspend fun updateCurrentWeightWithTare(id: Int, currentWeight: Double, tareGrams: Double) {
        setUpdateCurrentWeightWithTare(id, currentWeight, tareGrams)
        coverHistory(id)
    }

    @Query("UPDATE filaments SET weight_verification = NULL, current_weight = :baselineWeight, last_weighed_tare_grams = :tareGrams, dry_baseline_weight = :baselineWeight, dry_baseline_tare_grams = :tareGrams, last_dried_at = :driedAt WHERE id = :id")
    suspend fun setMarkAsDried(id: Int, baselineWeight: Double, tareGrams: Double, driedAt: Long)

    @Transaction
    suspend fun markAsDried(id: Int, baselineWeight: Double, tareGrams: Double, driedAt: Long) {
        setMarkAsDried(id, baselineWeight, tareGrams, driedAt)
        coverHistory(id)
    }

    @Query("SELECT DISTINCT brand FROM filaments")
    fun getUniqueBrand(): Flow<List<String>>

    @Query("SELECT DISTINCT material FROM filaments")
    fun getUniqueMaterialType(): Flow<List<String>>

    @Query("SELECT DISTINCT color_hex FROM filaments")
    fun getUniqueColorHex(): Flow<List<Long>>

    @Query("SELECT * FROM filaments WHERE brand = :brand")
    fun getSpoolsByBrand(brand: String): Flow<List<Filament>>

    @Query("SELECT * FROM filaments WHERE material = :material")
    fun getSpoolsByMaterialType(material: String): Flow<List<Filament>>

    @Query("SELECT * FROM filaments WHERE color_hex = :colorHex")
    fun getSpoolsByColorHex(colorHex: Long): Flow<List<Filament>>

    // Usage Log - Print History
    // A duplicate UUID must not replace and delete an existing history record.
    @Insert
    suspend fun insertUsageLog(log: UsageLog)

    @Delete
    suspend fun deleteUsageLog(log: UsageLog)

    @Update
    suspend fun updateUsageLog(log: UsageLog)

    @Query("SELECT * FROM usage_log WHERE spoolId = :spoolId ORDER BY timestamp DESC")
    fun getSpoolUsage(spoolId: Int): Flow<List<UsageLog>>

    @Query("SELECT * FROM usage_log WHERE id = :id")
    fun getUsageLogById(id: Int): Flow<UsageLog?>

    @Query("SELECT grams_used FROM usage_log WHERE id = :id ")
    suspend fun getCurrentLogWeight(id: Int): Double

    @Transaction
    suspend fun deleteLogAndRestoreCurrentWeight(usageLog: UsageLog) {
        val stored = getUsageLogById(usageLog.id).first() ?: return
        if (stored.uuid != usageLog.uuid || stored.spoolId != usageLog.spoolId) return
        if (!stored.stockCovered) adjustHistoryWeight(stored.spoolId, -stored.gramsUsed)
        deleteUsageLog(stored)
    }

    @Transaction
    suspend fun editLogAndRestoreCurrentWeight(usageLog: UsageLog): Boolean {
        val stored = getUsageLogById(usageLog.id).first() ?: return false
        if (stored.uuid != usageLog.uuid || stored.spoolId != usageLog.spoolId ||
            stored.currencyCode != usageLog.currencyCode ||
            !usageLog.gramsUsed.isFinite() || usageLog.gramsUsed <= 0) return false
        if (!com.aadil.spool.core.model.validPriceState(usageLog.pricePerPrint, usageLog.priceKnown) ||
            !com.aadil.spool.core.model.validCostBasis(usageLog.costBasisAmount, usageLog.costBasisGrams) ||
            stored.priceKnown != usageLog.priceKnown) return false
        if (stored.costBasisAmount != null && (stored.costBasisAmount != usageLog.costBasisAmount ||
            stored.costBasisGrams != usageLog.costBasisGrams)) return false
        if (usageLog.costBasisAmount != null) {
            if (!com.aadil.spool.core.model.hasRecordedPrice(stored.pricePerPrint, stored.priceKnown)) return false
            if (stored.costBasisAmount == null && (usageLog.costBasisAmount != stored.pricePerPrint.toString() ||
                usageLog.costBasisGrams != stored.gramsUsed.toString())) return false
            if (com.aadil.spool.core.model.materialCost(usageLog.costBasisAmount,
                checkNotNull(usageLog.costBasisGrams), usageLog.gramsUsed) != usageLog.pricePerPrint) return false
        }
        val delta = usageLog.gramsUsed - stored.gramsUsed
        if (!stored.stockCovered && delta != 0.0) {
            val remaining = getCurrentWeight(stored.spoolId) - delta
            if (!remaining.isFinite() || remaining < 0) return false
            if (delta > 0) {
                val spool = getSpool(stored.spoolId).first() ?: return false
                val available = availablePrintGrams(spool.currentWeight, printHolds(spool.ownerId, spool.uuid)) ?: return false
                val extra = availablePrintGrams(delta, emptyList()) ?: return false
                if (matchStockBalance(available, extra, "0")?.status != MatchStockStatus.FIT) return false
            }
            adjustHistoryWeight(stored.spoolId, delta)
        }
        // An editor opened before a weigh-in cannot clear the new checkpoint.
        updateUsageLog(usageLog.copy(stockCovered = stored.stockCovered, currencyCode = stored.currencyCode))
        return true
    }

    @Query("UPDATE filaments SET current_weight = current_weight - :delta, dry_baseline_weight = CASE WHEN dry_baseline_weight IS NULL THEN NULL ELSE MAX(0, dry_baseline_weight - :delta) END WHERE id = :id")
    suspend fun adjustHistoryWeight(id: Int, delta: Double)

    @Query("UPDATE usage_log SET stock_covered = 1 WHERE spoolId = :id AND stock_covered = 0")
    suspend fun coverHistory(id: Int)

    // Ownership is inherited by usage history through its spool foreign key.
    @Query("SELECT * FROM filaments WHERE owner_id = :ownerId ORDER BY timestamp DESC")
    fun getOwnedSpools(ownerId: String): Flow<List<Filament>>

    @Query("SELECT * FROM filaments WHERE id = :id AND owner_id = :ownerId")
    fun getOwnedSpool(ownerId: String, id: Int): Flow<Filament?>

    @Query("SELECT * FROM filaments WHERE id = :id AND owner_id = :ownerId")
    suspend fun ownedSpool(ownerId: String, id: Int): Filament?

    @Query("SELECT l.* FROM usage_log l INNER JOIN filaments f ON f.id = l.spoolId WHERE f.owner_id = :ownerId AND l.spoolId = :spoolId ORDER BY l.timestamp DESC")
    fun getOwnedUsage(ownerId: String, spoolId: Int): Flow<List<UsageLog>>

    @Query("SELECT l.* FROM usage_log l INNER JOIN filaments f ON f.id = l.spoolId WHERE f.owner_id = :ownerId AND l.id = :id")
    fun getOwnedLog(ownerId: String, id: Int): Flow<UsageLog?>

    @Query("SELECT l.* FROM usage_log l INNER JOIN filaments f ON f.id = l.spoolId WHERE f.owner_id = :ownerId AND l.id = :id")
    suspend fun ownedLog(ownerId: String, id: Int): UsageLog?

    @Query("SELECT COUNT(*) FROM filaments WHERE owner_id = ''")
    fun guestSpoolCount(): Flow<Int>

    @Query("UPDATE filaments SET owner_id = :ownerId WHERE owner_id = ''")
    suspend fun claimGuestSpools(ownerId: String): Int

    @Query("UPDATE print_attempts SET ownerId = :ownerId WHERE ownerId = ''")
    suspend fun claimGuestPrintAttempts(ownerId: String)

    @Transaction
    suspend fun importGuestInventory(ownerId: String): Int {
        require(ownerId.isNotBlank())
        // One atomic ownership transfer; IDs, UUIDs, history and every inventory value stay intact.
        claimGuestPrintAttempts(ownerId)
        return claimGuestSpools(ownerId)
    }

    @Transaction
    suspend fun insertOwnedSpool(ownerId: String, filament: Filament) {
        if (filament.id != 0) return
        insertSpool(filament.copy(ownerId = ownerId))
    }

    @Transaction
    suspend fun updateOwnedSpool(ownerId: String, filament: Filament) {
        val stored = ownedSpool(ownerId, filament.id) ?: return
        if (filament.ownerId != ownerId || stored.uuid != filament.uuid) return
        updateSpool(filament.copy(archivedAt = stored.archivedAt, weightVerification = editedWeightVerification(stored, filament)))
        if (filament.currentWeight != stored.currentWeight) coverHistory(stored.id)
    }

    @Transaction
    suspend fun updateOwnedSpoolFromDraft(ownerId: String, filament: Filament, expected: Filament, newRoll: Filament? = null): Boolean {
        val stored = ownedSpool(ownerId, filament.id) ?: return false
        if (stored.archivedAt != null || stored != expected || filament.ownerId != ownerId || filament.uuid != stored.uuid) return false
        if (newRoll != null && (newRoll.id != 0 || newRoll.uuid == stored.uuid)) return false
        updateSpool(filament.copy(weightVerification = editedWeightVerification(stored, filament)))
        if (filament.currentWeight != stored.currentWeight) coverHistory(stored.id)
        if (newRoll != null) insertOwnedSpool(ownerId, newRoll)
        return true
    }

    @Transaction
    suspend fun recordOwnedWeightVerification(
        ownerId: String, expected: Filament,
        kind: com.aadil.spool.core.model.RollKind,
        measurement: com.aadil.spool.core.model.WeightMeasurement?,
    ): Boolean {
        val stored = ownedSpool(ownerId, expected.id) ?: return false
        if (stored != expected || expected.ownerId != ownerId || stored.archivedAt != null) return false
        if (measurement != null && (!measurement.isValid() || measurement.previousGrams != stored.currentWeight)) return false
        val prior = com.aadil.spool.core.model.decodeWeightVerification(stored.weightVerification)
        if (measurement == null && kind == com.aadil.spool.core.model.RollKind.SINGLE) return false
        val record = com.aadil.spool.core.model.WeightVerification(kind, measurement ?: prior?.measurement)
        var updated = stored.copy(weightVerification = record.encode())
        if (measurement != null) {
            updated = updated.copy(currentWeight = measurement.netGrams, lastWeighedTareGrams = measurement.tareGrams)
            if (measurement.reason == com.aadil.spool.core.model.WeightReason.DRIED) {
                if (measurement.tareGrams == null) return false
                updated = updated.copy(dryBaselineWeight = measurement.netGrams,
                    dryBaselineTareGrams = measurement.tareGrams, lastDriedAt = measurement.at)
            } else if (measurement.source == com.aadil.spool.core.model.WeightSource.NET) {
                updated = updated.copy(dryBaselineWeight = null, dryBaselineTareGrams = null, lastDriedAt = null)
            }
        }
        updateSpool(updated)
        if (measurement != null) coverHistory(stored.id)
        return true
    }

    @Transaction
    suspend fun setOwnedArchived(ownerId: String, expected: Filament, archived: Boolean, at: Long): Boolean {
        val stored = ownedSpool(ownerId, expected.id) ?: return false
        if (stored != expected || expected.ownerId != ownerId || at < 0) return false
        if ((stored.archivedAt != null) == archived) return true
        updateSpool(stored.copy(archivedAt = if (archived) at else null))
        return true
    }

    @Transaction
    suspend fun deleteOwnedSpool(ownerId: String, filament: Filament) {
        val stored = ownedSpool(ownerId, filament.id) ?: return
        if (stored.uuid == filament.uuid) deleteSpool(stored)
    }

    @Query("UPDATE filaments SET weight_verification = NULL, current_weight = :weight WHERE id = :id AND owner_id = :ownerId")
    suspend fun setUpdateOwnedWeight(ownerId: String, id: Int, weight: Double)

    @Transaction
    suspend fun updateOwnedWeight(ownerId: String, id: Int, weight: Double) {
        if (ownedSpool(ownerId, id) == null) return
        setUpdateOwnedWeight(ownerId, id, weight)
        coverHistory(id)
    }

    @Query("UPDATE filaments SET weight_verification = NULL, current_weight = :weight, last_weighed_tare_grams = :tare WHERE id = :id AND owner_id = :ownerId")
    suspend fun setUpdateOwnedWeightWithTare(ownerId: String, id: Int, weight: Double, tare: Double)

    @Transaction
    suspend fun updateOwnedWeightWithTare(ownerId: String, id: Int, weight: Double, tare: Double) {
        if (ownedSpool(ownerId, id) == null) return
        setUpdateOwnedWeightWithTare(ownerId, id, weight, tare)
        coverHistory(id)
    }

    @Query("UPDATE filaments SET weight_verification = NULL, current_weight = :weight, last_weighed_tare_grams = :tare, dry_baseline_weight = :weight, dry_baseline_tare_grams = :tare, last_dried_at = :driedAt WHERE id = :id AND owner_id = :ownerId")
    suspend fun setMarkOwnedAsDried(ownerId: String, id: Int, weight: Double, tare: Double, driedAt: Long)

    @Transaction
    suspend fun markOwnedAsDried(ownerId: String, id: Int, weight: Double, tare: Double, driedAt: Long) {
        if (ownedSpool(ownerId, id) == null) return
        setMarkOwnedAsDried(ownerId, id, weight, tare, driedAt)
        coverHistory(id)
    }

    @Transaction
    suspend fun insertOwnedLog(ownerId: String, log: UsageLog) {
        if (log.id == 0 && ownedSpool(ownerId, log.spoolId) != null) insertUsageLog(log)
    }

    @Transaction
    suspend fun updateOwnedLog(ownerId: String, log: UsageLog, restoreWeight: Boolean): Boolean {
        val stored = ownedLog(ownerId, log.id) ?: return false
        if (stored.uuid != log.uuid || stored.spoolId != log.spoolId || stored.currencyCode != log.currencyCode) return false
        if (restoreWeight) return editLogAndRestoreCurrentWeight(log)
        updateUsageLog(log.copy(stockCovered = stored.stockCovered, currencyCode = stored.currencyCode))
        return true
    }

    @Transaction
    suspend fun deleteOwnedLog(ownerId: String, log: UsageLog, restoreWeight: Boolean) {
        val stored = ownedLog(ownerId, log.id) ?: return
        if (stored.uuid != log.uuid || stored.spoolId != log.spoolId) return
        if (restoreWeight) deleteLogAndRestoreCurrentWeight(stored) else deleteUsageLog(stored)
    }
}

private fun editedWeightVerification(stored: Filament, edited: Filament): String? {
    if (edited.weightVerification != stored.weightVerification) {
        val incoming = com.aadil.spool.core.model.decodeWeightVerification(edited.weightVerification)
        if (incoming?.measurement?.let { it.previousGrams == stored.currentWeight && it.netGrams == edited.currentWeight } == true)
            return edited.weightVerification
    }
    if (stored.currentWeight == edited.currentWeight && stored.totalWeight == edited.totalWeight && stored.material == edited.material)
        return stored.weightVerification
    val prior = com.aadil.spool.core.model.decodeWeightVerification(stored.weightVerification)
    return com.aadil.spool.core.model.WeightVerification(prior?.kind ?: com.aadil.spool.core.model.RollKind.UNCONFIRMED,
        com.aadil.spool.core.model.WeightMeasurement(com.aadil.spool.core.model.WeightSource.NET,
            com.aadil.spool.core.model.WeightReason.CORRECTION, com.aadil.spool.core.model.currentTimeMillis(),
            stored.currentWeight, edited.currentWeight)).encode()
}
