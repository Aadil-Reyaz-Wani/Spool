package com.aadil.spool.ui.screens.fitcheck

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.aadil.spool.feature.dashboard.PrintActionError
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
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
    uiState: FitCheckUiState,
    onGramsChange: (String) -> Unit,
    onReserveChange: (String) -> Unit,
    onMaterialChange: (String) -> Unit,
    onColorChange: (String) -> Unit,
    onCheck: () -> Unit,
    onUseRoll: (FitCheckResult, String) -> Unit,
    onPrintTitle: (String, String) -> Unit,
    onSavePrintTitle: (String) -> Unit,
    onStartPrint: (String, Boolean) -> Unit,
    onCancelPrint: (String, Boolean) -> Unit,
    onBeginOutcome: (String, Boolean) -> Unit,
    onActualGrams: (String) -> Unit,
    onSaveOutcome: () -> Unit,
    onDismissOutcome: () -> Unit,
    navigateUp: () -> Unit,
    onReceiptClick: (String) -> Unit,
    onSpoolClick: (Int) -> Unit = {},
    onAddRoll: () -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    LaunchedEffect(uiState.attempts.firstOrNull()?.id) {
        if (uiState.attempts.isNotEmpty()) listState.animateScrollToItem(0)
    }
    Scaffold(modifier = Modifier.imePadding(), topBar = {
        SpoolAppBar(title = stringResource(Res.string.match_find_spool), canNavigateBack = true, navigateUp = navigateUp)
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), state = listState, contentPadding = PaddingValues(Dimens.PaddingMedium),
            verticalArrangement = Arrangement.spacedBy(Dimens.PaddingMedium)) {
            if (uiState.printError != null) item {
                Text(stringResource(if (uiState.printError == PrintActionError.STORAGE) Res.string.print_storage_error else Res.string.print_changed),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            items(uiState.attempts.filterNot { it.isFinished }, key = { "attempt:${it.id}" }) { attempt ->
                PrintAttemptCard(attempt, uiState.attemptTitles[attempt.id] ?: attempt.title, uiState.printBusy, uiState.attemptReviews[attempt.id],
                    onTitleChange = { onPrintTitle(attempt.id, it) }, onSaveTitle = { onSavePrintTitle(attempt.id) },
                    onStart = { onStartPrint(attempt.id, it) }, onCancel = { onCancelPrint(attempt.id, true) },
                    onOutcome = { onBeginOutcome(attempt.id, it) })
            }
            if (uiState.attempts.any { it.isFinished }) item(key = "receipts-heading") {
                Text(stringResource(Res.string.print_recent_outcomes), style = MaterialTheme.typography.titleMedium)
            }
            items(uiState.attempts.filter { it.isFinished }, key = { "receipt:${it.id}" }) { receipt ->
                PrintReceiptCard(receipt, uiState.receiptRollIds.containsKey(receipt.id), onReceiptClick)
            }
            item(key = "match-inputs") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
                    Text(stringResource(Res.string.match_job_explanation), style = MaterialTheme.typography.bodyMedium)
                    SpoolOutlinedTextField(value = uiState.gramsText, onValueChange = onGramsChange,
                        label = stringResource(Res.string.fit_check_grams_needed), leadingIcon = Icons.Outlined.Scale,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
                            MatchCard(result, uiState.gramsText, uiState.printBusy, { roll, title ->
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onUseRoll(roll, title)
                            }, onSpoolClick)
                        }
                    }
                }
            }
        }
    }
    uiState.outcomeDraft?.let { draft ->
        PrintOutcomeDialog(draft, uiState.attempts.firstOrNull { it.id == draft.attemptId }, uiState.printBusy,
            uiState.printError, onActualGrams, onSaveOutcome, onDismissOutcome)
    }
}

@Composable
private fun MatchCard(result: FitCheckResult, jobGrams: String, busy: Boolean, onUseRoll: (FitCheckResult, String) -> Unit, onSpoolClick: (Int) -> Unit) {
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
                    Text(stringResource(Res.string.match_calculation, result.availableGrams,
                        normalizedJob, result.balance.remainingGrams), style = MaterialTheme.typography.bodyMedium)
                }
                if (result.balance.status == MatchStockStatus.TIGHT) Text(
                    stringResource(Res.string.match_tight_warning, result.balance.reserveGapGrams ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            val price = result.estimatedCost?.recordedPrice(result.spool.currencyCode, true)
                ?: stringResource(Res.string.price_unknown)
            Text(stringResource(Res.string.fit_check_estimated_cost, price), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.print_available, result.availableGrams), style = MaterialTheme.typography.bodySmall)
            if (!result.needsVerification && result.balance.status != MatchStockStatus.SHORT) {
                val title = stringResource(Res.string.print_default_title, result.spool.colorName, result.spool.material)
                SpoolButton(text = stringResource(Res.string.print_use_roll), enabled = !busy, onClick = { onUseRoll(result, title) })
            }
            Text(stringResource(Res.string.match_view_roll), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}
