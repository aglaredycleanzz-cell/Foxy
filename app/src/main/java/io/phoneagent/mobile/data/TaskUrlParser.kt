package io.phoneagent.mobile.data

import java.net.URI

/**
 * Extracts one safe web URL from a task title.
 * Only absolute HTTP(S) URLs with a host and no embedded credentials are accepted.
 */
object TaskUrlParser {
    private val urlPattern = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
    private const val TRAILING_PUNCTUATION = ".,!?;:)]}»،؟"

    fun extractHttpUrl(text: String): String? {
        val candidate = urlPattern.find(text)?.value
            ?.trimEnd { it in TRAILING_PUNCTUATION }
            ?: return null

        return runCatching {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase()
            if (scheme !in setOf("http", "https")) return@runCatching null
            if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return@runCatching null
            uri.normalize().toASCIIString()
        }.getOrNull()
    }
}
