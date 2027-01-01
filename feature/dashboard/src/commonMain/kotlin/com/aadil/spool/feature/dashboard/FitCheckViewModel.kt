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
import kotlinx.coroutines.flow.stateIn

enum class MatchInputError { GRAMS, RESERVE, MATERIAL }

enum class PrintActionError { CHANGED, STORAGE }

private data class PrintActionState(val busy: Boolean = false, val error: PrintActionError? = null)

data class FitCheckUiState(
    val gramsText: String = "",
    val reserveText: String = "10",
    val material: String = "",
    val color: String = "",
    val attempts: List<PrintAttempt> = emptyList(),
    val attemptTitles: Map<String, String> = emptyMap(),
    val attemptReviews: Map<String, PrintAttemptReview> = emptyMap(),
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
    private val inventory = combine(spoolRepository.getAllSpools(), spoolRepository.getPrintAttempts()) { spools, attempts -> spools to attempts }
    val uiState = combine(inputs, inventory, action, savedTitles) { draft, (spools, attempts), action, titles ->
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
            attemptReviews = attempts.associate { it.id to reviewPrintAttempt(it, spools, attempts) },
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
