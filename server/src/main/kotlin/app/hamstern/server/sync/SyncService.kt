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
import kotlinx.serialization.json.booleanOrNull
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

/** Spalten, die nur der Server kennt. Sie kommen nie vom Gerät und gehen nie dorthin. */
private val SERVER_COLUMNS = setOf("space_id", "owner_user_id", "shared_once")

/**
 * Spalten, die es anfangs nicht gab. Schickt eine ältere App eine Zeile ohne sie, bleibt der bisherige Wert, sonst
 * verlöre ein Artikel sein Icon, sobald dort jemand die Menge ändert.
 */
private val LATER_COLUMNS = mapOf("product" to listOf("color"), "item" to listOf("icon", "color"))

/** Was von einem Artikel oder einer Liste übrig bleibt, die jemand anderes privat gestellt hat: nur, dass es weg ist. */
private const val GONE_LIST = "jsonb_build_object('id', id, 'name', '', 'visibility', 'household', 'is_inbox', FALSE, 'created_at', created_at, 'updated_at', updated_at, 'deleted_at', updated_at)"
private const val GONE_ITEM = "jsonb_build_object('id', id, 'list_id', list_id, 'name', '', 'only_at_chain', FALSE, 'checked', FALSE, 'created_at', created_at, 'updated_at', updated_at, 'deleted_at', updated_at)"

/**
 * Führt den JSON-Export der App mit dem Bestand zusammen und gibt den gemeinsamen Stand zurück, im selben Format.
 * Die Regeln sind dieselben wie zwischen zwei Handys (Transfer.merge in der App), siehe docs/schema/README.md.
 *
 * Private Listen gibt es nur für das eigene Konto, und nur, wenn das Gerät mit "personal": true sagt, dass es sie auch
 * zurückschickt. Ältere Apps behalten ihre privaten Listen für sich und bekommen keine.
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
                val personal = (document["personal"] as? JsonPrimitive)?.booleanOrNull == true
                val space = lockSpace(userId)
                var changed = merge(space.id, userId, incoming, personal)
                // Merkt sich, wer das ist, damit Einträge von Assistenten den richtigen Namen tragen.
                val me = uuidOrNull(document.text("me_id"))
                if (me != null && me != space.personId) {
                    val known = exec(
                        "UPDATE space_member SET person_id = ?, person_created = FALSE WHERE user_id = ? AND EXISTS (SELECT 1 FROM person WHERE space_id = ? AND id = ?) " +
                            "AND NOT EXISTS (SELECT 1 FROM space_member WHERE space_id = ? AND person_id = ?)",
                        me, userId, space.id, me, space.id, me,
                    ) > 0
                    if (known && space.personCreated && space.personId != null) {
                        replacePerson(space.id, space.personId, me)
                        changed = true
                    }
                }
                export(space.id, userId, if (changed) bumpRevision(space.id) else space.revision, me ?: space.personId, personal)
            }
        } catch (e: SQLException) {
            // Klasse 22 und 23: Werte, die nicht in die Spalten passen oder eine Regel verletzen.
            if (e.sqlState?.take(2) !in setOf("22", "23", "21")) throw e
            log.warn("Abgleich abgelehnt, SQLSTATE {}", e.sqlState)
            throw ApiException(HttpStatusCode.UnprocessableEntity, "invalid_data", "Der Server konnte die Daten nicht übernehmen")
        }
    }

    /** Private Listen, die dieses Gerät nicht sehen darf. */
    private fun Connection.hiddenLists(space: UUID, user: UUID, personal: Boolean): Array<String> = query(
        "SELECT id::text FROM shopping_list WHERE space_id = ? AND visibility = 'private' AND (owner_user_id IS DISTINCT FROM ? OR NOT ?)", space, user, personal,
    ) { it.getString(1) }.toTypedArray()

    private fun Connection.visibleIds(table: String, key: String, space: UUID, hidden: Array<String>): MutableSet<String> {
        val list = when (table) { "shopping_list" -> "id"; "item" -> "list_id"; else -> null }
            ?: return query("SELECT $key::text FROM $table WHERE space_id = ?", space) { it.getString(1) }.toMutableSet()
        return query("SELECT $key::text FROM $table WHERE space_id = ? AND $list::text <> ALL (?)", space, hidden) { it.getString(1) }.toMutableSet()
    }

    /** Führt [incoming] mit dem Bestand der Gruppe zusammen, die schon gesperrt sein muss. Gibt zurück, ob sich etwas geändert hat. */
    internal fun Connection.merge(space: UUID, user: UUID, incoming: JsonObject, personal: Boolean): Boolean {
        val hidden = hiddenLists(space, user, personal)
        val known = HashMap<String, MutableSet<String>>()
        val updated = HashMap<String, Set<String>>()
        var changed = false
        for (table in SYNC_TABLES) {
            val rows = (incoming[table.name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.takeIf { row -> isAccepted(table, row, personal) } }
                .filter { table.name != "shopping_list" || it.text("id")?.lowercase() !in hidden || !keepHidden(space, it) }
            val single = table.keys.singleOrNull()
            val ids = if (single == null) mutableSetOf() else visibleIds(table.name, single, space, hidden)
            known[table.name] = ids
            if (single != null) rows.mapNotNullTo(ids) { it.text(single)?.lowercase() }
            val clean = rows.mapNotNull { clean(table, it, known) }
            // Weggefallene Zeilen dürfen auch nicht als Ziel gelten.
            if (single != null && clean.size < rows.size) {
                ids.clear()
                ids += visibleIds(table.name, single, space, hidden)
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
                val columns = columnsOf(table.name).filter { it !in table.keys }
                "ON CONFLICT (space_id, ${table.keys.single()}) DO UPDATE SET ${columns.joinToString { "$it = excluded.$it" }} " +
                    "WHERE ${table.name}.updated_at < excluded.updated_at"
            }
            val written = insert(table, space, keepLater(table, space, clean), conflict)
            updated[table.name] = written
            if (written.isNotEmpty()) changed = true
            if (table.name == "shopping_list") setOwners(space, user, written)
        }
        exec("UPDATE shopping_list SET shared_once = TRUE WHERE space_id = ? AND NOT shared_once AND visibility = 'household'", space)
        exec(
            "UPDATE item i SET shared_once = TRUE FROM shopping_list l WHERE i.space_id = ? AND NOT i.shared_once AND l.space_id = i.space_id AND l.id = i.list_id AND l.visibility = 'household'",
            space,
        )
        return changed
    }

    /**
     * Jemand hat eine Liste geändert, die inzwischen einem anderen allein gehört. Das gilt nicht mehr. Damit auch sein
     * Gerät sie löscht, muss ihr Stand jünger sein als seine Änderung.
     */
    private fun Connection.keepHidden(space: UUID, row: JsonObject): Boolean {
        val at = row.text("updated_at")
        exec(
            "UPDATE shopping_list SET updated_at = ?::timestamptz + interval '1 millisecond' WHERE space_id = ? AND id::text = ? AND shared_once AND updated_at < ?::timestamptz",
            at, space, row.text("id")?.lowercase(), at,
        )
        return true
    }

    private fun Connection.setOwners(space: UUID, user: UUID, written: Set<String>) {
        if (written.isEmpty()) return
        val ids = written.toTypedArray()
        exec("UPDATE shopping_list SET owner_user_id = ? WHERE space_id = ? AND id::text = ANY (?) AND visibility = 'private'", user, space, ids)
        // Wieder gemeinsam: Wer die Artikel schon einmal gelöscht hat, bekommt sie nur mit einem jüngeren Stand zurück.
        exec(
            "UPDATE item i SET updated_at = $SQL_NOW FROM shopping_list l WHERE i.space_id = ? AND l.space_id = i.space_id AND l.id = i.list_id AND l.id::text = ANY (?) " +
                "AND l.visibility <> 'private' AND l.owner_user_id IS NOT NULL AND i.updated_at < $SQL_NOW",
            space, ids,
        )
        exec("UPDATE shopping_list SET owner_user_id = NULL WHERE space_id = ? AND id::text = ANY (?) AND visibility <> 'private'", space, ids)
    }

    /** Die App bringt ihre eigene Person mit. Sie übernimmt, was bisher bei der vom Server angelegten stand. */
    private fun Connection.replacePerson(space: UUID, old: UUID, new: UUID) {
        exec(
            "UPDATE item i SET added_by = CASE WHEN added_by = ? THEN ? ELSE added_by END, checked_by = CASE WHEN checked_by = ? THEN ? ELSE checked_by END, updated_at = $SQL_NOW " +
                "WHERE space_id = ? AND (added_by = ? OR checked_by = ? OR EXISTS (SELECT 1 FROM item_requester r WHERE r.space_id = i.space_id AND r.item_id = i.id AND r.person_id = ?))",
            old, new, old, new, space, old, old, old,
        )
        exec(
            "UPDATE item_requester r SET person_id = ? WHERE space_id = ? AND person_id = ? AND NOT EXISTS (SELECT 1 FROM item_requester o WHERE o.space_id = r.space_id AND o.item_id = r.item_id AND o.person_id = ?)",
            new, space, old, new,
        )
        exec("DELETE FROM item_requester WHERE space_id = ? AND person_id = ?", space, old)
        exec("UPDATE shopping_list SET owner_id = ?, updated_at = $SQL_NOW WHERE space_id = ? AND owner_id = ?", new, space, old)
        // Dabei ist sie seit dem Beitritt, nicht seit sie die App hat.
        exec(
            "INSERT INTO household_member (space_id, household_id, person_id, role, joined_at) SELECT space_id, household_id, ?, role, joined_at FROM household_member WHERE space_id = ? AND person_id = ? " +
                "ON CONFLICT DO NOTHING",
            new, space, old,
        )
        exec(
            "UPDATE household_member SET joined_at = (SELECT max(joined_at) FROM household_member WHERE space_id = ? AND person_id = ?) WHERE space_id = ? AND person_id = ? " +
                "AND EXISTS (SELECT 1 FROM household_member WHERE space_id = ? AND person_id = ?)",
            space, old, space, new, space, old,
        )
        exec("UPDATE person SET deleted_at = $SQL_NOW, updated_at = $SQL_NOW WHERE space_id = ? AND id = ?", space, old)
    }

    private fun Connection.keepLater(table: SyncTable, space: UUID, rows: List<JsonObject>): List<JsonObject> {
        val later = LATER_COLUMNS[table.name] ?: return rows
        val old = rows.filter { row -> later.any { it !in row } }.mapNotNull { it.text("id") }
        if (old.isEmpty()) return rows
        val stored = query("SELECT id::text, to_jsonb(t)::text FROM ${table.name} t WHERE space_id = ? AND id::text = ANY (?)", space, old.map { it.lowercase() }.toTypedArray()) {
            it.getString(1) to Json.parseToJsonElement(it.getString(2)) as JsonObject
        }.toMap()
        return rows.map { row ->
            val known = stored[row.text("id")?.lowercase()] ?: return@map row
            JsonObject(row + later.filter { it !in row }.associateWith { known.getValue(it) })
        }
    }

    /** Gibt die Schlüssel der Zeilen zurück, die neu oder jünger waren. */
    private fun Connection.insert(table: SyncTable, space: UUID, rows: List<JsonObject>, conflict: String): Set<String> {
        if (rows.isEmpty()) return emptySet()
        val columns = columnsOf(table.name).joinToString()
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

    /** Private Vorlagen bleiben auf dem Handy, ebenso die privaten Listen älterer Apps. Käme doch so etwas, bleibt es draußen, und mit einer Liste ihre Artikel. */
    private fun isAccepted(table: SyncTable, row: JsonObject, personal: Boolean) = when (table.name) {
        "shopping_list" -> row.text("visibility") == "household" || (personal && row.text("visibility") == "private")
        "template" -> row.text("visibility") == "household"
        else -> true
    }

    internal fun Connection.export(space: UUID, user: UUID, revision: Long, me: UUID?, personal: Boolean): JsonObject = buildJsonObject {
        val hidden = hiddenLists(space, user, personal)
        put("format", EXPORT_FORMAT)
        put("version", EXPORT_VERSION)
        put("exported_at", Instant.now().toString())
        // Die Webseite weiß nur von hier, wer sie benutzt.
        put("me_id", me?.toString())
        put("revision", revision)
        exec("SET LOCAL TIME ZONE 'UTC'")
        putJsonObject("tables") {
            for (table in SYNC_TABLES) {
                val list = when (table.name) {
                    "shopping_list" -> "id"
                    "item" -> "list_id"
                    "item_chain", "item_requester" -> "(SELECT i.list_id FROM item i WHERE i.space_id = t.space_id AND i.id = t.item_id)"
                    else -> null
                }
                val plain = "to_jsonb(t) ${SERVER_COLUMNS.joinToString(" ") { "- '$it'" }}"
                val all = "SELECT $plain AS row FROM ${table.name} t WHERE space_id = ?"
                val gone = when (table.name) { "shopping_list" -> GONE_LIST; "item" -> GONE_ITEM; else -> null }
                val rows = when {
                    list == null || hidden.isEmpty() -> query("SELECT coalesce(jsonb_agg(row), '[]')::text FROM ($all) x", space) { it.getString(1) }
                    gone == null -> query("SELECT coalesce(jsonb_agg(row), '[]')::text FROM ($all AND $list::text <> ALL (?)) x", space, hidden) { it.getString(1) }
                    else -> query(
                        "SELECT coalesce(jsonb_agg(row), '[]')::text FROM ($all AND $list::text <> ALL (?) UNION ALL " +
                            "SELECT to_jsonb(jsonb_populate_record(NULL::${table.name}, $gone)) ${SERVER_COLUMNS.joinToString(" ") { "- '$it'" }} " +
                            "FROM ${table.name} WHERE space_id = ? AND $list::text = ANY (?) AND shared_once) x",
                        space, hidden, space, hidden,
                    ) { it.getString(1) }
                }
                put(table.name, Json.parseToJsonElement(rows.single()))
            }
        }
    }

    private val columnCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun Connection.columnsOf(table: String): List<String> = columnCache.getOrPut(table) {
        query("SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ? ORDER BY ordinal_position", table) { it.getString(1) }.filter { it !in SERVER_COLUMNS }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun uuidOrNull(text: String?): UUID? = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }
}
