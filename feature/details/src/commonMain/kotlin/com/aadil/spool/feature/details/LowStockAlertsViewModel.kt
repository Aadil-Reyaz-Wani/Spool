package com.aadil.spool.feature.details

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aadil.spool.core.data.repository.NotificationPreferencesRepository
import com.aadil.spool.core.model.preferences.safeReorderUrl
import com.aadil.spool.core.model.toParseLocalizedDouble
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AlertSettingsState(
    val loaded: Boolean = false,
    val enabled: Boolean = true,
    val threshold: String = "",
    val reorderUrl: String = "",
    val saving: Boolean = false,
    val saved: Boolean = false,
    val error: Boolean = false,
) {
    val thresholdValid get() = threshold.isBlank() || threshold.toParseLocalizedDouble()?.let { it.isFinite() && it > 0 } == true
    val linkValid get() = reorderUrl.isBlank() || safeReorderUrl(reorderUrl) != null
}

class LowStockAlertsViewModel(
    private val repository: NotificationPreferencesRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(AlertSettingsState())
    val state = _state.asStateFlow()
    private var spoolId: Int? = null
    private var loading = false

    fun load(id: Int) {
        if (loading || (spoolId == id && _state.value.loaded)) return
        spoolId = id
        loading = true
        viewModelScope.launch {
            try {
                val config = repository.loadSpoolConfig(id)
                val restored = savedStateHandle.get<Int>("spoolId") == id
                _state.value = AlertSettingsState(
                    loaded = true,
                    enabled = if (restored) savedStateHandle.get<Boolean>("enabled") ?: config.enabled else config.enabled,
                    threshold = if (restored) savedStateHandle.get<String>("threshold").orEmpty() else config.thresholdGrams?.toString().orEmpty(),
                    reorderUrl = if (restored) savedStateHandle.get<String>("url").orEmpty() else config.reorderUrl.orEmpty(),
                )
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.value = _state.value.copy(error = true) }
            finally { loading = false }
        }
    }

    fun edit(enabled: Boolean = _state.value.enabled, threshold: String = _state.value.threshold, url: String = _state.value.reorderUrl) {
        if (!_state.value.loaded || _state.value.saving) return
        savedStateHandle["spoolId"] = spoolId
        savedStateHandle["enabled"] = enabled
        savedStateHandle["threshold"] = threshold
        savedStateHandle["url"] = url
        _state.value = _state.value.copy(enabled = enabled, threshold = threshold, reorderUrl = url, saved = false, error = false)
    }

    fun save() {
        val id = spoolId ?: return
        val draft = _state.value
        if (!draft.loaded || draft.saving || !draft.thresholdValid || !draft.linkValid) return
        _state.value = draft.copy(saving = true, error = false)
        viewModelScope.launch {
            try {
                // Read current cooldown metadata rather than restoring a stale UI copy.
                val latest = repository.loadSpoolConfig(id)
                repository.saveSpoolConfig(latest.copy(enabled = draft.enabled,
                    thresholdGrams = draft.threshold.toParseLocalizedDouble(), reorderUrl = safeReorderUrl(draft.reorderUrl)))
                _state.value = _state.value.copy(saved = true)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.value = _state.value.copy(error = true) }
            finally { _state.value = _state.value.copy(saving = false) }
        }
    }
}
