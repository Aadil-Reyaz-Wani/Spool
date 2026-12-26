package com.aadil.spool.ui.screens.details

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aadil.spool.core.model.preferences.LowStockEvaluator
import com.aadil.spool.core.model.toParseLocalizedDouble
import com.aadil.spool.feature.details.LowStockAlertsViewModel
import com.aadil.spool.notifications.rememberNotificationPermissionRequest
import com.aadil.spool.ui.components.SpoolButton
import com.aadil.spool.ui.components.SpoolHeadingText
import com.aadil.spool.ui.components.SpoolHorizontalDivider
import com.aadil.spool.ui.components.SpoolOutlinedTextField
import com.aadil.spool.ui.theme.Dimens
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import spool.shared.generated.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LowStockAlertSheet(
    spoolId: Int,
    totalWeight: Double,
    showSheet: Boolean,
    onDismiss: () -> Unit,
) {
    if (!showSheet) return
    val viewModel: LowStockAlertsViewModel = koinViewModel(key = "stock-alert-$spoolId")
    val state by viewModel.state.collectAsStateWithLifecycle()
    var permissionDenied by rememberSaveable(spoolId) { mutableStateOf(false) }
    val requestPermission = rememberNotificationPermissionRequest { permissionDenied = !it }
    LaunchedEffect(spoolId) { viewModel.load(spoolId) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.PaddingMedium).padding(bottom = Dimens.PaddingMedium),
            verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                SpoolHeadingText(text = stringResource(Res.string.low_stock_alerts), icon = Icons.Outlined.Notifications)
                Switch(checked = state.enabled, enabled = state.loaded && !state.saving,
                    onCheckedChange = { viewModel.edit(enabled = it) })
            }
            SpoolHorizontalDivider(modifier = Modifier.padding(vertical = Dimens.PaddingSmall))
            Text(stringResource(Res.string.low_stock_effective_threshold,
                LowStockEvaluator.thresholdGrams(totalWeight, state.threshold.toParseLocalizedDouble()).toString().removeSuffix(".0")),
                style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.low_stock_delivery_note), style = MaterialTheme.typography.bodySmall)
            if (permissionDenied) Text(stringResource(Res.string.low_stock_permission_denied),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (state.enabled) {
                TextButton(onClick = requestPermission) { Text(stringResource(Res.string.low_stock_allow_notifications)) }
                SpoolOutlinedTextField(value = state.threshold, onValueChange = { viewModel.edit(threshold = it) },
                    isError = !state.thresholdValid, supportingText = stringResource(Res.string.low_stock_invalid_threshold),
                    label = stringResource(Res.string.low_stock_threshold_hint), leadingIcon = Icons.Outlined.Speed)
                SpoolOutlinedTextField(value = state.reorderUrl, onValueChange = { viewModel.edit(url = it) },
                    isError = !state.linkValid, supportingText = stringResource(Res.string.low_stock_invalid_link),
                    label = stringResource(Res.string.low_stock_reorder_url),
                    placeholder = stringResource(Res.string.low_stock_reorder_url_placeholder), leadingIcon = Icons.Outlined.Link)
                if (state.reorderUrl.isNotBlank() && state.linkValid) {
                    Text(state.reorderUrl.trim(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state.error) {
                Text(stringResource(Res.string.low_stock_save_failed), color = MaterialTheme.colorScheme.error)
                if (!state.loaded) TextButton(onClick = { viewModel.load(spoolId) }) { Text(stringResource(Res.string.analytics_retry)) }
            }
            SpoolButton(text = stringResource(Res.string.action_save), icon = Icons.Outlined.Save,
                contentDescription = stringResource(Res.string.action_save),
                onClick = viewModel::save, enabled = state.loaded && !state.saving && state.thresholdValid && state.linkValid,
                modifier = Modifier.fillMaxWidth())
            if (state.saved) Text(stringResource(Res.string.low_stock_saved), style = MaterialTheme.typography.bodySmall)
        }
    }
}
