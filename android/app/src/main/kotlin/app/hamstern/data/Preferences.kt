package app.hamstern.data

import android.content.Context
import androidx.core.content.edit
import app.hamstern.domain.OverviewStyle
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
    val tripId: String? = null,
    /** Hier und heute nicht zu bekommen. */
    val notFound: Set<String> = emptySet(),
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

/** Anmeldung am eigenen Server. Ohne [refreshToken] ist sie abgelaufen und braucht wieder das Passwort. */
@Serializable
data class ServerAccount(
    val url: String,
    val email: String,
    val accessToken: String?,
    val refreshToken: String?,
    val expiresAt: Timestamp,
    val lastSync: Timestamp? = null,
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

    private val _server = MutableStateFlow(
        prefs.getString(SERVER, null)?.let { runCatching { json.decodeFromString<ServerAccount>(it) }.getOrNull() },
    )
    val server: StateFlow<ServerAccount?> = _server

    @Synchronized
    fun updateServer(change: (ServerAccount?) -> ServerAccount?) {
        val account = change(_server.value)
        prefs.edit { if (account == null) remove(SERVER) else putString(SERVER, json.encodeToString(account)) }
        _server.value = account
    }

    private val _off = MutableStateFlow(
        prefs.getStringSet(OFF, null).orEmpty().mapNotNullTo(mutableSetOf<Feature>()) { name -> Feature.entries.firstOrNull { it.name == name } }.toSet(),
    )

    /** Abgeschaltete Funktionen. Gespeichert wird, was aus ist, damit neue Funktionen von selbst an sind. */
    val off: StateFlow<Set<Feature>> = _off
    private val _features = MutableStateFlow(activeFeatures(_off.value))
    val features: StateFlow<Set<Feature>> = _features

    fun setFeatures(changed: Collection<Feature>, on: Boolean) {
        val off = if (on) _off.value - changed.toSet() else _off.value + changed
        prefs.edit { putStringSet(OFF, off.mapTo(mutableSetOf()) { it.name }) }
        _off.value = off
        _features.value = activeFeatures(off)
    }

    private val _snoozed = MutableStateFlow(
        prefs.getString(SNOOZED, null)?.let { runCatching { json.decodeFromString<Map<String, Long>>(it) }.getOrNull() }.orEmpty(),
    )

    /** Weggewischte Vorschläge: normalisierter Name und der Tag (epoch day), ab dem sie wiederkommen dürfen. */
    val snoozed: StateFlow<Map<String, Long>> = _snoozed

    fun snooze(key: String, untilDay: Long?) {
        val all = if (untilDay == null) _snoozed.value - key else _snoozed.value + (key to untilDay)
        prefs.edit { putString(SNOOZED, json.encodeToString(all)) }
        _snoozed.value = all
    }

    private val _overviewStyle = MutableStateFlow(
        prefs.getString(OVERVIEW, null)?.let { runCatching { json.decodeFromString<OverviewStyle>(it) }.getOrNull() } ?: OverviewStyle(),
    )

    /** Wie „Alle Artikel“ gruppiert und sortiert ist. */
    val overviewStyle: StateFlow<OverviewStyle> = _overviewStyle

    fun setOverviewStyle(style: OverviewStyle) {
        prefs.edit { putString(OVERVIEW, json.encodeToString(style)) }
        _overviewStyle.value = style
    }

    private val _backup = MutableStateFlow(
        prefs.getString(BACKUP, null)?.let { runCatching { json.decodeFromString<BackupState>(it) }.getOrNull() } ?: BackupState(),
    )
    val backup: StateFlow<BackupState> = _backup

    fun setBackup(state: BackupState) {
        prefs.edit { putString(BACKUP, json.encodeToString(state)) }
        _backup.value = state
    }

    private companion object {
        const val OFF = "features_off"
        const val SNOOZED = "snoozed"
        const val OVERVIEW = "overview"
        const val BACKUP = "backup"
        const val LINKS = "links"
        const val SERVER = "server"
        const val ME = "me_id"
        const val SESSION = "session"
    }
}
