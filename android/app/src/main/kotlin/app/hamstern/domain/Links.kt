package app.hamstern.domain

import java.net.URI

private val URL_IN_TEXT = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
private const val MAX_URL = 2000

/** Ergänzt fehlendes "https://". null, wenn es keine Web-Adresse ist, damit die App nie etwas anderes öffnet. */
fun parseUrl(text: String): String? {
    val raw = text.trim()
    if (raw.isEmpty() || raw.length > MAX_URL || raw.any { it.isWhitespace() }) return null
    val full = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
    return full.takeIf { '.' in hostOf(it).orEmpty().trim('.') }
}

/** "amazon.de" aus einem Link. */
fun hostOf(url: String): String? = runCatching { URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.")

/** Ein geteiltes Produkt: Name und Link. */
data class SharedLink(val name: String, val url: String)

/** Erkennt "Name des Produkts https://…", wie Shops es teilen. Eine Liste mit einem Link darin ist keins. */
fun parseSharedLink(text: String): SharedLink? {
    val match = URL_IN_TEXT.findAll(text).singleOrNull() ?: return null
    val url = parseUrl(match.value.trimEnd('.', ',', ')', '"', '“')) ?: return null
    val lines = text.replace(match.value, " ").lines().map { it.trim().trim('"', '„', '“', ':', '-', ' ') }.filter { it.isNotEmpty() }.distinct()
    if (lines.size > 2) return null
    return SharedLink(lines.maxByOrNull { it.length }.orEmpty().take(120), url)
}

private val ASSISTANTS = setOf("claude.ai", "chatgpt.com", "chat.openai.com", "gemini.google.com", "g.co", "share.gemini.google")

/** Ein Link auf einen Chat statt des Textes. Hamstern ruft ihn nicht ab. */
fun isChatLink(url: String) = hostOf(url) in ASSISTANTS
