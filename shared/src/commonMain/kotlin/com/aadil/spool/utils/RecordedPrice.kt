package com.aadil.spool.utils

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.*

/** Historical money uses its saved currency, never the user's current default. */
@Composable
fun Double.recordedPrice(currencyCode: String?): String = if (currencyCode == null) {
    stringResource(Res.string.recorded_price_unknown, formatAsCurrency("").trim())
} else {
    stringResource(Res.string.recorded_price_known, formatAsCurrency(currencyCode), currencyCode)
}
