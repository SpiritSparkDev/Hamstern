package app.hamstern.server.users

import app.hamstern.server.api.UserDto
import app.hamstern.server.db.Db
import app.hamstern.server.db.Users
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

data class User(
    val id: UUID,
    val name: String,
    val email: String,
    val passwordHash: String,
    val avatarPath: String?,
    val createdAt: OffsetDateTime,
) {
    fun toDto() = UserDto(id.toString(), name, email, avatarPath != null, createdAt.toString())
}

class UserRepository(private val db: Db) {

    suspend fun create(name: String, email: String, passwordHash: String): User? = db.tx {
        if (Users.selectAll().where { Users.email eq email }.any()) return@tx null
        val id = UUID.randomUUID()
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        Users.insert {
            it[Users.id] = id
            it[Users.name] = name
            it[Users.email] = email
            it[Users.passwordHash] = passwordHash
            it[createdAt] = now
            it[updatedAt] = now
        }
        User(id, name, email, passwordHash, null, now)
    }

    suspend fun findByEmail(email: String): User? = db.tx {
        Users.selectAll().where { Users.email eq email }.singleOrNull()?.toUser()
    }

    suspend fun findById(id: UUID): User? = db.tx {
        Users.selectAll().where { Users.id eq id }.singleOrNull()?.toUser()
    }

    suspend fun updateName(id: UUID, name: String) = db.tx {
        Users.update({ Users.id eq id }) {
            it[Users.name] = name
            it[updatedAt] = OffsetDateTime.now(ZoneOffset.UTC)
        }
    }

    suspend fun updatePasswordHash(id: UUID, hash: String) = db.tx {
        Users.update({ Users.id eq id }) {
            it[passwordHash] = hash
            it[updatedAt] = OffsetDateTime.now(ZoneOffset.UTC)
        }
    }

    suspend fun updateAvatarPath(id: UUID, path: String?) = db.tx {
        Users.update({ Users.id eq id }) {
            it[avatarPath] = path
            it[updatedAt] = OffsetDateTime.now(ZoneOffset.UTC)
        }
    }

    /** Löscht das Konto. Refresh-Tokens fallen per ON DELETE CASCADE mit weg. */
    suspend fun delete(id: UUID) = db.tx { Users.deleteWhere { Users.id eq id } }

    private fun ResultRow.toUser() = User(
        id = this[Users.id],
        name = this[Users.name],
        email = this[Users.email],
        passwordHash = this[Users.passwordHash],
        avatarPath = this[Users.avatarPath],
        createdAt = this[Users.createdAt],
    )
}
