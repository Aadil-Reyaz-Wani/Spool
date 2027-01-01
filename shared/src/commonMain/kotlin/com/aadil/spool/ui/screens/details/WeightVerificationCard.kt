package com.aadil.spool.ui.screens.details

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aadil.spool.core.model.RollKind
import com.aadil.spool.core.model.SpoolLists
import com.aadil.spool.core.model.WeightReason
import com.aadil.spool.core.model.WeightSource
import com.aadil.spool.core.model.decodeWeightVerification
import com.aadil.spool.data.entity.Filament
import com.aadil.spool.feature.details.SpoolDetailsViewModel
import com.aadil.spool.ui.common.ScaleWeightDialog
import com.aadil.spool.ui.components.SpoolInputDialog
import com.aadil.spool.ui.components.SpoolButton
import com.aadil.spool.ui.components.SpoolHeadingText
import com.aadil.spool.ui.components.SpoolOutlinedTextField
import com.aadil.spool.ui.theme.Dimens
import com.aadil.spool.utils.formatToInternationalStandard
import com.aadil.spool.utils.toParseLocalizedDouble
import com.aadil.spool.utils.toReadableDate
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.*

@Composable
fun WeightVerificationCard(spool: Filament, viewModel: SpoolDetailsViewModel) {
    val record = decodeWeightVerification(spool.weightVerification)
    val mode by viewModel.weightDialog.collectAsStateWithLifecycle()
    val input by viewModel.weightInput.collectAsStateWithLifecycle()
    val busy by viewModel.weightBusy.collectAsStateWithLifecycle()
    val error by viewModel.weightError.collectAsStateWithLifecycle()
    Card(modifier = Modifier.fillMaxWidth().padding(Dimens.PaddingMedium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(Dimens.PaddingMedium), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
            SpoolHeadingText(stringResource(Res.string.weight_record_heading), Icons.Outlined.Scale)
            Text(stringResource(when (record?.kind) {
                RollKind.SINGLE -> Res.string.weight_single_roll
                RollKind.POOLED -> Res.string.weight_pooled_roll
                else -> Res.string.weight_unconfirmed_roll
            }), style = MaterialTheme.typography.bodyMedium)
            record?.measurement?.let { measurement ->
                val source = stringResource(when (measurement.source) {
                    WeightSource.NET -> Res.string.weight_source_net
                    WeightSource.SCALE_CUSTOM -> Res.string.weight_source_scale
                    WeightSource.SCALE_PRESET -> Res.string.weight_source_approximate
                })
                Text(stringResource(Res.string.weight_record_summary, measurement.netGrams.formatToInternationalStandard(),
                    measurement.at.toReadableDate(), source), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(when (measurement.reason) {
                    WeightReason.INITIAL -> Res.string.weight_reason_initial
                    WeightReason.CONFIRM -> Res.string.weight_reason_confirmed
                    WeightReason.CORRECTION -> Res.string.weight_reason_corrected
                    WeightReason.WEIGH -> Res.string.weight_reason_weighed
                    WeightReason.DRIED -> Res.string.weight_reason_dried
                }), style = MaterialTheme.typography.bodySmall)
                measurement.previousGrams?.let {
                    Text(stringResource(Res.string.weight_record_previous, it.formatToInternationalStandard()),
                        style = MaterialTheme.typography.bodySmall)
                }
                val gross = measurement.grossGrams
                val tare = measurement.tareGrams
                if (gross != null && tare != null) {
                    Text(stringResource(Res.string.weight_record_scale, gross.formatToInternationalStandard(),
                        tare.formatToInternationalStandard()), style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(stringResource(Res.string.weight_record_explanation), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (error) Text(stringResource(Res.string.weight_record_save_failed), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium)
            if (spool.archivedAt == null && spool.id != 0) SpoolButton(
                text = stringResource(Res.string.weight_record_check), icon = Icons.Outlined.Scale,
                onClick = { viewModel.beginWeightCheck(spool) }, enabled = !busy)
        }
    }
    if (mode == "choose" || mode == "net") {
        SpoolInputDialog(onDismissRequest = viewModel::dismissWeightCheck,
            text = {
                // Keep fields reachable when the keyboard leaves little dialog height.
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
                    SpoolHeadingText(stringResource(Res.string.weight_record_check), Icons.Outlined.Scale,
                        modifier = Modifier.semantics { heading() })
                    if (mode == "choose") {
                        Text(stringResource(Res.string.weight_identity_question), style = MaterialTheme.typography.bodyMedium)
                        SpoolButton(text = stringResource(Res.string.weight_confirm_one), enabled = !busy,
                            onClick = { viewModel.weightDialogMode("net") })
                        SpoolButton(text = stringResource(Res.string.weight_one_roll_scale), enabled = !busy,
                            onClick = { viewModel.weightDialogMode("scale") })
                        SpoolButton(text = stringResource(Res.string.weight_mark_pooled), enabled = !busy,
                            onClick = { viewModel.clarifyRoll(RollKind.POOLED) })
                        SpoolButton(text = stringResource(Res.string.weight_mark_uncertain), enabled = !busy,
                            onClick = { viewModel.clarifyRoll(RollKind.UNCONFIRMED) })
                        Text(stringResource(Res.string.weight_pooled_explanation), style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text(stringResource(Res.string.weight_net_explanation), style = MaterialTheme.typography.bodyMedium)
                        SpoolOutlinedTextField(value = input, onValueChange = viewModel::updateWeightInput,
                            label = stringResource(Res.string.label_current_weight), leadingIcon = Icons.Outlined.Scale,
                            enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        SpoolButton(text = stringResource(Res.string.weight_confirm_net),
                            enabled = !busy && input.toParseLocalizedDouble()?.let { it.isFinite() && it >= 0 } == true,
                            onClick = viewModel::confirmNetWeight)
                    }
                    if (error) Text(stringResource(Res.string.weight_record_save_failed), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {}, dismissButton = {
                TextButton(enabled = !busy, onClick = viewModel::dismissWeightCheck) { Text(stringResource(Res.string.btn_cancel)) }
            })
    }
    if (mode == "scale") ScaleWeightDialog(
        initialTareGrams = spool.lastWeighedTareGrams ?: SpoolLists.DEFAULT_TARE_GRAMS,
        onTareChange = {}, onApply = { _, _ -> }, onDismiss = viewModel::dismissWeightCheck,
        expectedRemainingGrams = spool.currentWeight, dismissAfterApply = false, busy = busy,
        errorMessage = if (error) stringResource(Res.string.weight_record_save_failed) else null,
        onMeasurement = { weight, tare, approximate ->
            viewModel.recordScaleWeight(weight, tare, approximate, confirmSingle = true)
        })

}
