package com.aadil.spool.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.aadil.spool.ui.theme.Dimens

// Keep the scrollable body usable in landscape when the keyboard reduces window height.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpoolInputDialog(
    onDismissRequest: () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismissRequest) {
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(Dimens.PaddingSmall), verticalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall)) {
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) { text() }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.PaddingSmall, Alignment.End)) {
                    dismissButton()
                    confirmButton()
                }
            }
        }
    }
}
