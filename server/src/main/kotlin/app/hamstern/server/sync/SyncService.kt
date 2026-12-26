package app.hamstern.server.sync

import app.hamstern.server.api.ApiException
import app.hamstern.server.api.badRequest
import app.hamstern.server.db.Db
import app.hamstern.server.db.exec
import app.hamstern.server.db.query
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

const val EXPORT_FORMAT = "hamstern-export"
const val EXPORT_VERSION = 1

/**
 * Führt den JSON-Export der App mit dem Bestand zusammen und gibt den gemeinsamen Stand zurück, im selben Format.
 * Die Regeln sind dieselben wie zwischen zwei Handys (Transfer.merge in der App), siehe docs/schema/README.md.
 */
class SyncService(private val db: Db) {
    private val log = LoggerFactory.getLogger(SyncService::class.java)

    suspend fun revision(userId: UUID): Long = db.sql {
        query("SELECT s.revision FROM space s JOIN space_member m ON m.space_id = s.id WHERE m.user_id = ?", userId) { it.getLong(1) }.singleOrNull() ?: 0
    }

    suspend fun sync(userId: UUID, text: String): JsonObject {
        val document = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        if (document?.text("format") != EXPORT_FORMAT) throw badRequest("invalid_export", "Das sind keine Hamstern-Daten")
        if ((document["version"] as? JsonPrimitive)?.intOrNull != EXPORT_VERSION) {
            throw badRequest("unsupported_version", "App und Server passen nicht zusammen. Bitte beide aktualisieren.")
        }
        val incoming = document["tables"] as? JsonObject ?: throw badRequest("invalid_export", "Das sind keine Hamstern-Daten")
        return try {
            db.sql {
                val space = lockSpace(userId)
                val changed = merge(space.id, incoming)
                // Merkt sich, wer das ist, damit Einträge von Assistenten den richtigen Namen tragen.
                val me = uuidOrNull(document.text("me_id"))
                if (me != null && me != space.personId) {
                    exec("UPDATE space_member SET person_id = ? WHERE user_id = ? AND EXISTS (SELECT 1 FROM person WHERE space_id = ? AND id = ?)", me, userId, space.id, me)
                }
                export(space.id, if (changed) bumpRevision(space.id) else space.revision, me ?: space.personId)
            }
        } catch (e: SQLException) {
            // Klasse 22 und 23: Werte, die nicht in die Spalten passen oder eine Regel verletzen.
            if (e.sqlState?.take(2) !in setOf("22", "23", "21")) throw e
            log.warn("Abgleich abgelehnt, SQLSTATE {}", e.sqlState)
            throw ApiException(HttpStatusCode.UnprocessableEntity, "invalid_data", "Der Server konnte die Daten nicht übernehmen")
        }
    }

    private fun Connection.merge(space: UUID, incoming: JsonObject): Boolean {
        val known = HashMap<String, MutableSet<String>>()
        val updated = HashMap<String, Set<String>>()
        var changed = false
        for (table in SYNC_TABLES) {
            val rows = (incoming[table.name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.takeIf { row -> isShared(table, row) } }
            val single = table.keys.singleOrNull()
            val ids = if (single == null) mutableSetOf() else query("SELECT $single::text FROM ${table.name} WHERE space_id = ?", space) { it.getString(1) }.toMutableSet()
            known[table.name] = ids
            if (single != null) rows.mapNotNullTo(ids) { it.text(single)?.lowercase() }
            val clean = rows.mapNotNull { clean(table, it, known) }
            // Weggefallene Zeilen dürfen auch nicht als Ziel gelten.
            if (single != null && clean.size < rows.size) {
                ids.clear()
                query("SELECT $single::text FROM ${table.name} WHERE space_id = ?", space) { it.getString(1) }.let(ids::addAll)
                clean.mapNotNullTo(ids) { it.text(single)?.lowercase() }
            }
            if (table.parent != null) {
                val parents = updated.getValue(table.refs.first().table)
                if (parents.isEmpty()) continue
                exec("DELETE FROM ${table.name} WHERE space_id = ? AND ${table.parent}::text = ANY (?)", space, parents.toTypedArray())
                insert(table, space, clean.filter { it.text(table.parent)?.lowercase() in parents }, "")
                continue
            }
            val conflict = if (table.name == "household_member") {
                "ON CONFLICT DO NOTHING"
            } else {
                val columns = columnsOf(table.name).filter { it != "space_id" && it !in table.keys }
                "ON CONFLICT (space_id, ${table.keys.single()}) DO UPDATE SET ${columns.joinToString { "$it = excluded.$it" }} " +
                    "WHERE ${table.name}.updated_at < excluded.updated_at"
            }
            val written = insert(table, space, clean, conflict)
            updated[table.name] = written
            if (written.isNotEmpty()) changed = true
        }
        return changed
    }

    /** Gibt die Schlüssel der Zeilen zurück, die neu oder jünger waren. */
    private fun Connection.insert(table: SyncTable, space: UUID, rows: List<JsonObject>, conflict: String): Set<String> {
        if (rows.isEmpty()) return emptySet()
        val columns = columnsOf(table.name).filter { it != "space_id" }.joinToString()
        return query(
            "INSERT INTO ${table.name} (space_id, $columns) SELECT ?, $columns FROM jsonb_populate_recordset(NULL::${table.name}, ?::jsonb) $conflict RETURNING ${table.keys.first()}::text",
            space, JsonArray(rows).toString(),
        ) { it.getString(1) }.toSet()
    }

    /** Prüft Verweise. SQLite auf dem Handy erzwingt sie nicht, eine einzelne lose Zeile soll den Abgleich nicht aufhalten. */
    private fun clean(table: SyncTable, row: JsonObject, known: Map<String, Set<String>>): JsonObject? {
        var result = row
        if (table.name == "person") result = JsonObject(result + ("user_id" to JsonNull))
        for (ref in table.refs) {
            val target = row.text(ref.column)
            if (target == null) {
                // Grobe Kategorien haben keine Elternkategorie, alle anderen Pflichtverweise dürfen nicht fehlen.
                if (ref.required && ref.column != "parent_id") return null
                continue
            }
            if (target.lowercase() in known.getValue(ref.table)) continue
            if (ref.required) return null
            result = JsonObject(result + (ref.column to JsonNull))
        }
        return result
    }

    /** Private Listen und Vorlagen schickt die App nicht mit. Käme doch eine, bleibt sie draußen, und mit ihr ihre Artikel. */
    private fun isShared(table: SyncTable, row: JsonObject) = (table.name != "shopping_list" && table.name != "template") || row.text("visibility") == "household"

    private fun Connection.export(space: UUID, revision: Long, me: UUID?): JsonObject = buildJsonObject {
        put("format", EXPORT_FORMAT)
        put("version", EXPORT_VERSION)
        put("exported_at", Instant.now().toString())
        // Die Webseite weiß nur von hier, wer sie benutzt.
        put("me_id", me?.toString())
        put("revision", revision)
        exec("SET LOCAL TIME ZONE 'UTC'")
        putJsonObject("tables") {
            for (table in SYNC_TABLES) {
                val rows = query("SELECT coalesce(jsonb_agg(to_jsonb(t) - 'space_id'), '[]')::text FROM ${table.name} t WHERE space_id = ?", space) { it.getString(1) }.single()
                put(table.name, Json.parseToJsonElement(rows))
            }
        }
    }

    private val columnCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun Connection.columnsOf(table: String): List<String> = columnCache.getOrPut(table) {
        query("SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ? ORDER BY ordinal_position", table) { it.getString(1) }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun uuidOrNull(text: String?): UUID? = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }
}
