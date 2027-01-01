package com.aadil.spool.feature.dashboard

import com.aadil.spool.data.entity.PrintAttempt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aadil.spool.core.data.repository.SpoolRepository
import com.aadil.spool.core.model.SpoolLists
import com.aadil.spool.core.model.normalizedMatchLabel
import com.aadil.spool.core.model.parseMatchGrams
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

enum class MatchInputError { GRAMS, RESERVE, MATERIAL }

enum class PrintActionError { CHANGED, STORAGE }

data class PrintOutcomeDraft(val attemptId: String, val failed: Boolean, val grams: String) {
    val valid: Boolean get() = parseMatchGrams(grams, allowZero = failed) != null
}

private data class PrintActionState(val busy: Boolean = false, val error: PrintActionError? = null)

data class FitCheckUiState(
    val gramsText: String = "",
    val reserveText: String = "10",
    val material: String = "",
    val color: String = "",
    val attempts: List<PrintAttempt> = emptyList(),
    val attemptTitles: Map<String, String> = emptyMap(),
    val receiptRollIds: Map<String, Int> = emptyMap(),
    val attemptReviews: Map<String, PrintAttemptReview> = emptyMap(),
    val outcomeDraft: PrintOutcomeDraft? = null,
    val printBusy: Boolean = false,
    val printError: PrintActionError? = null,
    val checkedGrams: Double = 0.0,
    val results: List<FitCheckResult> = emptyList(),
    val materials: List<String> = emptyList(),
    val colors: List<String> = emptyList(),
    val checked: Boolean = false,
    val error: MatchInputError? = null,
)

@OptIn(ExperimentalUuidApi::class)
class FitCheckViewModel(
    private val spoolRepository: SpoolRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val gramsText = savedStateHandle.getStateFlow("gramsText", "")
    private val reserveText = savedStateHandle.getStateFlow("reserveText", "10")
    private val material = savedStateHandle.getStateFlow("matchMaterial", "")
    private val color = savedStateHandle.getStateFlow("matchColor", "")
    private val checked = savedStateHandle.getStateFlow("matchChecked", false)
    private val inputs = combine(gramsText, reserveText, material, color, checked) { grams, reserve, material, color, checked ->
        FitCheckUiState(gramsText = grams, reserveText = reserve, material = material, color = color, checked = checked)
    }
    private val action = MutableStateFlow(PrintActionState())
    private val writeMutex = Mutex()
    private val savedTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    private val outcomeId = savedStateHandle.getStateFlow("printOutcomeId", "")
    private val outcomeFailed = savedStateHandle.getStateFlow("printOutcomeFailed", false)
    private val outcomeGrams = savedStateHandle.getStateFlow("printOutcomeGrams", "")
    private val outcome = combine(outcomeId, outcomeFailed, outcomeGrams) { id, failed, grams ->
        id.takeIf { it.isNotEmpty() }?.let { PrintOutcomeDraft(it, failed, grams) }
    }
    private val inventory = combine(spoolRepository.getAllSpools(), spoolRepository.getPrintAttempts()) { spools, attempts -> spools to attempts }
    val uiState = combine(inputs, inventory, action, savedTitles, outcome) { draft, (spools, attempts), action, titles, outcome ->
        val job = parseMatchGrams(draft.gramsText)
        val error = when {
            job == null -> MatchInputError.GRAMS
            parseMatchGrams(draft.reserveText, allowZero = true) == null -> MatchInputError.RESERVE
            draft.material.isBlank() -> MatchInputError.MATERIAL
            else -> null
        }
        fun options(values: List<String>) = values.map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }.distinctBy(::normalizedMatchLabel).sortedBy(::normalizedMatchLabel)
        val active = spools.filter { it.archivedAt == null }
        draft.copy(
            attempts = attempts,
            receiptRollIds = attempts.filter { it.isFinished }.mapNotNull { receipt ->
                spools.find { it.uuid == receipt.spoolUuid && it.ownerId == receipt.ownerId }
                    ?.let { receipt.id to it.id }
            }.toMap(),
            outcomeDraft = outcome?.takeIf { draft -> attempts.any { it.id == draft.attemptId && it.state == PrintAttempt.TRACKING } },
            attemptReviews = attempts.filterNot { it.isFinished }.associate { it.id to reviewPrintAttempt(it, spools, attempts) },
            attemptTitles = attempts.associate { it.id to (titles[it.id] ?: savedStateHandle.get<String>("printTitle:${it.id}") ?: it.title) },
            printBusy = action.busy,
            printError = action.error,
            checkedGrams = if (draft.checked && error == null) job!!.toDouble() else 0.0,
            error = error.takeIf { draft.checked },
            results = if (draft.checked && error == null) matchSpools(active, draft.gramsText, draft.reserveText, draft.material, draft.color, attempts) else emptyList(),
            materials = options(SpoolLists.materialTypes + active.map { it.material }),
            colors = options(active.filter { normalizedMatchLabel(it.material) == normalizedMatchLabel(draft.material) }.map { it.colorName }),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FitCheckUiState(
        gramsText = gramsText.value, reserveText = reserveText.value, material = material.value, color = color.value))

    private fun write(block: suspend () -> Boolean) {
        if (!writeMutex.tryLock()) return
        action.value = PrintActionState(busy = true)
        viewModelScope.launch {
            try {
                action.value = PrintActionState(error = if (block()) null else PrintActionError.CHANGED)
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { action.value = PrintActionState(error = PrintActionError.STORAGE)
            } finally { writeMutex.unlock() }
        }
    }

    fun useRoll(result: FitCheckResult, title: String) {
        val state = uiState.value
        if (!state.checked || state.error != null || result.needsVerification ||
            result.balance.status == com.aadil.spool.core.model.MatchStockStatus.SHORT || result !in state.results) return
        val id = Uuid.random().toString()
        write { spoolRepository.createPrintDraft(id, result.spool, state.gramsText, state.reserveText, title) }
    }

    fun updatePrintTitle(id: String, title: String) {
        val value = title.take(160)
        savedStateHandle["printTitle:$id"] = value
        savedTitles.value = savedTitles.value + (id to value)
    }

    fun savePrintTitle(id: String) {
        val title = uiState.value.attemptTitles[id] ?: return
        write {
            spoolRepository.renamePrintDraft(id, title).also { saved ->
                if (saved) updatePrintTitle(id, title.trim())
            }
        }
    }

    fun startPrint(id: String, allowTight: Boolean) {
        val title = uiState.value.attemptTitles[id] ?: return
        write { spoolRepository.startPrintTracking(id, title, allowTight) }
    }

    fun cancelPrint(id: String, confirmedUnused: Boolean) = write { spoolRepository.cancelPrintAttempt(id, confirmedUnused) }

    fun beginPrintOutcome(id: String, failed: Boolean) {
        if (action.value.busy) return
        val attempt = uiState.value.attempts.find { it.id == id && it.state == PrintAttempt.TRACKING } ?: return
        savedStateHandle["printOutcomeFailed"] = failed
        savedStateHandle["printOutcomeGrams"] = if (failed) "" else attempt.grams
        savedStateHandle["printOutcomeId"] = id
        action.value = PrintActionState()
    }

    fun updateActualGrams(value: String) { if (!action.value.busy) savedStateHandle["printOutcomeGrams"] = value.take(64) }
    fun dismissPrintOutcome() { if (!action.value.busy) savedStateHandle["printOutcomeId"] = "" }

    fun savePrintOutcome() {
        val draft = uiState.value.outcomeDraft ?: return
        if (!draft.valid) return
        write {
            val receipt = spoolRepository.finishPrintAttempt(draft.attemptId, draft.failed, draft.grams)
            if (receipt != null) savedStateHandle["printOutcomeId"] = ""
            receipt != null
        }
    }

    fun openReceiptRoll(receiptId: String, onOpen: (Int) -> Unit) {
        val receipt = uiState.value.attempts.find { it.id == receiptId && it.isFinished } ?: return
        val rollId = uiState.value.receiptRollIds[receiptId] ?: return
        viewModelScope.launch {
            val roll = spoolRepository.getSpoolStream(rollId).first()
            if (roll?.uuid == receipt.spoolUuid && roll.ownerId == receipt.ownerId &&
                uiState.value.receiptRollIds[receiptId] == rollId) onOpen(rollId)
        }
    }

    fun initialize(initialGrams: Double) {
        if (savedStateHandle.get<Boolean>("initialized") == true) return
        savedStateHandle["initialized"] = true
        if (initialGrams.isFinite() && initialGrams > 0) savedStateHandle["gramsText"] = initialGrams.toString()
    }

    private fun edit(key: String, value: String) {
        savedStateHandle[key] = value
        savedStateHandle["matchChecked"] = false
    }
    fun updateGrams(text: String) = edit("gramsText", text)
    fun updateReserve(text: String) = edit("reserveText", text)
    fun updateMaterial(text: String) = edit("matchMaterial", text)
    fun updateColor(text: String) = edit("matchColor", text)
    fun check() { savedStateHandle["matchChecked"] = true }
}
