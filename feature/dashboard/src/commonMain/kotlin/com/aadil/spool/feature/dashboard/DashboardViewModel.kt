package com.aadil.spool.feature.dashboard

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aadil.spool.core.data.repository.SpoolRepository
import com.aadil.spool.data.entity.Filament
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

enum class FilterType { ALL, BRAND, MATERIAL, COLOR }
enum class SpoolSort { NEWEST, BRAND }

data class InventoryFilters(
    val brand: String = "",
    val material: String = "",
    val color: String = "",
) {
    val active: Boolean get() = brand.isNotEmpty() || material.isNotEmpty() || color.isNotEmpty()
}

data class DashboardUiState(
    val loaded: Boolean = false,
    val showArchived: Boolean = false,
    val spools: List<Filament> = emptyList(),
    val brands: List<String> = emptyList(),
    val materials: List<String> = emptyList(),
    val colors: List<Long> = emptyList(),
    val colorLabels: Map<Long, String> = emptyMap(),
    val filters: InventoryFilters = InventoryFilters(),
    val sort: SpoolSort = SpoolSort.NEWEST,
)

internal fun filterAndSortSpools(rows: List<Filament>, filters: InventoryFilters, sort: SpoolSort): List<Filament> {
    val filtered = rows.filter {
        (filters.brand.isEmpty() || it.brand.equals(filters.brand, ignoreCase = true)) &&
            (filters.material.isEmpty() || it.material.equals(filters.material, ignoreCase = true)) &&
            (filters.color.isEmpty() || it.colorHex.toString() == filters.color)
    }
    return when (sort) {
        SpoolSort.NEWEST -> filtered.sortedWith(compareByDescending<Filament> { it.timestamp }.thenBy { it.uuid })
        SpoolSort.BRAND -> filtered.sortedWith(compareBy<Filament> { it.brand.trim().lowercase() }
            .thenBy { it.currentWeight }.thenBy { it.uuid })
    }
}

open class DashboardViewModel(
    private val spoolRepository: SpoolRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val filters = savedStateHandle.getStateFlow("filters", listOf("", "", ""))
    private val sort = savedStateHandle.getStateFlow("sort", SpoolSort.NEWEST.name)

    private val showArchived = savedStateHandle.getStateFlow("showArchived", false)

    val uiState = combine(spoolRepository.getAllSpoolsStream(), filters, sort, showArchived) { allRows, values, order, archived ->
        val rows = allRows.filter { (it.archivedAt != null) == archived }
        val selected = InventoryFilters(values[0], values[1], values[2])
        val selectedSort = SpoolSort.entries.firstOrNull { it.name == order } ?: SpoolSort.NEWEST
        DashboardUiState(
            loaded = true,
            showArchived = archived,
            spools = filterAndSortSpools(rows, selected, selectedSort),
            brands = rows.map { it.brand }.distinct().sortedBy { it.lowercase() },
            materials = rows.map { it.material }.distinct().sorted(),
            colors = rows.map { it.colorHex }.distinct(),
            colorLabels = rows.groupBy { it.colorHex }.mapValues { (_, spools) -> spools.map { it.colorName.ifBlank { "#" + it.colorHex.toString(16).takeLast(6) } }.distinct().joinToString(", ") },
            filters = selected,
            sort = selectedSort,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardUiState())

    fun applyFilter(filterValue: String, type: FilterType) {
        if (type == FilterType.ALL) {
            savedStateHandle["filters"] = listOf("", "", "")
            return
        }
        val index = when (type) { FilterType.BRAND -> 0; FilterType.MATERIAL -> 1; else -> 2 }
        savedStateHandle["filters"] = filters.value.toMutableList().also {
            it[index] = if (it[index] == filterValue) "" else filterValue
        }.toList()
    }

    fun showArchived(value: Boolean) { savedStateHandle["showArchived"] = value }

    fun sortBy(value: SpoolSort) { savedStateHandle["sort"] = value.name }
}
