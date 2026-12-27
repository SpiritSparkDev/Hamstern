package app.hamstern.server.households

import app.hamstern.server.api.ApiException
import app.hamstern.server.api.InvitePreviewResponse
import app.hamstern.server.api.MemberDto
import app.hamstern.server.assistants.normalize
import app.hamstern.server.auth.TokenService.Companion.sha256
import app.hamstern.server.db.Db
import app.hamstern.server.db.exec
import app.hamstern.server.db.query
import app.hamstern.server.db.uuid
import app.hamstern.server.db.uuidOrNull
import app.hamstern.server.sync.LockedSpace
import app.hamstern.server.sync.SQL_NOW
import app.hamstern.server.sync.SyncService
import app.hamstern.server.sync.bumpRevision
import app.hamstern.server.sync.ensureSpace
import app.hamstern.server.sync.lockSpace
import app.hamstern.server.sync.space
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.jsonObject
import java.security.SecureRandom
import java.sql.Connection
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

class Invite(val code: String, val expiresAt: Instant)

/**
 * Mehrere Konten in einer Gruppe (space). Wer beitritt, bringt seine Listen mit, wer geht, nimmt eine Kopie mit. Anders
 * ginge es nicht: Die App hat alles auf dem Handy und schickt es beim nächsten Abgleich sowieso.
 */
class HouseholdService(private val db: Db, private val sync: SyncService) {
    private val random = SecureRandom()

    suspend fun members(userId: UUID): List<MemberDto> = db.sql { members(lockSpace(userId).id).map { MemberDto(it.name, it.id == userId) } }

    private class Member(val id: UUID, val name: String)

    private fun Connection.members(space: UUID): List<Member> = query(
        "SELECT u.id, coalesce(p.name, u.name) AS name FROM space_member m JOIN app_user u ON u.id = m.user_id " +
            "LEFT JOIN person p ON p.space_id = m.space_id AND p.id = m.person_id AND p.deleted_at IS NULL WHERE m.space_id = ? ORDER BY u.created_at, u.id",
        space,
    ) { Member(it.uuid("id"), it.getString("name")) }

    // --- Einladen -------------------------------------------------------------------------------

    /** Pro Haushalt gilt nur die neueste Einladung. Sie gilt lange, weil man sie auch verschickt. */
    suspend fun invite(userId: UUID): Invite = db.sql {
        val space = lockSpace(userId)
        val invite = Invite(
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also(random::nextBytes)),
            Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(INVITE_DAYS, ChronoUnit.DAYS),
        )
        exec("DELETE FROM space_invite WHERE space_id = ? OR expires_at < now()", space.id)
        exec("INSERT INTO space_invite (code_hash, space_id, created_by, expires_at) VALUES (?, ?, ?, ?)", sha256(invite.code), space.id, userId, invite.expiresAt.atOffset(ZoneOffset.UTC))
        invite
    }

    suspend fun revokeInvites(userId: UUID) = db.sql { exec("DELETE FROM space_invite WHERE space_id = ?", lockSpace(userId).id) }

    suspend fun isOpen(code: String): Boolean = db.sql { findInvite(code) != null }

    private class OpenInvite(val space: UUID, val from: UUID)

    private fun Connection.findInvite(code: String): OpenInvite? =
        query("SELECT space_id, created_by FROM space_invite WHERE code_hash = ? AND expires_at > now()", sha256(code)) { OpenInvite(it.uuid("space_id"), it.uuid("created_by")) }.singleOrNull()

    suspend fun preview(userId: UUID, code: String): InvitePreviewResponse = db.sql {
        val invite = findInvite(code) ?: throw invalidInvite()
        if (ensureSpace(userId) == invite.space) throw alreadyMember()
        val members = members(invite.space)
        InvitePreviewResponse(members.firstOrNull { it.id == invite.from }?.name ?: throw invalidInvite(), members.map { it.name })
    }

    // --- Beitreten und gehen --------------------------------------------------------------------

    suspend fun join(userId: UUID, code: String) = db.sql {
        val own = ensureSpace(userId)
        val target = findInvite(code)?.space ?: throw invalidInvite()
        if (own == target) throw alreadyMember()
        // Immer in derselben Reihenfolge, sonst warten zwei, die sich gegenseitig einladen, aufeinander.
        for (id in listOf(own, target).sortedBy { it.toString() }) query("SELECT 1 FROM space WHERE id = ? FOR UPDATE", id) { }
        // Vielleicht war gerade jemand schneller.
        if (exec("DELETE FROM space_invite WHERE code_hash = ? AND space_id = ?", sha256(code), target) == 0) throw invalidInvite()

        val household = liveHousehold(target)
        val alone = query("SELECT count(*) FROM person WHERE space_id = ? AND deleted_at IS NULL", target) { it.getInt(1) }.single() <= 1
        val from = space(userId)
        move(userId, from, target)
        joinDoubles(target, household)
        addMissingPersons(target)
        // Für Einkäufe vor dem Zusammenlegen schuldet niemand dem anderen etwas (joinedAt in Settlement.kt der App).
        exec(
            "UPDATE household_member SET joined_at = $SQL_NOW WHERE space_id = ? AND (? OR person_id = (SELECT person_id FROM space_member WHERE user_id = ?))",
            target, alone, userId,
        )
        finish(target, from.revision)
    }

    suspend fun leave(userId: UUID) = db.sql {
        val from = lockSpace(userId)
        if (members(from.id).size < 2) throw ApiException(HttpStatusCode.Conflict, "not_shared", "Du bist allein in deinem Haushalt")
        val target = UUID.randomUUID()
        exec("INSERT INTO space (id) VALUES (?)", target)
        move(userId, from, target)
        bumpRevision(from.id)
        finish(target, from.revision)
    }

    /** Die übrigen Geräte des Kontos merken nur an einer neuen Nummer, dass sie abgleichen müssen. */
    private fun Connection.finish(target: UUID, oldRevision: Long) {
        exec("UPDATE space SET revision = greatest(revision, ?) + 1 WHERE id = ?", oldRevision, target)
    }

    /** Kopiert alles, was das Konto sehen darf, und nimmt seine privaten Listen ganz mit. */
    private fun Connection.move(userId: UUID, from: LockedSpace, target: UUID) {
        val tables = with(sync) { export(from.id, userId, from.revision, from.personId, personal = true) }.getValue("tables").jsonObject
        with(sync) { merge(target, userId, tables, personal = true) }
        exec("DELETE FROM shopping_list WHERE space_id = ? AND owner_user_id = ?", from.id, userId)
        exec(
            "UPDATE space_member SET space_id = ?, person_id = (SELECT p.id FROM person p WHERE p.space_id = ? AND p.id = ? AND NOT EXISTS " +
                "(SELECT 1 FROM space_member o WHERE o.space_id = p.space_id AND o.person_id = p.id)) WHERE user_id = ?",
            target, target, from.personId, userId,
        )
        exec("DELETE FROM space s WHERE id = ? AND NOT EXISTS (SELECT 1 FROM space_member m WHERE m.space_id = s.id)", from.id)
    }

    private fun Connection.liveHousehold(space: UUID): UUID? =
        query("SELECT id FROM household WHERE space_id = ? AND deleted_at IS NULL ORDER BY id LIMIT 1", space) { it.uuid("id") }.singleOrNull()

    /** Jedes Konto soll als Person auftauchen, auch wenn es nur die Webseite benutzt. */
    private fun Connection.addMissingPersons(space: UUID) {
        val missing = query("SELECT u.id, u.name FROM space_member m JOIN app_user u ON u.id = m.user_id WHERE m.space_id = ? AND m.person_id IS NULL", space) { Member(it.uuid("id"), it.getString("name")) }
        val household = liveHousehold(space)
        for (member in missing) {
            val person = UUID.randomUUID()
            exec(
                "INSERT INTO person (space_id, id, name, color, updated_at) VALUES (?, ?, ?, (SELECT count(*) FROM person WHERE space_id = ?), $SQL_NOW)",
                space, person, member.name, space,
            )
            exec("UPDATE space_member SET person_id = ?, person_created = TRUE WHERE user_id = ?", person, member.id)
            if (household != null) exec("INSERT INTO household_member (space_id, household_id, person_id, role, joined_at) VALUES (?, ?, ?, 'member', $SQL_NOW)", space, household, person)
        }
    }

    /** Aus zwei Haushalten, Töpfen und Laden-Listen wird je eine. Dieselben Regeln wie Repository.joinDoubles in der App. */
    private fun Connection.joinDoubles(space: UUID, keep: UUID?) {
        class Row(val id: UUID, val name: String, val inbox: Boolean, val chain: UUID?)

        val household = keep ?: liveHousehold(space) ?: return
        exec(
            "INSERT INTO household_member (space_id, household_id, person_id, role, joined_at) SELECT DISTINCT ON (person_id) space_id, ?, person_id, 'member', joined_at " +
                "FROM household_member WHERE space_id = ? AND household_id <> ? ORDER BY person_id, joined_at ON CONFLICT DO NOTHING",
            household, space, household,
        )
        exec("UPDATE household SET deleted_at = $SQL_NOW, updated_at = $SQL_NOW WHERE space_id = ? AND id <> ? AND deleted_at IS NULL", space, household)

        val lists = query(
            "SELECT id, name, is_inbox, default_chain_id FROM shopping_list WHERE space_id = ? AND visibility = 'household' AND deleted_at IS NULL ORDER BY created_at, id", space,
        ) { Row(it.uuid("id"), it.getString("name"), it.getBoolean("is_inbox"), it.uuidOrNull("default_chain_id")) }
        lists.filter { it.inbox || it.chain != null }.groupBy { if (it.inbox) "" else "${it.chain} ${normalize(it.name)}" }.values.forEach { same ->
            for (extra in same.drop(1)) {
                exec("UPDATE item SET list_id = ?, updated_at = $SQL_NOW WHERE space_id = ? AND list_id = ? AND deleted_at IS NULL", same.first().id, space, extra.id)
                exec("UPDATE shopping_list SET household_id = ?, deleted_at = $SQL_NOW, updated_at = $SQL_NOW WHERE space_id = ? AND id = ?", household, space, extra.id)
            }
        }
        exec(
            "UPDATE shopping_list SET household_id = ?, updated_at = $SQL_NOW WHERE space_id = ? AND visibility = 'household' AND deleted_at IS NULL AND household_id IS DISTINCT FROM ?",
            household, space, household,
        )
    }

    private fun invalidInvite() = ApiException(HttpStatusCode.NotFound, "invalid_invite", "Die Einladung ist abgelaufen oder schon benutzt. Lass dir eine neue schicken.")
    private fun alreadyMember() = ApiException(HttpStatusCode.Conflict, "already_member", "Du gehörst schon zu diesem Haushalt")

    private companion object {
        const val INVITE_DAYS = 7L
    }
}
