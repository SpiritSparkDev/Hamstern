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
)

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

    private companion object {
        const val ME = "me_id"
        const val SESSION = "session"
    }
}
