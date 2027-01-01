package com.aadil.spool.feature.entry

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aadil.spool.core.data.repository.SpoolRepository
import com.aadil.spool.core.data.repository.CurrencyPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

open class SpoolEntryViewModel(
    private val spoolRepository: SpoolRepository,
    private val savedStateHandle: SavedStateHandle,
    private val currencyPreferences: CurrencyPreferencesRepository? = null,
) : ViewModel() {
    private val json = Json { ignoreUnknownKeys = true }
    private val restoredDraft = savedStateHandle.get<String>("draft")?.let {
        runCatching { json.decodeFromString<SpoolEntryUiState>(it) }.getOrNull()
    }
    private val _spoolEntryUiState = MutableStateFlow(restoredDraft ?: SpoolEntryUiState())
    val spoolEntryUiState = _spoolEntryUiState.asStateFlow()
    private val _error = MutableStateFlow<SpoolEntryError?>(null)
    val error = _error.asStateFlow()
    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()
    private val _isSaving = MutableStateFlow(false)
    val isSaving = _isSaving.asStateFlow()
    val saveCompleted = savedStateHandle.getStateFlow("saveCompleted", false)
    private var loadedFor: Int? = null

    private fun setDraft(state: SpoolEntryUiState) {
        savedStateHandle["draft"] = json.encodeToString(state)
        _spoolEntryUiState.value = state
    }

    fun update(transform: SpoolEntryUiState.() -> SpoolEntryUiState) {
        if (_isLoading.value || _isSaving.value || saveCompleted.value) return
        val next = _spoolEntryUiState.value.transform()
        setDraft(if (next.currentWeight != _spoolEntryUiState.value.currentWeight) next.copy(scaleMeasurement = null) else next)
        _error.value = null
    }

    fun applyScaleMeasurement(weight: Double, tare: Double, approximate: Boolean) {
        if (_isLoading.value || _isSaving.value || saveCompleted.value) return
        val state = _spoolEntryUiState.value
        val measurement = com.aadil.spool.core.model.WeightMeasurement(
            if (approximate) com.aadil.spool.core.model.WeightSource.SCALE_PRESET else com.aadil.spool.core.model.WeightSource.SCALE_CUSTOM,
            if (state.id == 0) com.aadil.spool.core.model.WeightReason.INITIAL else com.aadil.spool.core.model.WeightReason.WEIGH,
            com.aadil.spool.core.model.currentTimeMillis(), if (state.id == 0) null else state.currentWeight.entryNumber(), weight, weight + tare, tare)
        if (!measurement.isValid()) return
        setDraft(state.copy(currentWeight = weight.toString(), scaleMeasurement = measurement))
    }

    fun loadSpool(id: Int, defaultCurrency: String? = null) {
        if (loadedFor == id || _isLoading.value || saveCompleted.value) return
        _isLoading.value = true
        viewModelScope.launch {
            try {
                // Read the persisted default, not Settings' temporary startup placeholder.
                val currency = currencyPreferences?.currencyCodeFlow?.first() ?: defaultCurrency
                if (id == 0) {
                    if (restoredDraft == null) setDraft(_spoolEntryUiState.value.copy(currencyCode = currency))
                    loadedFor = id
                    return@launch
                }
                val spool = spoolRepository.getSpoolStream(id).first()
                if (spool == null) {
                    _error.value = SpoolEntryError.LOAD_FAILED
                } else {
                    // Reload the record after process death, but retain the user's saved draft.
                    if (restoredDraft?.id != id) {
                        val baseline = spool.toSpoolEntryUiState()
                        setDraft(baseline.copy(addedCurrencyCode = currency))
                        savedStateHandle["editBaseline"] = json.encodeToString(baseline)
                    }
                    loadedFor = id
                    _error.value = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = SpoolEntryError.LOAD_FAILED
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun saveOrUpdateSpool(id: Int) {
        if (_isLoading.value || _isSaving.value || saveCompleted.value) return
        val state = _spoolEntryUiState.value
        val validationError = state.validationError(isEdit = id > 0)
        if (validationError != null) {
            _error.value = validationError
            return
        }
        if (id > 0 && (loadedFor != id || state.id != id)) {
            _error.value = SpoolEntryError.LOAD_FAILED
            return
        }
        _isSaving.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                if (id > 0) {
                    val existing = spoolRepository.getSpoolStream(id).first()
                    if (existing == null) {
                        _error.value = SpoolEntryError.LOAD_FAILED
                        return@launch
                    }
                    val baseline = savedStateHandle.get<String>("editBaseline")
                    if (baseline != json.encodeToString(existing.toSpoolEntryUiState())) {
                        _error.value = SpoolEntryError.CONCURRENT_UPDATE
                        return@launch
                    }
                    // Copy editable values onto the stored entity to retain drying metadata and timestamp.
                    val edited = state.toFilament(existing)
                    val extraWeight = state.addedWeight.entryNumber() ?: 0.0
                    val extraPrice = state.addedPrice.entryNumber() ?: 0.0
                    // Each purchase is a physical roll, never additional stock on an existing roll.
                    val newRoll = if (extraWeight > 0.0) {
                        val fresh = com.aadil.spool.data.entity.Filament(
                            brand = edited.brand, material = edited.material,
                            colorName = edited.colorName, colorHex = edited.colorHex,
                            totalWeight = extraWeight, currentWeight = extraWeight,
                            price = extraPrice, priceKnown = state.addedPrice.isNotBlank(), currencyCode = state.addedCurrencyCode, tempNozzle = edited.tempNozzle,
                            tempBed = edited.tempBed, note = "",
                        )
                        val uuid = savedStateHandle.get<String>("restockUuid") ?: fresh.uuid.also {
                            savedStateHandle["restockUuid"] = it
                        }
                        fresh.copy(uuid = uuid, weightVerification = com.aadil.spool.core.model.WeightVerification(
                            com.aadil.spool.core.model.RollKind.SINGLE,
                            com.aadil.spool.core.model.WeightMeasurement(com.aadil.spool.core.model.WeightSource.NET,
                                com.aadil.spool.core.model.WeightReason.INITIAL, com.aadil.spool.core.model.currentTimeMillis(),
                                null, extraWeight)).encode())
                    } else null
                    val toSave = if (edited.currentWeight != existing.currentWeight ||
                        edited.totalWeight != existing.totalWeight || edited.material != existing.material) {
                        edited.copy(dryBaselineWeight = null, dryBaselineTareGrams = null,
                            lastWeighedTareGrams = null, lastDriedAt = null)
                    } else edited
                    if (!spoolRepository.updateSpoolFromDraft(toSave, existing, newRoll)) {
                        _error.value = SpoolEntryError.CONCURRENT_UPDATE
                        return@launch
                    }
                } else {
                    spoolRepository.insertSpool(state.toFilament())
                }
                savedStateHandle["saveCompleted"] = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = SpoolEntryError.SAVE_FAILED
            } finally {
                _isSaving.value = false
            }
        }
    }
}
