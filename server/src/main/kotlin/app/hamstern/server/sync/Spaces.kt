package app.hamstern.server.sync

import app.hamstern.server.db.Db
import app.hamstern.server.db.exec
import app.hamstern.server.db.query
import app.hamstern.server.db.uuid
import app.hamstern.server.db.uuidOrNull
import java.sql.Connection
import java.util.UUID

/** Die Gruppe eines Kontos, für die Dauer der Transaktion gesperrt. */
class LockedSpace(val id: UUID, val revision: Long, val personId: UUID?, val personCreated: Boolean)

/** Jetzt, auf Millisekunden gekürzt. Genauer speichert die App nicht. */
const val SQL_NOW = "date_trunc('milliseconds', now())"

/** Sperrt die Gruppe des Kontos und legt sie beim ersten Mal an. So laufen Änderungen einer Gruppe nacheinander. */
fun Connection.lockSpace(userId: UUID): LockedSpace {
    val id = ensureSpace(userId)
    query("SELECT 1 FROM space WHERE id = ? FOR UPDATE", id) { }
    return space(userId)
}

/** Sperrt das Konto und gibt seine Gruppe zurück, ohne sie zu sperren. */
fun Connection.ensureSpace(userId: UUID): UUID {
    // Die Sperre auf dem Konto verhindert, dass zwei erste Aufrufe zwei Gruppen anlegen.
    query("SELECT id FROM app_user WHERE id = ? FOR UPDATE", userId) { it.uuid("id") }.single()
    if (query("SELECT 1 FROM space_member WHERE user_id = ?", userId) { }.isEmpty()) {
        val id = UUID.randomUUID()
        exec("INSERT INTO space (id) VALUES (?)", id)
        exec("INSERT INTO space_member (user_id, space_id) VALUES (?, ?)", userId, id)
    }
    return query("SELECT space_id FROM space_member WHERE user_id = ?", userId) { it.uuid("space_id") }.single()
}

/** Die Gruppe des Kontos, die schon gesperrt sein muss. */
fun Connection.space(userId: UUID): LockedSpace = query(
    "SELECT s.id, s.revision, m.person_id, m.person_created FROM space s JOIN space_member m ON m.space_id = s.id WHERE m.user_id = ?", userId,
) { LockedSpace(it.uuid("id"), it.getLong("revision"), it.uuidOrNull("person_id"), it.getBoolean("person_created")) }.single()

fun Connection.bumpRevision(spaceId: UUID): Long =
    query("UPDATE space SET revision = revision + 1 WHERE id = ? RETURNING revision", spaceId) { it.getLong(1) }.single()

/** Löscht Gruppen ohne Konto samt allen Daten. Nach dem Löschen eines Kontos aufrufen. */
suspend fun Db.deleteAbandonedSpaces() = sql { exec("DELETE FROM space s WHERE NOT EXISTS (SELECT 1 FROM space_member m WHERE m.space_id = s.id)") }
