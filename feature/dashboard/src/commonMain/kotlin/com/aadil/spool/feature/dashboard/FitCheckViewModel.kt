package com.aadil.spool.feature.dashboard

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

data class FitCheckUiState(
    val gramsText: String = "",
    val reserveText: String = "10",
    val material: String = "",
    val color: String = "",
    val checkedGrams: Double = 0.0,
    val results: List<FitCheckResult> = emptyList(),
    val materials: List<String> = emptyList(),
    val colors: List<String> = emptyList(),
    val checked: Boolean = false,
    val error: MatchInputError? = null,
)

class FitCheckViewModel(
    spoolRepository: SpoolRepository,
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
    val uiState = combine(inputs, spoolRepository.getAllSpools()) { draft, spools ->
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
            checkedGrams = if (draft.checked && error == null) job!!.toDouble() else 0.0,
            error = error.takeIf { draft.checked },
            results = if (draft.checked && error == null) matchSpools(active, draft.gramsText, draft.reserveText, draft.material, draft.color) else emptyList(),
            materials = options(SpoolLists.materialTypes + active.map { it.material }),
            colors = options(active.filter { normalizedMatchLabel(it.material) == normalizedMatchLabel(draft.material) }.map { it.colorName }),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FitCheckUiState(
        gramsText = gramsText.value, reserveText = reserveText.value, material = material.value, color = color.value))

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
