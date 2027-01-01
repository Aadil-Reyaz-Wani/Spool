package com.aadil.spool.ui.screens.details

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bathtub
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import org.jetbrains.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import spool.shared.generated.resources.*
import com.aadil.spool.core.model.MoistureLevel
import com.aadil.spool.ui.components.SpoolIconActionButton
import com.aadil.spool.core.model.SpoolLists
import com.aadil.spool.core.model.moistureVerdict
import com.aadil.spool.feature.details.PrintObjectUiState
import com.aadil.spool.data.entity.Filament
import com.aadil.spool.ui.common.GhostCard
import com.aadil.spool.ui.common.ScaleWeightDialog
import com.aadil.spool.ui.common.SpoolAppBar
import com.aadil.spool.ui.components.DeleteConfirmationAlertDialog
import com.aadil.spool.ui.components.InputAlertDialog
import com.aadil.spool.ui.components.SpoolButton
import com.aadil.spool.ui.components.SpoolHeadingText
import com.aadil.spool.ui.components.SpoolHorizontalDivider
import com.aadil.spool.ui.components.SpoolProgressBar
import com.aadil.spool.ui.components.SpoolTag
import com.aadil.spool.ui.theme.BrandGreen
import com.aadil.spool.ui.theme.BrandGreenContainer
import com.aadil.spool.ui.theme.BrandOrange
import com.aadil.spool.ui.theme.Dimens
import com.aadil.spool.utils.formatToInternationalStandard
import com.aadil.spool.utils.toParseLocalizedDouble
import com.aadil.spool.utils.toReadableDate

@Composable
fun SpoolDetailsScreen(
    spoolDetails: Filament,
    historyCount: Int = 0,
    deletionFailed: Boolean = false,
    archiveBusy: Boolean = false,
    archiveError: Boolean = false,
    navigateUp: () -> Unit,
    onUpdateClick: (Int) -> Unit,
    onConfirmDelete: (Filament) -> Unit,
    onArchiveChange: (Boolean) -> Unit = {},
    onPrintWeightValueChange: (String) -> Unit,
    onPrintTitleValueChange: (String) -> Unit,
    onPrintWeightClick: (Int, String) -> Unit,
    uiState: PrintObjectUiState,
    onCheckedChange: (Boolean) -> Unit,
    isPrintErrorState: String?,
    onPrintHistoryClick: () -> Unit,
    onMarkAsDried: (Double, Double) -> Unit,
    onWeighNow: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
    weightVerificationContent: @Composable () -> Unit = {},
    onWeightCheckStarted: () -> Unit = {},
    onScaleMeasurement: ((Double, Double, Boolean, Boolean) -> Unit)? = null,
) {
    var showAlertSheet by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        modifier = modifier,
        topBar = {
            SpoolAppBar(
                title = stringResource(if (spoolDetails.archivedAt == null) Res.string.spool_details else Res.string.archive_archived),
                navigateUp = navigateUp,
                canNavigateBack = true,
                actions = {
                    if (spoolDetails.archivedAt == null) SpoolIconActionButton(
                        icon = Icons.Outlined.Notifications,
                        contentDescription = stringResource(Res.string.low_stock_alerts),
                        onClick = { showAlertSheet = true },
                    )
                }
            )
        }
    ) { paddingValues ->

        DetailsScreen(
            weightVerificationContent = weightVerificationContent,
            onWeightCheckStarted = onWeightCheckStarted,
            onScaleMeasurement = onScaleMeasurement,
            historyCount = historyCount,
            deletionFailed = deletionFailed,
            archived = spoolDetails.archivedAt != null,
            archiveBusy = archiveBusy,
            archiveError = archiveError,
            onArchiveChange = onArchiveChange,
            totalWeight = spoolDetails.totalWeight,
            currentWeight = spoolDetails.currentWeight,
            colorHex = spoolDetails.colorHex,
            brandName = spoolDetails.brand,
            materialType = spoolDetails.material,
            colorName = spoolDetails.colorName,
            nozzleTemp = spoolDetails.tempNozzle,
            bedTemp = spoolDetails.tempBed,
            note = spoolDetails.note,
            dryBaselineWeight = spoolDetails.dryBaselineWeight,
            dryBaselineTareGrams = spoolDetails.dryBaselineTareGrams,
            lastWeighedTareGrams = spoolDetails.lastWeighedTareGrams,
            lastDriedAt = spoolDetails.lastDriedAt,
            onEditClick = { onUpdateClick(spoolDetails.id) },
            onConfirmDelete = { onConfirmDelete(spoolDetails) },
            uiState = uiState,
            onPrintWeightValueChange = onPrintWeightValueChange,
            onPrintTitleValueChange = onPrintTitleValueChange,
            onPrintWeightClick = {
                onPrintWeightClick(spoolDetails.id, uiState.gramsUsed)
            },
            onCheckedChange = onCheckedChange,
            isPrintErrorState = isPrintErrorState,
            onPrintHistoryClick = onPrintHistoryClick,
            onMarkAsDried = onMarkAsDried,
            onWeighNow = onWeighNow,
            spoolId = spoolDetails.id,
            modifier = Modifier.padding(paddingValues = paddingValues)
        )

        LowStockAlertSheet(
            spoolId = spoolDetails.id,
            totalWeight = spoolDetails.totalWeight,
            showSheet = showAlertSheet,
            onDismiss = { showAlertSheet = false }
        )
    }
}

@Composable
fun DetailsScreen(
    historyCount: Int = 0,
    deletionFailed: Boolean = false,
    archived: Boolean = false,
    archiveBusy: Boolean = false,
    archiveError: Boolean = false,
    onArchiveChange: (Boolean) -> Unit = {},
    spoolId: Int,
    totalWeight: Double,
    currentWeight: Double,
    colorHex: Long,
    brandName: String,
    materialType: String,
    colorName: String,
    nozzleTemp: Int,
    bedTemp: Int,
    note: String,
    dryBaselineWeight: Double?,
    dryBaselineTareGrams: Double?,
    lastWeighedTareGrams: Double?,
    lastDriedAt: Long?,
    onEditClick: () -> Unit,
    onConfirmDelete: () -> Unit,
    uiState: PrintObjectUiState,
    onPrintWeightValueChange: (String) -> Unit,
    onPrintTitleValueChange: (String) -> Unit,
    onPrintWeightClick: (String) -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    isPrintErrorState: String?,
    onPrintHistoryClick: () -> Unit,
    onMarkAsDried: (Double, Double) -> Unit,
    onWeighNow: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
    weightVerificationContent: @Composable () -> Unit = {},
    onWeightCheckStarted: () -> Unit = {},
    onScaleMeasurement: ((Double, Double, Boolean, Boolean) -> Unit)? = null,
) {
    val scrollState = rememberScrollState()
    var showDialog by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
    ) {
        if (deletionFailed) Text(stringResource(Res.string.spool_delete_failed),
            modifier = Modifier.padding(Dimens.PaddingMedium), color = MaterialTheme.colorScheme.error)
        MainDetailsCard(
            totalWeight = totalWeight,
            currentWeight = currentWeight,
            colorHex = colorHex,
            brandName = brandName,
            materialType = materialType,
            colorName = colorName,
            onPrintHistoryClick = onPrintHistoryClick
        )

        weightVerificationContent()

        if (!archived) MoistureCard(
            onWeightCheckStarted = onWeightCheckStarted,
            onScaleMeasurement = onScaleMeasurement,
            material = materialType,
            currentWeight = currentWeight,
            dryBaselineWeight = dryBaselineWeight,
            dryBaselineTareGrams = dryBaselineTareGrams,
            lastWeighedTareGrams = lastWeighedTareGrams,
            lastDriedAt = lastDriedAt,
            onMarkAsDried = onMarkAsDried,
            onWeighNow = onWeighNow
        )

        // Temperature Card
        if (nozzleTemp > 0 || bedTemp > 0) {
            TemperatureDetailsCard(
                nozzleTemp = nozzleTemp,
                bedTemp = bedTemp
            )
        } else if (!archived) {
            GhostCard(
                text = stringResource(Res.string.missing_settings),
                icon = Icons.Outlined.DeviceThermostat,
                modifier = Modifier.padding(Dimens.PaddingMedium)
            )
        }

        // Notes Card
        if (note.isNotBlank()) {
            NotesCard(
                note = note
            )
        } else if (!archived) {
            GhostCard(
                text = stringResource(Res.string.missing_notes),
                icon = Icons.AutoMirrored.Outlined.StickyNote2,
                modifier = Modifier.padding(Dimens.PaddingMedium)
            )
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.PaddingMedium))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.PaddingMedium)
        ) {
            Text(
                stringResource(if (archived) Res.string.archive_restore_before_print else Res.string.archive_explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Dimens.PaddingSmall))
            SpoolButton(
                text = stringResource(if (archiveBusy) Res.string.archive_saving else if (archived) Res.string.restore_roll else Res.string.archive_roll),
                icon = if (archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                contentDescription = stringResource(if (archived) Res.string.restore_roll else Res.string.archive_roll),
                onClick = { onArchiveChange(!archived) },
                enabled = !archiveBusy,
                buttonContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                buttonContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            )
            if (archiveError) Text(stringResource(Res.string.archive_save_failed),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(modifier = Modifier.height(Dimens.PaddingMedium))
            if (!archived) PrintCard(
                uiState = uiState,
                onPrintWeightValueChange = onPrintWeightValueChange,
                onPrintTitleValueChange = onPrintTitleValueChange,
                onPrintClick = onPrintWeightClick,
                onCheckedChange = onCheckedChange,
                isPrintErrorState = isPrintErrorState
            )
            Spacer(modifier = Modifier.height(Dimens.PaddingMedium))
            Row(
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!archived) SpoolButton(
                    text = stringResource(Res.string.btn_update),
                    icon = Icons.Outlined.Update,
                    contentDescription = stringResource(Res.string.btn_update),
                    onClick = onEditClick,
                    buttonContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    buttonContentColor = MaterialTheme.colorScheme.onSurface,
                    enabled = true,
                    hasBorder = false,
                    buttonDefaultElevation = 0.dp,
                    buttonPressedElevation = 0.dp,
                    modifier = Modifier.weight(1f),
                )
                if (!archived) Spacer(modifier = Modifier.width(Dimens.PaddingSmall))
                SpoolButton(
                    text = stringResource(Res.string.btn_delete),
                    icon = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(Res.string.btn_delete),
                    onClick = { showDialog = true },
                    buttonContainerColor = MaterialTheme.colorScheme.errorContainer,
                    buttonContentColor = MaterialTheme.colorScheme.onErrorContainer,
                    enabled = true,
                    hasBorder = false,
                    modifier = Modifier.weight(1f)
                )
            }
            if (showDialog) {
                DeleteConfirmationAlertDialog(
                    message = stringResource(Res.string.delete_spool_history_warning, historyCount),
                    onConfirmDelete = {
                        onConfirmDelete()
                        showDialog = false
                    },
                    onDismiss = {
                        showDialog = false
                    }
                )
            }
        }
    }
}

@Preview
@Composable
fun DetailsScreenPreview() {
    DetailsScreen(
        spoolId = 1,
        totalWeight = 1000.0,
        currentWeight = 23.0,
        colorHex = 0xFF4CAF50,
        brandName = "Prusament",
        materialType = "PLA",
        colorName = "Galaxy Green",
        nozzleTemp = 216,
        bedTemp = 60,
        note = "This is my note",
        dryBaselineWeight = 500.0,
        dryBaselineTareGrams = 140.0,
        lastWeighedTareGrams = 140.0,
        lastDriedAt = 1700000000000,
        onEditClick = {},
        onConfirmDelete = {},
        onPrintWeightValueChange = {},
        onPrintTitleValueChange = {},
        uiState = PrintObjectUiState(),
        onPrintWeightClick = {},
        onCheckedChange = {},
        isPrintErrorState = "",
        onPrintHistoryClick = {},
        onMarkAsDried = { _, _ -> },
        onWeighNow = { _, _ -> }
    )
}

@Composable
fun MainDetailsCard(
    totalWeight: Double,
    currentWeight: Double,
    colorHex: Long,
    brandName: String,
    materialType: String,
    colorName: String,
    onPrintHistoryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
//    val remainingPercentage = String.format(
//        "%.0f",
//        currentWeight.toDouble().div(totalWeight.toDouble()) * 100
//    )

//    val percentage = remainingPercentage.toDouble()
    val percentage = (currentWeight / totalWeight) * 100
    Card(
        elevation = CardDefaults.cardElevation(Dimens.CardElevation),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = modifier
            .padding(Dimens.PaddingMedium)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.PaddingMedium)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .padding(Dimens.PaddingMedium),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    horizontalAlignment = Alignment.Start
                ) {

                    SpoolTag(
                        text = materialType.uppercase()
                    )
                    Text(
                        text = brandName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (colorName.isNotBlank()) {
                        Text(
                            text = colorName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        )
                    }

                }
                Box(
                    modifier = Modifier
                        .padding(Dimens.PaddingTiny)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        modifier = Modifier
                            .size(Dimens.ColorDotSizeExtra)
                            .clip(shape = RoundedCornerShape(Dimens.CornerRadius))
                            .background(color = Color(colorHex).copy(alpha = 0.7f))
                            .border(
                                width = Dimens.BorderThickness,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(Dimens.CornerRadius)
                            )
                    )
                }

            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = Dimens.PaddingTiny),
            ) {
                Text(
                    text = "Remaining Weight".uppercase(),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    letterSpacing = 0.05.em,
                    textAlign = TextAlign.Center,

                    modifier = Modifier.fillMaxWidth()
                )
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Text(
                            text = currentWeight.formatToInternationalStandard(),
                            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
                            color = if (percentage < 20) MaterialTheme.colorScheme.error else BrandOrange,
                        )
                        Text(
                            text = "g",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        )
                    }
                }

            }
            Column(
                modifier = Modifier.padding(vertical = Dimens.PaddingMedium)
            ) {
                // This warns the users of low stock for a particular filament
                if (percentage < 20) {
                    SpoolTag(
                        text = if (percentage > 0) stringResource(Res.string.low_stock) else stringResource(
                            Res.string.empty_spool
                        ),
                        textColor = MaterialTheme.colorScheme.error,
                        surfaceColor = MaterialTheme.colorScheme.errorContainer,
                        isIconicTag = true
                    )
                }
                Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
                // Progress Bar
                SpoolProgressBar(
                    percentage = percentage,
                    currentWeight = currentWeight,
                    totalWeight = totalWeight
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Text(
                    text = "Capacity: ${totalWeight.formatToInternationalStandard()}g   ",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    textAlign = TextAlign.Start,

                    modifier = Modifier.weight(1f)
                )
                VerticalDivider(
                    modifier = Modifier.height(20.dp),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
                Text(
//                    text = "Remaining: ${percentage}%",
                    text = "Remaining: ${percentage.formatToInternationalStandard()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }

            SpoolHorizontalDivider(
                modifier = Modifier.padding(top = Dimens.PaddingMedium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(
                        width = Dimens.BorderThickness,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    ),
                    onClick = onPrintHistoryClick,
                    content = {
                        Row(
                            modifier = Modifier.padding(Dimens.PaddingSmall),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.PaddingTiny)
                        ) {
                            Text(
                                text = stringResource(Res.string.print_history),
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )

                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(Dimens.IconTiny)
                            )
                        }
                    }
                )
            }

        }
    }
}

@Composable
fun PrintCard(
    uiState: PrintObjectUiState,
    onPrintWeightValueChange: (String) -> Unit,
    onPrintTitleValueChange: (String) -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    onPrintClick: (String) -> Unit,
    isPrintErrorState: String?,
    modifier: Modifier = Modifier
) {
    var showPrintField by rememberSaveable { mutableStateOf(false) }
    var confirmed by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
    ) {

        SpoolButton(
            text = stringResource(Res.string.btn_log_print),
            icon = Icons.Outlined.Print,
            contentDescription = stringResource(Res.string.btn_log_print),
            onClick = {
                confirmed = false
                showPrintField = true
            },
            buttonContainerColor = MaterialTheme.colorScheme.primary,
            buttonContentColor = MaterialTheme.colorScheme.onPrimary,
            enabled = true,
            hasBorder = false
        )

        if (showPrintField) {
            InputAlertDialog(
                uiState = uiState,
                onGramsUsedValueChange = onPrintWeightValueChange,
                onPrintTitleValueChange = onPrintTitleValueChange,
                onConfirm = { weight ->
                    onPrintClick(weight)
                    confirmed = true
                },
                onDismissRequest = {
                    showPrintField = false
                },
                onCheckedChange = onCheckedChange,
                isPrintErrorState = isPrintErrorState,
                modifier = Modifier.fillMaxWidth()
            )
            LaunchedEffect(uiState, isPrintErrorState) {
                if (confirmed && uiState.id == 0 && uiState.gramsUsed.isBlank() && isPrintErrorState == null) {
                    showPrintField = false
                    confirmed = false
                }
            }
        }
    }
}


@Composable
fun MoistureCard(
    material: String,
    currentWeight: Double,
    dryBaselineWeight: Double?,
    dryBaselineTareGrams: Double?,
    lastWeighedTareGrams: Double?,
    lastDriedAt: Long?,
    onMarkAsDried: (Double, Double) -> Unit,
    onWeighNow: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
    onWeightCheckStarted: () -> Unit = {},
    onScaleMeasurement: ((Double, Double, Boolean, Boolean) -> Unit)? = null,
) {
    var showWeighDialog by rememberSaveable { mutableStateOf(false) }
    var markDriedMode by rememberSaveable { mutableStateOf(false) }

    val verdict = moistureVerdict(
        material = material,
        dryBaselineWeight = dryBaselineWeight,
        currentWeight = currentWeight,
        dryBaselineTareGrams = dryBaselineTareGrams,
        checkTareGrams = lastWeighedTareGrams
    )
    val initialTareGrams = lastWeighedTareGrams ?: dryBaselineTareGrams ?: SpoolLists.DEFAULT_TARE_GRAMS

    Card(
        elevation = CardDefaults.cardElevation(Dimens.CardElevation / 2),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = modifier
            .padding(Dimens.PaddingMedium)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.PaddingMedium, vertical = Dimens.PaddingMedium)
        ) {
            SpoolHeadingText(
                text = stringResource(Res.string.heading_dryness),
                icon = Icons.Outlined.WaterDrop
            )
            Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))

            if (verdict.level == MoistureLevel.UNKNOWN) {
                SpoolTag(text = stringResource(Res.string.moisture_not_tracked))
                Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
                Text(
                    text = stringResource(Res.string.moisture_empty_explainer),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            } else {
                val absorbedText = verdict.absorbedGrams.formatToInternationalStandard()
                val tagText = when (verdict.level) {
                    MoistureLevel.DRY -> stringResource(Res.string.moisture_dry)
                    MoistureLevel.LOW -> stringResource(Res.string.moisture_low)
                    else -> stringResource(Res.string.moisture_high)
                }
                val tagColor = when (verdict.level) {
                    MoistureLevel.DRY -> MaterialTheme.colorScheme.primary
                    MoistureLevel.LOW -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.error
                }
                val tagContainer = when (verdict.level) {
                    MoistureLevel.DRY -> MaterialTheme.colorScheme.primaryContainer
                    MoistureLevel.LOW -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f)
                    else -> MaterialTheme.colorScheme.errorContainer
                }
                val statusText = when (verdict.level) {
                    MoistureLevel.DRY -> if (verdict.absorbedGrams <= 0) {
                        stringResource(Res.string.moisture_no_gain)
                    } else {
                        stringResource(Res.string.moisture_dry_ok, absorbedText)
                    }
                    MoistureLevel.LOW -> stringResource(Res.string.moisture_low_warning, absorbedText)
                    else -> stringResource(
                        Res.string.moisture_high_warning,
                        absorbedText,
                        verdict.dryHours,
                        verdict.dryTempC
                    )
                }
                SpoolTag(text = tagText, textColor = tagColor, surfaceColor = tagContainer)
                Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                )
                if (lastDriedAt != null) {
                    Spacer(modifier = Modifier.height(Dimens.PaddingTiny))
                    Text(
                        text = stringResource(Res.string.moisture_last_dried, lastDriedAt.toReadableDate()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    )
                }
                if (verdict.tareMismatch) {
                    Spacer(modifier = Modifier.height(Dimens.PaddingTiny))
                    Text(
                        text = stringResource(Res.string.moisture_tare_mismatch),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(modifier = Modifier.height(Dimens.PaddingTiny))
                Text(
                    text = stringResource(Res.string.moisture_based_on_weigh_in),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
            }

            Spacer(modifier = Modifier.height(Dimens.PaddingMedium))
            Row(modifier = Modifier.fillMaxWidth()) {
                SpoolButton(
                    text = stringResource(Res.string.moisture_weigh_now),
                    icon = Icons.Outlined.Scale,
                    contentDescription = stringResource(Res.string.moisture_weigh_now),
                    onClick = {
                        onWeightCheckStarted()
                        markDriedMode = false
                        showWeighDialog = true
                    },
                    buttonContainerColor = MaterialTheme.colorScheme.surface,
                    buttonContentColor = MaterialTheme.colorScheme.onSurface,
                    buttonDefaultElevation = 0.dp,
                    buttonPressedElevation = 0.dp,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(Dimens.PaddingSmall))
                SpoolButton(
                    text = stringResource(Res.string.moisture_mark_dried),
                    icon = Icons.Outlined.WaterDrop,
                    contentDescription = stringResource(Res.string.moisture_mark_dried),
                    onClick = {
                        onWeightCheckStarted()
                        markDriedMode = true
                        showWeighDialog = true
                    },
                    buttonContainerColor = BrandGreenContainer,
                    buttonContentColor = BrandGreen,
                    buttonDefaultElevation = 0.dp,
                    buttonPressedElevation = 0.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showWeighDialog) {
        ScaleWeightDialog(
            onMeasurement = onScaleMeasurement?.let { callback -> { remaining, tare, approximate ->
                callback(remaining, tare, approximate, markDriedMode)
                showWeighDialog = false
            } },
            initialTareGrams = initialTareGrams,
            onTareChange = {},
            onApply = { remaining, tare ->
                if (markDriedMode) onMarkAsDried(remaining, tare) else onWeighNow(remaining, tare)
                showWeighDialog = false
            },
            onDismiss = { showWeighDialog = false },
            expectedRemainingGrams = currentWeight
        )
    }
}

@Composable
fun TemperatureDetailsCard(
    nozzleTemp: Int,
    bedTemp: Int,
    modifier: Modifier = Modifier
) {
    Card(
        elevation = CardDefaults.cardElevation(Dimens.CardElevation / 2),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = modifier
            .padding(Dimens.PaddingMedium)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = Dimens.PaddingMedium,
                    vertical = Dimens.PaddingMedium
                )
        ) {

            Row(
                horizontalArrangement = Arrangement.spacedBy(Dimens.HeightOrWidth),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpoolHeadingText(
                    text = stringResource(Res.string.heading_temperature),
                    icon = Icons.Outlined.Thermostat
                )
            }

            Row(
                modifier = Modifier
                    .padding(vertical = Dimens.PaddingMedium)
                    .fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .weight(1f)
                        .clip(shape = RoundedCornerShape(16.dp))
                        .background(color = MaterialTheme.colorScheme.surface)
                        .border(
                            width = Dimens.BorderThickness,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(16.dp)
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .padding(Dimens.PaddingMedium)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,

                            ) {

                            SpoolHeadingText(
                                text = stringResource(Res.string.heading_nozzle).uppercase(),
                                icon = Icons.Outlined.Bathtub,
                                iconTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                                textColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            )
                        }
                        Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
                        Text(
                            text = "${nozzleTemp}°C",
                            color = if (nozzleTemp <= 0) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(Dimens.PaddingMedium))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .weight(1f)
                        .clip(shape = RoundedCornerShape(16.dp))
                        .background(color = MaterialTheme.colorScheme.surface)
                        .border(
                            width = Dimens.BorderThickness,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(16.dp)
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .padding(Dimens.PaddingMedium)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,

                            ) {
                            SpoolHeadingText(
                                text = stringResource(Res.string.heading_bed).uppercase(),
                                icon = Icons.Outlined.Apps,
                                iconTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                                textColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            )
                        }
                        Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
                        Text(
                            text = "${bedTemp}°C",
                            color = if (bedTemp <= 0) {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NotesCard(
    note: String,
    modifier: Modifier = Modifier
) {
    Card(
        elevation = CardDefaults.cardElevation(Dimens.CardElevation / 2),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = modifier
            .padding(Dimens.PaddingMedium)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = Dimens.PaddingMedium,
                    vertical = Dimens.PaddingMedium
                )
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                SpoolHeadingText(
                    text = stringResource(Res.string.heading_note),
                    icon = Icons.AutoMirrored.Outlined.Notes
                )
            }
            Spacer(modifier = Modifier.height(Dimens.HeightOrWidth))
            Text(
                text = note,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .fillMaxWidth()
            )
        }
    }
}


