package app.hamstern.data

import app.hamstern.domain.normalize
import app.hamstern.domain.otherNames
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Was die Ketten führen, angenommenes eingeschlossen: Kennung der Kette, dazu die Vergleichsformen der Produktnamen. */
class Assortments(val byChain: Map<String, Set<String>>, private val aliases: Map<String, List<String>> = emptyMap()) {
    /** Ketten, die einen Artikel führen. Leer bei Unbekanntem. */
    fun carriers(name: String): Set<String> {
        val key = normalize(name)
        val names = if (byChain.values.any { key in it }) listOf(key) else otherNames(key, aliases)
        return byChain.filterValues { stock -> names.any { it in stock } }.keys
    }

    @Serializable
    private data class File(val aliases: Map<String, List<String>>, val chains: List<Shop>)

    @Serializable
    private data class Shop(@SerialName("chain_id") val chainId: String, val found: List<String>, val assumed: List<String>)

    companion object {
        /** Die Startketten. Die Datei ist dieselbe wie auf der Webseite des Servers, WebCatalogTest achtet darauf. */
        val start: Assortments by lazy {
            val text = Assortments::class.java.getResource("/sortiment.json")!!.readText()
            val file = Json { ignoreUnknownKeys = true }.decodeFromString<File>(text)
            Assortments(
                file.chains.associate { shop -> shop.chainId to (shop.found + shop.assumed).mapTo(mutableSetOf(), ::normalize) },
                file.aliases.entries.associate { (name, names) -> normalize(name) to names.map(::normalize) },
            )
        }
    }
}
