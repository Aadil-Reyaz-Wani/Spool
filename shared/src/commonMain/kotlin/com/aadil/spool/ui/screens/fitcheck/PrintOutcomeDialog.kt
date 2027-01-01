package com.aadil.spool.ui.screens.fitcheck

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.aadil.spool.core.model.hasRecordedPrice
import com.aadil.spool.core.model.materialCost
import com.aadil.spool.core.model.parseMatchGrams
import com.aadil.spool.data.entity.PrintAttempt
import com.aadil.spool.feature.dashboard.PrintActionError
import com.aadil.spool.feature.dashboard.PrintOutcomeDraft
import com.aadil.spool.ui.components.SpoolButton
import com.aadil.spool.ui.components.SpoolInputDialog
import com.aadil.spool.ui.components.SpoolOutlinedTextField
import com.aadil.spool.ui.theme.Dimens
import com.aadil.spool.utils.recordedPrice
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.*

@Composable
internal fun PrintOutcomeDialog(
    draft: PrintOutcomeDraft, attempt: PrintAttempt?, busy: Boolean, error: PrintActionError?,
    onGrams: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit,
) {
    SpoolInputDialog(onDismissRequest = { if (!busy) onDismiss() }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
            Text(stringResource(if (draft.failed) Res.string.print_failed_partial else Res.string.print_completed),
                style = MaterialTheme.typography.titleMedium)
            Text(attempt?.title.orEmpty(), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(if (draft.failed) Res.string.print_failed_explanation else Res.string.print_completed_explanation),
                style = MaterialTheme.typography.bodyMedium)
            SpoolOutlinedTextField(value = draft.grams, onValueChange = onGrams,
                label = stringResource(Res.string.print_actual_grams), leadingIcon = Icons.Outlined.Scale,
                enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = draft.grams.isNotBlank() && !draft.valid, supportingText = stringResource(Res.string.print_actual_invalid))
            val snapshot = attempt?.snapshot()
            val actual = parseMatchGrams(draft.grams, allowZero = draft.failed)?.toDouble()
            val cost = if (actual != null && snapshot != null && hasRecordedPrice(snapshot.price, snapshot.priceKnown))
                materialCost(snapshot.price, snapshot.totalWeight, actual) else null
            val price = cost?.recordedPrice(snapshot?.currency, true) ?: stringResource(Res.string.price_unknown)
            Text(stringResource(Res.string.fit_check_estimated_cost, price), style = MaterialTheme.typography.bodySmall)
            if (error != null) Text(stringResource(if (error == PrintActionError.STORAGE) Res.string.print_storage_error else Res.string.print_outcome_conflict),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton(onClick = onSave, enabled = !busy && draft.valid) { Text(stringResource(Res.string.print_save_outcome)) }
    }, dismissButton = {
        TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(Res.string.btn_cancel)) }
    })
}

@Composable
internal fun PrintReceiptCard(receipt: PrintAttempt, rollAvailable: Boolean, onSpool: (String) -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(Dimens.PaddingMedium), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
            Text(stringResource(if (receipt.state == PrintAttempt.FAILED) Res.string.print_failed else Res.string.print_completed),
                style = MaterialTheme.typography.titleMedium)
            Text(receipt.title, style = MaterialTheme.typography.titleSmall)
            Text(stringResource(Res.string.print_receipt_usage, receipt.actualGrams.orEmpty()), style = MaterialTheme.typography.bodyMedium)
            val price = receipt.actualCost?.recordedPrice(receipt.snapshot()?.currency, true) ?: stringResource(Res.string.price_unknown)
            Text(stringResource(Res.string.print_recorded_cost, price), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(if (receipt.usageUuid == null) Res.string.print_zero_failure else Res.string.print_receipt_history),
                style = MaterialTheme.typography.bodySmall)
            if (rollAvailable) {
                TextButton(onClick = { onSpool(receipt.id) }) { Text(stringResource(Res.string.match_view_roll)) }
            } else {
                Text(stringResource(Res.string.print_receipt_roll_unavailable),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
