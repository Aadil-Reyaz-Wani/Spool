package com.aadil.spool.feature.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aadil.spool.core.data.repository.SpoolRepository
import com.aadil.spool.data.entity.UsageLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

open class PrintHistoryViewModel(
    private val spoolRepository: SpoolRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val _spoolId = MutableStateFlow<Int?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val spoolPrintUsageHistoryDetails: StateFlow<List<UsageLog>> =
        _spoolId
            .filterNotNull()
            .flatMapLatest { spoolId ->
                spoolRepository.getSpoolUsageStream(spoolId)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    val pendingDeleteId = savedStateHandle.getStateFlow<Int?>("pendingDelete", null)
    val deletionFailed = savedStateHandle.getStateFlow("deleteFailed", pendingDeleteId.value != null)
    init { if (pendingDeleteId.value != null) savedStateHandle["deleteFailed"] = true }
    private var deleting = false

    fun deletePrintItem(usageLog: UsageLog) {
        if (deleting) return
        savedStateHandle["pendingDelete"] = usageLog.id
        retryDelete()
    }

    fun retryDelete() {
        val id = pendingDeleteId.value ?: return
        if (deleting) return
        deleting = true
        savedStateHandle["deleteFailed"] = false
        viewModelScope.launch {
            try {
                val log = spoolRepository.getUsageLogById(id).first()
                if (log != null) spoolRepository.deleteLogAndRestoreCurrentWeight(log)
                savedStateHandle["pendingDelete"] = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                savedStateHandle["deleteFailed"] = true
            } finally { deleting = false }
        }
    }

    fun triggerId(spoolId: Int) {
        _spoolId.value = spoolId
    }
}
