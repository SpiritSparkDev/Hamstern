package app.hamstern.server.db

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

/** Spiegelt die Flyway-Migrationen. Das Schema selbst kommt ausschließlich aus Flyway. */
object Users : Table("app_user") {
    val id = javaUUID("id")
    val name = varchar("name", 80)
    val email = varchar("email", 254)
    val passwordHash = varchar("password_hash", 255)
    val avatarPath = varchar("avatar_path", 255).nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val updatedAt = timestampWithTimeZone("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object RefreshTokens : Table("refresh_token") {
    val id = javaUUID("id")
    val userId = javaUUID("user_id").references(Users.id)
    val tokenHash = varchar("token_hash", 64)
    val createdAt = timestampWithTimeZone("created_at")
    val expiresAt = timestampWithTimeZone("expires_at")
    val revokedAt = timestampWithTimeZone("revoked_at").nullable()
    val replacedBy = javaUUID("replaced_by").nullable()
    override val primaryKey = PrimaryKey(id)
}
