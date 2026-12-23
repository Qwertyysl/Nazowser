package app.nazowser.ui

import android.net.Uri
import app.nazowser.core.Settings

private val scheme = Regex("^(https?|about|data|view-source):", RegexOption.IGNORE_CASE)
private val host = Regex("^(localhost|\\[[0-9a-f:]+]|\\d{1,3}(\\.\\d{1,3}){3}|([\\p{L}\\p{N}_-]+\\.)+[\\p{L}][\\p{L}\\p{N}-]+)(:\\d{1,5})?([/?#].*)?$", RegexOption.IGNORE_CASE)

/** What was typed as an address, or `null` when it is something to search for. */
fun asAddress(input: String): String? {
    val s = input.trim()
    return when {
        s.isEmpty() || s.any { it.isWhitespace() } -> null
        scheme.containsMatchIn(s) -> s
        !host.matches(s) -> null
        s.startsWith("localhost") || s.first().isDigit() && s.substringBefore('/').substringBefore(':').all { it.isDigit() || it == '.' } -> "http://$s"
        else -> "https://$s"
    }
}

fun toUrl(input: String): String = asAddress(input) ?: (Settings.now.search.url + Uri.encode(input.trim()))
