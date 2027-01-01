package com.aadil.spool.ui.screens.fitcheck

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.aadil.spool.feature.dashboard.PrintAttemptReview
import com.aadil.spool.core.model.MatchStockStatus
import com.aadil.spool.core.model.hasRecordedPrice
import com.aadil.spool.core.model.materialCost
import com.aadil.spool.data.entity.PrintAttempt
import com.aadil.spool.ui.components.SpoolButton
import com.aadil.spool.ui.components.SpoolInputDialog
import com.aadil.spool.ui.components.SpoolOutlinedTextField
import com.aadil.spool.ui.theme.Dimens
import com.aadil.spool.utils.recordedPrice
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.*

@Composable
internal fun PrintAttemptCard(
    attempt: PrintAttempt, title: String, busy: Boolean, review: PrintAttemptReview?,
    onTitleChange: (String) -> Unit, onSaveTitle: () -> Unit,
    onStart: (Boolean) -> Unit, onCancel: () -> Unit, onOutcome: (Boolean) -> Unit,
) {
    var tightAcknowledged by rememberSaveable(attempt.id) { mutableStateOf(false) }
    var cancelling by rememberSaveable(attempt.id) { mutableStateOf(false) }
    val snapshot = attempt.snapshot()
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(Dimens.PaddingMedium), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
            Text(stringResource(if (attempt.state == PrintAttempt.TRACKING) Res.string.print_tracking else Res.string.print_review),
                style = MaterialTheme.typography.titleMedium)
            if (snapshot != null) {
                Text(stringResource(Res.string.match_roll_title, snapshot.brand, snapshot.material), style = MaterialTheme.typography.titleSmall)
                Text(snapshot.color, style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(Res.string.match_roll_label, attempt.spoolUuid), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.print_job_reserve, attempt.grams, attempt.reserve), style = MaterialTheme.typography.bodyMedium)
            val cost = snapshot?.takeIf { hasRecordedPrice(it.price, it.priceKnown) }
                ?.let { materialCost(it.price, it.totalWeight, attempt.grams.toDouble()) }
                ?.recordedPrice(snapshot?.currency, true) ?: stringResource(Res.string.price_unknown)
            Text(stringResource(Res.string.fit_check_estimated_cost, cost), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.print_local_only), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (review?.changed == true) Text(stringResource(Res.string.print_changed),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            review?.available?.let { Text(stringResource(Res.string.print_available, it), style = MaterialTheme.typography.bodyMedium) }
            review?.balance?.let {
                Text(stringResource(Res.string.print_after_job, it.remainingGrams), style = MaterialTheme.typography.bodyMedium)
            }
            if (attempt.state == PrintAttempt.DRAFT) {
                SpoolOutlinedTextField(value = title, onValueChange = onTitleChange,
                    label = stringResource(Res.string.print_title), leadingIcon = Icons.Outlined.Edit,
                    enabled = !busy, isError = title.isBlank())
                if (title != attempt.title) TextButton(onClick = onSaveTitle, enabled = !busy && title.isNotBlank()) {
                    Text(stringResource(Res.string.print_save_title))
                }
                if (review?.balance?.status == MatchStockStatus.TIGHT) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = tightAcknowledged, onCheckedChange = { tightAcknowledged = it }, enabled = !busy)
                    Text(stringResource(Res.string.print_allow_tight), style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f))
                }
                SpoolButton(text = stringResource(Res.string.print_start_tracking), enabled = !busy && title.isNotBlank() && review?.changed == false &&
                        (review.balance?.status != MatchStockStatus.TIGHT || tightAcknowledged),
                    onClick = { onStart(tightAcknowledged) })
            } else {
                Text(attempt.title, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(Res.string.print_held, attempt.grams), style = MaterialTheme.typography.bodyMedium)
                SpoolButton(text = stringResource(Res.string.print_completed), enabled = !busy, onClick = { onOutcome(false) })
                TextButton(onClick = { onOutcome(true) }, enabled = !busy) { Text(stringResource(Res.string.print_failed_partial)) }
            }
            TextButton(onClick = { cancelling = true }, enabled = !busy) {
                Text(stringResource(Res.string.print_cancel_unused))
            }
        }
    }
    if (cancelling) SpoolInputDialog(onDismissRequest = { if (!busy) cancelling = false },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
                Text(stringResource(Res.string.print_cancel_unused), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(Res.string.print_cancel_explanation), style = MaterialTheme.typography.bodyMedium)
                if (attempt.state == PrintAttempt.TRACKING) TextButton(onClick = { cancelling = false; onOutcome(true) }, enabled = !busy) {
                    Text(stringResource(Res.string.print_record_consumed))
                }
            }
        }, confirmButton = {
            TextButton(onClick = { cancelling = false; onCancel() }, enabled = !busy) {
                Text(stringResource(Res.string.print_confirm_unused))
            }
        }, dismissButton = {
            TextButton(onClick = { cancelling = false }, enabled = !busy) { Text(stringResource(Res.string.btn_cancel)) }
        })
}
