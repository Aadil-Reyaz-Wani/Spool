package com.aadil.spool.notifications

import androidx.compose.runtime.Composable

@Composable
expect fun rememberNotificationPermissionRequest(onResult: (Boolean) -> Unit): () -> Unit
