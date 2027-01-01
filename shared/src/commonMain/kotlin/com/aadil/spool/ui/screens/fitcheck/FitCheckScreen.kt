package com.aadil.spool.ui.screens.fitcheck

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import com.aadil.spool.core.model.MatchStockStatus
import com.aadil.spool.feature.dashboard.FitCheckResult
import com.aadil.spool.feature.dashboard.FitCheckUiState
import com.aadil.spool.feature.dashboard.MatchInputError
import com.aadil.spool.ui.common.SpoolAppBar
import com.aadil.spool.ui.components.SpoolButton
import com.aadil.spool.ui.components.SpoolDropDownMenu
import com.aadil.spool.ui.components.SpoolOutlinedTextField
import com.aadil.spool.ui.components.SpoolTag
import com.aadil.spool.ui.theme.Dimens
import com.aadil.spool.utils.recordedPrice
import com.aadil.spool.utils.formatToInternationalStandard
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.*

@Composable
fun FitCheckScreen(
    gramsNeededInitial: Double = 0.0,
    uiState: FitCheckUiState,
    onGramsChange: (String) -> Unit,
    onReserveChange: (String) -> Unit,
    onMaterialChange: (String) -> Unit,
    onColorChange: (String) -> Unit,
    onCheck: () -> Unit,
    navigateUp: () -> Unit,
    onSpoolClick: (Int) -> Unit = {},
    onAddRoll: () -> Unit = {},
) {
    var hasAutoFocused by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (gramsNeededInitial == 0.0 && !hasAutoFocused) {
            hasAutoFocused = true
            focus.requestFocus()
        }
    }
    Scaffold(topBar = {
        SpoolAppBar(title = stringResource(Res.string.match_find_spool), canNavigateBack = true, navigateUp = navigateUp)
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(Dimens.PaddingMedium),
            verticalArrangement = Arrangement.spacedBy(Dimens.PaddingMedium)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
                    Text(stringResource(Res.string.match_job_explanation), style = MaterialTheme.typography.bodyMedium)
                    SpoolOutlinedTextField(value = uiState.gramsText, onValueChange = onGramsChange,
                        label = stringResource(Res.string.fit_check_grams_needed), leadingIcon = Icons.Outlined.Scale,
                        modifier = Modifier.focusRequester(focus), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.error == MatchInputError.GRAMS, supportingText = stringResource(Res.string.match_invalid_grams))
                    SpoolDropDownMenu(value = uiState.material, onValueChange = onMaterialChange,
                        label = stringResource(Res.string.label_material), leadingIcon = Icons.Outlined.Category,
                        options = uiState.materials, isError = uiState.error == MatchInputError.MATERIAL,
                        supportingText = stringResource(Res.string.match_choose_material))
                    if (uiState.colors.isNotEmpty()) SpoolDropDownMenu(value = uiState.color, onValueChange = onColorChange,
                        label = stringResource(Res.string.match_optional_color), placeholder = stringResource(Res.string.match_any_color),
                        leadingIcon = Icons.Outlined.Palette, options = uiState.colors)
                    if (uiState.color.isNotBlank()) TextButton(onClick = { onColorChange("") }) {
                        Text(stringResource(Res.string.match_clear_color, uiState.color))
                    }
                    SpoolOutlinedTextField(value = uiState.reserveText, onValueChange = onReserveChange,
                        label = stringResource(Res.string.match_reserve), leadingIcon = Icons.Outlined.Shield,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = uiState.error == MatchInputError.RESERVE, supportingText = stringResource(Res.string.match_invalid_reserve))
                    Text(stringResource(Res.string.match_reserve_explanation), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SpoolButton(text = stringResource(Res.string.match_find_spool), icon = Icons.Outlined.Search,
                        onClick = { keyboard?.hide(); onCheck() })
                }
            }
            if (uiState.checked && uiState.error == null) {
                if (uiState.results.isEmpty()) item {
                    Text(stringResource(Res.string.match_no_candidates), style = MaterialTheme.typography.bodyMedium)
                    SpoolButton(text = stringResource(Res.string.match_add_roll), icon = Icons.Outlined.Add, onClick = onAddRoll)
                }
                val groups = listOf(
                    Res.string.match_recommended to uiState.results.filter { it.recommended },
                    Res.string.match_alternatives to uiState.results.filter { it.fits && !it.recommended },
                    Res.string.match_tight to uiState.results.filter { !it.needsVerification && it.balance.status == MatchStockStatus.TIGHT },
                    Res.string.match_short to uiState.results.filter { !it.needsVerification && it.balance.status == MatchStockStatus.SHORT },
                    Res.string.weight_match_needs_check to uiState.results.filter { it.needsVerification },
                )
                groups.forEach { (heading, results) ->
                    if (results.isNotEmpty()) {
                        item { Text(stringResource(heading), style = MaterialTheme.typography.titleMedium) }
                        items(results, key = { it.spool.uuid }) { result ->
                            MatchCard(result, uiState.gramsText, onSpoolClick)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchCard(result: FitCheckResult, jobGrams: String, onSpoolClick: (Int) -> Unit) {
    Card(onClick = { onSpoolClick(result.spool.id) }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(Dimens.PaddingMedium), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.match_roll_title, result.spool.brand, result.spool.material),
                        style = MaterialTheme.typography.titleSmall)
                    Text(result.spool.colorName, style = MaterialTheme.typography.bodyMedium)
                }
                Icon(Icons.Outlined.ChevronRight, contentDescription = stringResource(Res.string.match_view_roll))
            }
            Text(stringResource(Res.string.match_roll_label, result.rollLabel), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (result.needsVerification) {
                SpoolTag(text = stringResource(Res.string.weight_match_needs_check))
                Text(stringResource(Res.string.weight_match_explanation), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(Res.string.fit_check_remaining, result.spool.currentWeight.formatToInternationalStandard()),
                    style = MaterialTheme.typography.bodySmall)
            } else {
                SpoolTag(text = stringResource(when (result.balance.status) {
                    MatchStockStatus.FIT -> Res.string.match_fits
                    MatchStockStatus.TIGHT -> Res.string.match_tight
                    MatchStockStatus.SHORT -> Res.string.match_short
                }))
                val normalizedJob = com.aadil.spool.core.model.parseMatchGrams(jobGrams) ?: jobGrams
                if (result.balance.status == MatchStockStatus.SHORT) {
                    Text(stringResource(Res.string.match_shortage, result.balance.shortageGrams ?: ""),
                        style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(stringResource(Res.string.match_calculation, result.spool.currentWeight.toString(),
                        normalizedJob, result.balance.remainingGrams), style = MaterialTheme.typography.bodyMedium)
                }
                if (result.balance.status == MatchStockStatus.TIGHT) Text(
                    stringResource(Res.string.match_tight_warning, result.balance.reserveGapGrams ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            val price = result.estimatedCost?.recordedPrice(result.spool.currencyCode, true)
                ?: stringResource(Res.string.price_unknown)
            Text(stringResource(Res.string.fit_check_estimated_cost, price), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.match_view_roll), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}
