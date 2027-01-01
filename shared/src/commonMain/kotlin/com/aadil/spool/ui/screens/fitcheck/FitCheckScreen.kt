package com.aadil.spool.ui.screens.fitcheck

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aadil.spool.utils.recordedPrice
import com.aadil.spool.utils.formatToInternationalStandard
import spool.shared.generated.resources.fit_check_remaining
import com.aadil.spool.feature.dashboard.FitCheckResult
import com.aadil.spool.feature.dashboard.FitCheckUiState
import com.aadil.spool.ui.common.SpoolAppBar
import com.aadil.spool.ui.components.SpoolButton
import com.aadil.spool.ui.components.SpoolOutlinedTextField
import com.aadil.spool.ui.theme.Dimens
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.weight_match_needs_check
import spool.shared.generated.resources.weight_match_explanation
import spool.shared.generated.resources.Res
import spool.shared.generated.resources.fit_check
import spool.shared.generated.resources.fit_check_check
import spool.shared.generated.resources.fit_check_closest
import spool.shared.generated.resources.price_unknown
import spool.shared.generated.resources.fit_check_estimated_cost
import spool.shared.generated.resources.fit_check_grams_needed
import spool.shared.generated.resources.fit_check_na
import spool.shared.generated.resources.fit_check_no_match
import spool.shared.generated.resources.fit_check_results
import spool.shared.generated.resources.fit_check_subtitle


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FitCheckScreen(
    selectedCurrency: String,
    gramsNeededInitial: Double = 0.0,
    uiState: FitCheckUiState,
    onGramsChange: (String) -> Unit,
    onCheck: () -> Unit,
    navigateUp: () -> Unit,
    onSpoolClick: (Int) -> Unit = {},
) {
    var hasAutoFocused by rememberSaveable { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        if (gramsNeededInitial == 0.0 && !hasAutoFocused) {
            hasAutoFocused = true
            focusRequester.requestFocus()
            keyboardController?.show()
        } else if (gramsNeededInitial > 0.0) {
            hasAutoFocused = true
        }
    }

    Scaffold(
        topBar = {
            SpoolAppBar(
                title = stringResource(Res.string.fit_check),
                canNavigateBack = true,
                navigateUp = navigateUp,
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(Dimens.PaddingMedium),
            verticalArrangement = Arrangement.spacedBy(Dimens.PaddingMedium)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
                    Text(
                        text = stringResource(Res.string.fit_check_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SpoolOutlinedTextField(
                            value = uiState.gramsText,
                            onValueChange = onGramsChange,
                            label = stringResource(Res.string.fit_check_grams_needed),
                            placeholder = stringResource(Res.string.fit_check_grams_needed),
                            modifier = Modifier.weight(1f).focusRequester(focusRequester),
                            leadingIcon = Icons.Outlined.Scale,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                    }
                    SpoolButton(
                        text = stringResource(Res.string.fit_check_check),
                        icon = Icons.Outlined.Search,
                        onClick = {
                            keyboardController?.hide()
                            onCheck()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (uiState.checkedGrams > 0.0) {
                val fitsList = uiState.results.filter { it.fits }
                val noFits = uiState.results.filter { !it.fits && !it.needsVerification }
                val uncertain = uiState.results.filter { it.needsVerification }
                if (fitsList.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(Res.string.fit_check_results),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(fitsList) { result ->
                        FitCheckCard(selectedCurrency = selectedCurrency, result = result, gramsText = uiState.checkedGrams.toString(), onSpoolClick = onSpoolClick)
                    }
                }
                if (uncertain.isNotEmpty()) {
                    item { Text(stringResource(Res.string.weight_match_needs_check), style = MaterialTheme.typography.titleMedium) }
                    items(uncertain) { result ->
                        FitCheckCard(selectedCurrency = selectedCurrency, result = result,
                            gramsText = uiState.checkedGrams.toString(), onSpoolClick = onSpoolClick)
                    }
                }
                if (noFits.isNotEmpty()) {
                    item {
                        Text(
                            text = if (fitsList.isEmpty()) stringResource(Res.string.fit_check_no_match) else stringResource(Res.string.fit_check_closest),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(noFits.take(5)) { result ->
                        FitCheckCard(selectedCurrency = selectedCurrency, result = result, gramsText = uiState.checkedGrams.toString(), onSpoolClick = onSpoolClick)
                    }
                }
            }
        }
    }
}

@Composable
private fun FitCheckCard(
    selectedCurrency: String,
    result: FitCheckResult,
    gramsText: String,
    onSpoolClick: (Int) -> Unit,
) {
    val needed = gramsText.toDoubleOrNull() ?: 0.0
    Card(
        onClick = { onSpoolClick(result.spool.id) },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(Dimens.PaddingMedium),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${result.spool.brand} • ${result.spool.material}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(Res.string.fit_check_remaining, result.spool.currentWeight.formatToInternationalStandard()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = result.spool.colorName,
                style = MaterialTheme.typography.bodyMedium
            )
            if (result.needsVerification) Text(stringResource(Res.string.weight_match_explanation),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val cost = if (com.aadil.spool.core.model.hasRecordedPrice(result.spool.price, result.spool.priceKnown) && needed > 0.0)
                com.aadil.spool.core.model.materialCost(result.spool.price, result.spool.totalWeight, needed) else null
            if (cost != null) {
                Text(
                    text = stringResource(Res.string.fit_check_estimated_cost, cost.recordedPrice(result.spool.currencyCode, true)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (needed > 0.0) {
                Text(
                    text = stringResource(Res.string.fit_check_estimated_cost, stringResource(Res.string.price_unknown)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
