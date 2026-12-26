package com.aadil.spool.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import org.jetbrains.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.*
import com.aadil.spool.feature.details.PrintObjectUiState
import com.aadil.spool.ui.theme.Dimens


@Composable
fun DeleteConfirmationAlertDialog(
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    message: String = stringResource(Res.string.confirm_deletion_body),
) {
    AlertDialog(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium
            ),
        shape = MaterialTheme.shapes.medium,
        onDismissRequest = {
            onDismiss()
        },
        icon = {
            Icon(
                Icons.Outlined.DeleteSweep,
                null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(Dimens.IconLarge)
            )

        },
        title = {
            Text(
                text = stringResource(Res.string.confirm_deletion_title),
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Box(
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()

                )
            }

        },
        confirmButton = {
            FilledTonalButton(
                onClick = onConfirmDelete,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.btn_delete),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss
            ) {
                Text(
                    text = stringResource(Res.string.btn_cancel),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    )
}


@Composable
fun InputAlertDialog(
    uiState: PrintObjectUiState,
    onGramsUsedValueChange: (String) -> Unit,
    onPrintTitleValueChange: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onDismissRequest: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    isPrintErrorState: String?,
    modifier: Modifier = Modifier
) {
    AlertDialog(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium
            ),
        shape = MaterialTheme.shapes.medium,
        text = {
            // Keep the heading with the fields so short landscape/IME windows can scroll it.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall),
            ) {
                Text(
                    text = stringResource(Res.string.dialog_deduct_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SpoolOutlinedTextField(
                    value = uiState.gramsUsed,
                    onValueChange = onGramsUsedValueChange,
                    label = stringResource(Res.string.label_deduct_weight),
                    placeholder = stringResource(Res.string.hint_total_wight),
                    leadingIcon = Icons.Outlined.MonitorWeight,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = isPrintErrorState != null,
                    supportingText = isPrintErrorState
                )

                SpoolOutlinedTextField(
                    value = uiState.printTitle,
                    onValueChange = onPrintTitleValueChange,
                    label = stringResource(Res.string.label_print_title),
                    placeholder = stringResource(Res.string.hint_print_title),
                    leadingIcon = Icons.Outlined.Description,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    isError = isPrintErrorState != null,
                    supportingText = isPrintErrorState

                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.check_failure),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = Dimens.RegularTextSize)
                    )

                    Switch(
                        checked = uiState.isFailed,
                        onCheckedChange = onCheckedChange,
                    )
                }
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    onConfirm(uiState.gramsUsed)
                },
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Print,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.dialog_deduct_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                }
            ) {
                Text(
                    text = stringResource(Res.string.btn_cancel),
                    color = MaterialTheme.colorScheme.onBackground,


                    )
            }
        }
    )
}

//@Preview
//@Composable
//private fun InsertDialogPrev() {
//    InputAlertDialog(
//        uiState = PrintObjectUiState(),
//        onGramsUsedValueChange = {},
//        onPrintTitleValueChange = {},
//        onConfirm = {},
//        onDismissRequest = {},
//        onCheckedChange = {},
//        isPrintErrorState = "",
//    )
//}