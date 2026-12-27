package com.aadil.spool.core.model

expect fun defaultCurrencyCode(): String

fun isValidRecordedCurrency(code: String?): Boolean =
    code == null || (code.length == 3 && code.all { it in 'A'..'Z' })
