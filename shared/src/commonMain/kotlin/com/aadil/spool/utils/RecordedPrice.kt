package com.aadil.spool.utils

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import spool.shared.generated.resources.*

/** Historical money uses its saved currency, never the user's current default. */
@Composable
fun Double.recordedPrice(currencyCode: String?, priceKnown: Boolean? = null): String = if (!com.aadil.spool.core.model.hasRecordedPrice(this, priceKnown)) {
    stringResource(Res.string.price_unknown)
} else if (this == 0.0) {
    stringResource(Res.string.price_free)
} else if (currencyCode == null) {
    stringResource(Res.string.recorded_price_unknown, formatAsCurrency("").trim())
} else {
    stringResource(Res.string.recorded_price_known, formatAsCurrency(currencyCode), currencyCode)
}
