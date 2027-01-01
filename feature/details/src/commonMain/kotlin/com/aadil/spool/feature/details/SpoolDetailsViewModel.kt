package com.aadil.spool.feature.details

import androidx.lifecycle.SavedStateHandle
import com.aadil.spool.core.model.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aadil.spool.core.data.repository.SpoolRepository
import com.aadil.spool.core.model.currentTimeMillis
import com.aadil.spool.core.model.toParseLocalizedDouble
import com.aadil.spool.data.entity.Filament
import com.aadil.spool.data.entity.UsageLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PrintObjectUiState(
    val id: Int = 0,
    val spoolId: Int = 0,
    val gramsUsed: String = "",
    val printTitle: String = "",
    val isFailed: Boolean = false,
    val existingLog: UsageLog? = null
)

open class SpoolDetailsViewModel(
    private val spoolRepository: SpoolRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    private val _printObjectUiState = MutableStateFlow(PrintObjectUiState())
    val printObjectUiState = _printObjectUiState.asStateFlow()
    private val _isError = MutableStateFlow<String?>(null)
    val isError = _isError.asStateFlow()

    fun quickDeductionUpdateField(gramsUsed: String, printTitle: String, isFailed: Boolean) {
        if (savingPrint) return
        _printObjectUiState.update {
            it.copy(
                gramsUsed = gramsUsed,
                printTitle = printTitle,
                isFailed = isFailed
            )
        }
    }

    private val _idTrigger = MutableStateFlow(0)
    private val emptyFilament = Filament(
        id = 0,
        brand = "",
        material = "",
        totalWeight = 0.0,
        colorHex = 0xFF000000,
        colorName = "",
        currentWeight = 0.0,
        tempBed = 0,
        tempNozzle = 0,
        note = ""
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val spoolDetails: StateFlow<Filament> = _idTrigger
        .flatMapLatest { id ->
            if (id == 0) {
                flowOf(emptyFilament)
            } else {
                spoolRepository.getSpoolStream(id)
            }
        }
        .map { it ?: emptyFilament }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyFilament
        )

    private val _archiveBusy = MutableStateFlow(false)
    val archiveBusy = _archiveBusy.asStateFlow()
    private val _archiveError = MutableStateFlow(false)
    val archiveError = _archiveError.asStateFlow()

    fun setArchived(expected: Filament, archived: Boolean) {
        if (deleting || _archiveBusy.value || expected.id == 0) return
        _archiveBusy.value = true
        _archiveError.value = false
        viewModelScope.launch {
            try { _archiveError.value = !spoolRepository.setArchived(expected, archived) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { _archiveError.value = true }
            finally { _archiveBusy.value = false }
        }
    }

    private val _deleteCompleted = MutableStateFlow(false)
    val deleteCompleted = _deleteCompleted.asStateFlow()
    private val _deleteError = MutableStateFlow(false)
    val deleteError = _deleteError.asStateFlow()
    private var deleting = false

    fun deleteSpool(filament: Filament) {
        if (deleting || _archiveBusy.value) return
        deleting = true
        _deleteError.value = false
        viewModelScope.launch {
            try {
                spoolRepository.deleteSpool(filament)
                _deleteCompleted.value = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _deleteError.value = true }
            finally { deleting = false }
        }
    }

    private var savingPrint = false

    fun deductCurrentWeight(id: Int, inputWeight: String) {
        if (savingPrint) return
        val currentState = _printObjectUiState.value
        val parsedDeductedWeight = inputWeight.toParseLocalizedDouble() ?: 0.0

        if (!parsedDeductedWeight.isFinite() || parsedDeductedWeight <= 0 || currentState.printTitle.isBlank()) {
            _isError.value = "REQUIRED_FIELDS"
            return
        }

        savingPrint = true
        viewModelScope.launch {
            try {
                val filament = spoolRepository.getSpoolStream(id).first() ?: return@launch
                if (filament.archivedAt != null && currentState.id == 0) {
                    _isError.value = "ARCHIVED_ROLL"
                    return@launch
                }
                val existingLog = currentState.existingLog
                val known = existingLog?.let {
                    com.aadil.spool.core.model.hasRecordedPrice(it.pricePerPrint, it.priceKnown)
                } ?: com.aadil.spool.core.model.hasRecordedPrice(filament.price, filament.priceKnown)
                // Legacy edits can freeze the saved effective rate, never reconstruct a lost purchase.
                val basisAmount = existingLog?.costBasisAmount ?: if (known) {
                    if (existingLog != null && existingLog.gramsUsed > 0) existingLog.pricePerPrint.toString()
                    else if (existingLog == null && filament.totalWeight > 0) filament.price.toString() else null
                } else null
                val basisGrams = existingLog?.costBasisGrams ?: if (basisAmount != null) {
                    (existingLog?.gramsUsed ?: filament.totalWeight).toString()
                } else null
                require(existingLog != null || !known || basisAmount != null)
                val cost = if (basisAmount != null && basisGrams != null) {
                    com.aadil.spool.core.model.materialCost(basisAmount, basisGrams, parsedDeductedWeight)
                } else existingLog?.pricePerPrint ?: 0.0
                require(cost != null && cost.isFinite() && cost >= 0)
                val newUsageLog = currentState.toUsageLog().copy(
                    spoolId = id,
                    gramsUsed = parsedDeductedWeight,
                    pricePerPrint = cost,
                    currencyCode = if (existingLog != null) existingLog.currencyCode else filament.currencyCode,
                    priceKnown = if (existingLog != null) existingLog.priceKnown else known,
                    costBasisAmount = basisAmount,
                    costBasisGrams = basisGrams,
                )
                val applied = if (currentState.id == 0) {
                    spoolRepository.insertLogAndDeductWeight(newUsageLog)
                } else {
                    spoolRepository.editLogAndRestoreCurrentWeight(newUsageLog)
                }
                if (!applied) {
                    _isError.value = "INSUFFICIENT_STOCK"
                    return@launch
                }

                _printObjectUiState.update { PrintObjectUiState() }
                _isError.value = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _isError.value = "SAVE_FAILED" }
            finally { savingPrint = false }
        }
    }

    fun resetPrintObjectUiState() {
        _printObjectUiState.update { PrintObjectUiState() }
        _isError.value = null
    }

    val weightDialog = savedStateHandle.getStateFlow("weightDialog", "")
    val weightInput = savedStateHandle.getStateFlow("weightInput", "")
    private val _weightBusy = MutableStateFlow(false)
    val weightBusy = _weightBusy.asStateFlow()
    private val _weightError = MutableStateFlow(false)
    val weightError = _weightError.asStateFlow()

    fun beginWeightCheck(expected: Filament, dialog: String = "choose") {
        if (_weightBusy.value || expected.id == 0) return
        savedStateHandle["weightBaseline"] = expected.toString()
        savedStateHandle["weightId"] = expected.id
        savedStateHandle["weightInput"] = expected.currentWeight.toString()
        savedStateHandle["weightDialog"] = dialog
        _weightError.value = false
    }

    fun weightDialogMode(mode: String) { if (!_weightBusy.value) savedStateHandle["weightDialog"] = mode }
    fun updateWeightInput(value: String) { if (!_weightBusy.value) savedStateHandle["weightInput"] = value }
    fun dismissWeightCheck() { if (!_weightBusy.value) savedStateHandle["weightDialog"] = "" }

    fun confirmNetWeight() {
        val grams = weightInput.value.toParseLocalizedDouble() ?: return
        if (!grams.isFinite() || grams < 0) return
        saveWeightCheck(RollKind.SINGLE) { expected ->
            WeightMeasurement(WeightSource.NET, WeightReason.CONFIRM, currentTimeMillis(), expected.currentWeight, grams)
        }
    }

    fun clarifyRoll(kind: RollKind) {
        if (kind == RollKind.SINGLE) return
        saveWeightCheck(kind) { null }
    }

    private fun saveWeightCheck(kind: RollKind?, measurement: (Filament) -> WeightMeasurement?) {
        if (_weightBusy.value) return
        val id = savedStateHandle.get<Int>("weightId") ?: return
        val baseline = savedStateHandle.get<String>("weightBaseline") ?: return
        _weightBusy.value = true
        _weightError.value = false
        viewModelScope.launch {
            try {
                val expected = spoolRepository.getSpoolStream(id).first()
                if (expected == null || expected.toString() != baseline) { _weightError.value = true; return@launch }
                val identity = kind ?: decodeWeightVerification(expected.weightVerification)?.kind ?: RollKind.UNCONFIRMED
                if (!spoolRepository.recordWeightVerification(expected, identity, measurement(expected))) {
                    _weightError.value = true
                } else savedStateHandle["weightDialog"] = ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _weightError.value = true }
            finally { _weightBusy.value = false }
        }
    }

    fun recordScaleWeight(weight: Double, tareGrams: Double, approximate: Boolean, dried: Boolean = false, confirmSingle: Boolean = false) {
        saveWeightCheck(if (confirmSingle) RollKind.SINGLE else null) { expected ->
            WeightMeasurement(if (approximate) WeightSource.SCALE_PRESET else WeightSource.SCALE_CUSTOM,
                if (dried) WeightReason.DRIED else WeightReason.WEIGH, currentTimeMillis(), expected.currentWeight,
                weight, weight + tareGrams, tareGrams)
        }
    }

    fun updateCurrentWeight(id: Int, weight: Double, tareGrams: Double) {
        val expected = spoolDetails.value
        if (expected.id != id) return
        beginWeightCheck(expected, "scale")
        recordScaleWeight(weight, tareGrams, true)
    }

    fun markAsDried(id: Int, baselineWeight: Double, tareGrams: Double) {
        val expected = spoolDetails.value
        if (expected.id != id) return
        beginWeightCheck(expected, "dry")
        recordScaleWeight(baselineWeight, tareGrams, true, dried = true)
    }

    fun loadSpool(id: Int) {
        if (savedStateHandle.get<Int>("weightId")?.let { it != id } == true) {
            savedStateHandle["weightDialog"] = ""
            savedStateHandle["weightInput"] = ""
            savedStateHandle.remove<String>("weightBaseline")
            savedStateHandle.remove<Int>("weightId")
            _weightError.value = false
        }
        _archiveError.value = false
        _deleteCompleted.value = false
        _deleteError.value = false
        _idTrigger.value = id
    }

    fun validateInputErrorsOfPrintObjectUiState() {
        val currentState = _printObjectUiState.value
        if (currentState.gramsUsed.isNotBlank()) {
            if (currentState.printTitle.isBlank() || currentState.gramsUsed.isBlank()) {
                _isError.update { "REQUIRED_FIELDS" }
            } else {
                _isError.value = null
            }
        } else {
            return
        }
    }

    fun prepareEditLog(log: UsageLog) {
        _printObjectUiState.value = log.toPrintObjectUiState()
    }
}
