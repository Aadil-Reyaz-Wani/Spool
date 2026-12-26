package com.aadil.spool.ui.screens.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.remember
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import spool.shared.generated.resources.*
import com.aadil.spool.data.entity.UsageLog
import com.aadil.spool.ui.common.GhostCard
import com.aadil.spool.ui.common.SpoolAppBar
import com.aadil.spool.ui.components.DeleteConfirmationAlertDialog
import com.aadil.spool.ui.components.InputAlertDialog
import com.aadil.spool.ui.components.SpoolTag
import com.aadil.spool.feature.details.PrintObjectUiState
import com.aadil.spool.ui.theme.Dimens
import com.aadil.spool.utils.formatAsCurrency
import com.aadil.spool.utils.formatToInternationalStandard
import com.aadil.spool.utils.toReadableDate

@Composable
fun PrintHistoryScreen(
    uiState: PrintObjectUiState,
    navigateUp: () -> Unit,
    usageLog: List<UsageLog>,
    onEditClick: (UsageLog) -> Unit,
    onDeleteClick: (usageLog: UsageLog) -> Unit,
    modifier: Modifier = Modifier,
    onGramsUsedValueChange: (String) -> Unit,
    onPrintTitleValueChange: (String) -> Unit,
    onConfirm: (Int, String) -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    isPrintErrorState: String?,
    selectedCurrency: String,
    deletionFailed: Boolean = false,
    onRetryDelete: () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    val failedMessage = stringResource(Res.string.history_delete_failed)
    val retryLabel = stringResource(Res.string.analytics_retry)
    LaunchedEffect(deletionFailed) {
        if (deletionFailed && snackbar.showSnackbar(failedMessage, retryLabel) == SnackbarResult.ActionPerformed) onRetryDelete()
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = modifier,
        topBar = {
            SpoolAppBar(
                title = stringResource(Res.string.spool_history),
                navigateUp = navigateUp,
                canNavigateBack = true
            )
        }
    ) { paddingValues ->
        if (usageLog.isEmpty()) {
            Column(
                modifier = Modifier
                    .padding(paddingValues = paddingValues)
                    .fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                GhostCard(
                    text = stringResource(Res.string.print_history_empty),
                    icon = Icons.Outlined.Print,
                    modifier = Modifier.padding(Dimens.PaddingMedium)
                )
            }
        } else {
            LazyColumn(
                modifier = modifier.padding(paddingValues)
            ) {
                items(usageLog, key = { it.uuid }) { log ->
                    PrintItemViewCard(
                        uiState = uiState,
                        onEditClick = { onEditClick(log) },
                        onDeleteClick = { onDeleteClick(log) },
                        title = log.title,
                        date = log.timestamp,
                        usedGrams = log.gramsUsed,
                        price = log.pricePerPrint,
                        status = log.isFailure,
                        modifier = Modifier.padding(
                            horizontal = Dimens.PaddingMedium,
                            vertical = Dimens.PaddingSmall
                        ),
                        onGramsUsedValueChange = onGramsUsedValueChange,
                        onPrintTitleValueChange = onPrintTitleValueChange,
                        onConfirm = { weight -> onConfirm(log.spoolId, weight) },
                        onCheckedChange = onCheckedChange,
                        isPrintErrorState = isPrintErrorState,
                        selectedCurrency = selectedCurrency
                    )
                }
            }
        }
    }
}

@Composable
fun PrintItemViewCard(
    uiState: PrintObjectUiState,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    title: String,
    date: Long,
    usedGrams: Double,
    price: Double,
    status: Boolean,
    modifier: Modifier = Modifier,
    onGramsUsedValueChange: (String) -> Unit,
    onPrintTitleValueChange: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    isPrintErrorState: String?,
    selectedCurrency: String,
) {
    Card(
        modifier = modifier,
        elevation = CardDefaults.cardElevation(Dimens.CardElevation / 2),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.PaddingMedium)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpoolTag(
                    text = if (!status) "Success" else "Failed",
                    surfaceColor = if (!status) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    textColor = if (!status) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    }
                )

                Text(
                    text = date.toReadableDate(),
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }


            Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(Res.string.history_used_label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(Dimens.HeightOrWidth))
                Text(
                    text = "${usedGrams.formatToInternationalStandard()}g",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                if (price > 0) {
                    Spacer(modifier = Modifier.width(Dimens.HeightOrWidth))
                    val priceWithCurrency = price.formatAsCurrency(currencyCode = selectedCurrency)
                    Text(
                        text = "($priceWithCurrency)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
            HorizontalDivider(modifier = Modifier.height(Dimens.PaddingMedium))
            var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
            var showPrintDialog by rememberSaveable { mutableStateOf(false) }
            var confirmed by rememberSaveable { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {

                Surface(
                    onClick = {
                        onEditClick()
                        confirmed = false
                        showPrintDialog = true
                    },
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    border = null,
                    content = {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = stringResource(Res.string.history_edit_action),
                            modifier = Modifier.padding(Dimens.PaddingTiny)
                        )
                    }
                )
                Spacer(modifier = Modifier.padding(Dimens.PaddingTiny))
                Surface(
                    onClick = { showDeleteDialog = true },
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.error,
                    border = null,
                    content = {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(Res.string.history_delete_action),
                            modifier = Modifier.padding(Dimens.PaddingTiny)
                        )
                    }
                )
                if (showDeleteDialog) {
                    DeleteConfirmationAlertDialog(
                        onConfirmDelete = {
                            onDeleteClick()
                            showDeleteDialog = false
                        },
                        onDismiss = {
                            showDeleteDialog = false
                        }
                    )
                }

                if (showPrintDialog) {
                    InputAlertDialog(
                        uiState = uiState,
                        onGramsUsedValueChange = onGramsUsedValueChange,
                        onPrintTitleValueChange = onPrintTitleValueChange,
                        onConfirm = {
                            onConfirm(it)
                            confirmed = true
                        },
                        onDismissRequest = { showPrintDialog = false },
                        onCheckedChange = onCheckedChange,
                        isPrintErrorState = isPrintErrorState
                    )
                    LaunchedEffect(uiState, isPrintErrorState) {
                        if (confirmed && uiState.id == 0 && uiState.gramsUsed.isBlank() && isPrintErrorState == null) {
                            showPrintDialog = false
                            confirmed = false
                        }
                    }
                }
            }

        }

    }
}


@Preview
@Composable
private fun PrintItemViewCardPrev() {
    PrintItemViewCard(
        onEditClick = {},
        onDeleteClick = {},
        title = "Iron Man Helmet",
        date = 231243521,
        usedGrams = 100.0,
        price = 0.25,
        status = true,
        onGramsUsedValueChange = {},
        onPrintTitleValueChange = {},
        onConfirm = {},
        onCheckedChange = {},
        isPrintErrorState = null,
        uiState = PrintObjectUiState(),
        selectedCurrency = "INR"
    )
}