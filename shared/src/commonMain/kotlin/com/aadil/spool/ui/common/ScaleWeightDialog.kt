package com.aadil.spool.ui.common

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LineWeight
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.Res
import spool.shared.generated.resources.btn_cancel
import spool.shared.generated.resources.heading_weigh_in
import spool.shared.generated.resources.hint_total_wight
import spool.shared.generated.resources.weigh_in_apply
import spool.shared.generated.resources.weigh_in_custom_tare
import spool.shared.generated.resources.weigh_in_hint
import spool.shared.generated.resources.weigh_in_low_warning
import spool.shared.generated.resources.weigh_in_remaining
import spool.shared.generated.resources.weigh_in_scale_reading
import spool.shared.generated.resources.weigh_in_stored
import spool.shared.generated.resources.weigh_in_tare
import spool.shared.generated.resources.weigh_in_mark_empty
import spool.shared.generated.resources.weigh_in_preset_approximate
import com.aadil.spool.core.model.SpoolLists
import com.aadil.spool.core.model.computeRemainingWeight
import com.aadil.spool.core.model.isWeighInSuspicious
import com.aadil.spool.core.model.toParseLocalizedDouble
import com.aadil.spool.ui.components.SpoolDropDownMenu
import com.aadil.spool.ui.components.SpoolInputDialog
import com.aadil.spool.ui.components.SpoolHeadingText
import com.aadil.spool.ui.components.SpoolOutlinedTextField
import com.aadil.spool.ui.theme.Dimens

@Composable
fun ScaleWeightDialog(
    initialTareGrams: Double,
    onTareChange: (Double) -> Unit,
    onApply: (remainingGrams: Double, tareGrams: Double) -> Unit,
    onDismiss: () -> Unit,
    expectedRemainingGrams: Double? = null,
    onMeasurement: ((Double, Double, Boolean) -> Unit)? = null,
    dismissAfterApply: Boolean = true,
    busy: Boolean = false,
    errorMessage: String? = null,
) {
    val presets = SpoolLists.emptySpoolWeights
    val matchedPreset = presets.firstOrNull { it.grams == initialTareGrams }
    var selectedTareName by rememberSaveable { mutableStateOf(matchedPreset?.name ?: SpoolLists.CUSTOM_TARE_LABEL) }
    var customTare by rememberSaveable {
        mutableStateOf(if (matchedPreset == null) initialTareGrams.toWeightText() else "")
    }
    var gross by rememberSaveable { mutableStateOf("") }

    val isCustom = selectedTareName == SpoolLists.CUSTOM_TARE_LABEL
    val tareGrams = if (isCustom) {
        customTare.toParseLocalizedDouble()
    } else {
        presets.firstOrNull { it.name == selectedTareName }?.grams ?: 0.0
    }
    val remaining = tareGrams?.let { tare -> gross.toParseLocalizedDouble()?.let { computeRemainingWeight(it, tare) } }

    SpoolInputDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // The heading scrolls with inputs instead of consuming the keyboard's remaining space.
                SpoolHeadingText(stringResource(Res.string.heading_weigh_in), Icons.Outlined.Scale,
                    modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(Dimens.PaddingSmall))
                if (errorMessage != null) Text(errorMessage, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                SpoolOutlinedTextField(
                    value = gross,
                    onValueChange = { gross = it },
                    label = stringResource(Res.string.weigh_in_scale_reading),
                    placeholder = stringResource(Res.string.hint_total_wight),
                    leadingIcon = Icons.Outlined.MonitorWeight,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Spacer(modifier = Modifier.height(Dimens.PaddingTiny))
                SpoolDropDownMenu(
                    value = selectedTareName,
                    onValueChange = { name ->
                        selectedTareName = name
                    },
                    label = stringResource(Res.string.weigh_in_tare),
                    leadingIcon = Icons.Outlined.LineWeight,
                    options = presets.map { it.name } + SpoolLists.CUSTOM_TARE_LABEL
                )
                if (!isCustom) Text(
                    text = stringResource(Res.string.weigh_in_preset_approximate),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isCustom) {
                    SpoolOutlinedTextField(
                        value = customTare,
                        onValueChange = { value ->
                            customTare = value
                        },
                        label = stringResource(Res.string.weigh_in_custom_tare),
                        leadingIcon = Icons.Outlined.LineWeight,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Spacer(modifier = Modifier.height(Dimens.PaddingMedium))
                Text(
                    text = if (remaining != null) {
                        stringResource(Res.string.weigh_in_remaining, remaining.toWeightText())
                    } else {
                        stringResource(Res.string.weigh_in_hint)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                if (expectedRemainingGrams != null) {
                    Spacer(modifier = Modifier.height(Dimens.PaddingTiny))
                    Text(
                        text = stringResource(Res.string.weigh_in_stored, expectedRemainingGrams.toWeightText()),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (remaining != null && isWeighInSuspicious(expectedRemainingGrams, remaining)) {
                        Spacer(modifier = Modifier.height(Dimens.PaddingTiny))
                        Text(
                            text = stringResource(
                                Res.string.weigh_in_low_warning,
                                (expectedRemainingGrams - remaining).toWeightText(),
                                expectedRemainingGrams.toWeightText()
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    if (remaining != null && tareGrams != null) {
                        onTareChange(tareGrams)
                        if (onMeasurement != null) onMeasurement(remaining, tareGrams, !isCustom)
                        else onApply(remaining, tareGrams)
                    }
                    if (dismissAfterApply) onDismiss()
                },
                enabled = remaining != null && !busy,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Scale,
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.IconSmall)
                )
                Spacer(modifier = Modifier.width(Dimens.PaddingSmall))
                Text(
                    text = stringResource(if (remaining == 0.0) Res.string.weigh_in_mark_empty else Res.string.weigh_in_apply),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(
                    text = stringResource(Res.string.btn_cancel),
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }
    )
}

internal fun Double.toWeightText(): String =
    if (this % 1.0 == 0.0) this.toLong().toString() else this.toString()
