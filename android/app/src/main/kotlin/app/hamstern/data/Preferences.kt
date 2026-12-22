package app.hamstern.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Laufender Einkauf. Bleibt erhalten, wenn Android die App zwischendurch beendet. */
@Serializable
data class ShoppingSession(
    val startedAt: Timestamp,
    val chainId: String? = null,
    val storeId: String? = null,
    val categoryIds: Set<String> = emptySet(),
    /** Läuft gerade eine Aufnahme, steht hier ihre ID. */
    val walkId: String? = null,
    val currentZoneId: String? = null,
    val visitedStopovers: Set<String> = emptySet(),
    /** Auch zeigen, was für andere Läden notiert ist und hier noch nie gekauft wurde. */
    val showUnknown: Boolean = false,
)

/** Gekoppelte Geräte. Jeder Schlüssel gilt für alle, die denselben QR-Code gescannt haben. */
@Serializable
data class Links(
    /** 32 Bytes, Base64. */
    val keys: Set<String> = emptySet(),
    val peers: List<Peer> = emptyList(),
)

@Serializable
data class Peer(val personId: String, val name: String, val lastSync: Timestamp)

/** Gerätebezogene Werte, die nicht zum Server gehören. */
class Preferences(context: Context) {
    private val prefs = context.getSharedPreferences("hamstern", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _meId = MutableStateFlow(prefs.getString(ME, null))
    val meId: StateFlow<String?> = _meId

    private val _session = MutableStateFlow(
        prefs.getString(SESSION, null)?.let { runCatching { json.decodeFromString<ShoppingSession>(it) }.getOrNull() },
    )
    val session: StateFlow<ShoppingSession?> = _session

    fun setMe(id: String) {
        prefs.edit { putString(ME, id) }
        _meId.value = id
    }

    fun setSession(session: ShoppingSession?) {
        prefs.edit { if (session == null) remove(SESSION) else putString(SESSION, json.encodeToString(session)) }
        _session.value = session
    }

    private val _links = MutableStateFlow(
        prefs.getString(LINKS, null)?.let { runCatching { json.decodeFromString<Links>(it) }.getOrNull() } ?: Links(),
    )
    val links: StateFlow<Links> = _links

    @Synchronized
    fun updateLinks(change: (Links) -> Links) {
        val links = change(_links.value)
        prefs.edit { putString(LINKS, json.encodeToString(links)) }
        _links.value = links
    }

    private companion object {
        const val LINKS = "links"
        const val ME = "me_id"
        const val SESSION = "session"
    }
}
