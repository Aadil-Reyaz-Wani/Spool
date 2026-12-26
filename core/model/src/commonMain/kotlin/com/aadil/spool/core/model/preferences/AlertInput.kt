package com.aadil.spool.core.model.preferences

/** External links must be ordinary web destinations, without embedded credentials. */
fun safeReorderUrl(value: String?): String? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (text.any { it.isWhitespace() || it.code < 32 } || '\\' in text) return null
    val authority = Regex("^https?://([^/?#]+)(?:[/?#].*)?$", RegexOption.IGNORE_CASE)
        .matchEntire(text)?.groupValues?.get(1) ?: return null
    if ('@' in authority || '%' in authority) return null
    val host = authority.substringBefore(':')
    if (host.isBlank() || !host.all { it.isLetterOrDigit() || it == '.' || it == '-' } ||
        host.startsWith('.') || host.endsWith('.') || ".." in host) return null
    val port = authority.substringAfter(':', "")
    if (':' in authority && (port.toIntOrNull()?.let { it in 1..65535 } != true)) return null
    return text
}
