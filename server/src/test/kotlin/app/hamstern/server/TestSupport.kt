package app.hamstern.server

import app.hamstern.server.db.Db
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Files
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * Tests laufen gegen ein echtes PostgreSQL: entweder TEST_DATABASE_URL (+ _USER/_PASSWORD)
 * oder automatisch per Testcontainers (Docker nötig).
 */
object TestDatabase {
    val dbConfig: DbConfig by lazy {
        val url = System.getenv("TEST_DATABASE_URL")
        if (url != null) {
            DbConfig(url, System.getenv("TEST_DATABASE_USER") ?: "postgres", System.getenv("TEST_DATABASE_PASSWORD") ?: "")
        } else {
            val pg = PostgreSQLContainer("postgres:17-alpine").also { it.start() }
            DbConfig(pg.jdbcUrl, pg.username, pg.password)
        }
    }

    val db: Db by lazy {
        Db(dbConfig).also {
            it.dataSource.connection.use { c ->
                c.createStatement().execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
                c.commit()
            }
            it.migrate()
        }
    }
}

fun testConfig(registrationCode: String? = null) = AppConfig(
    port = 0,
    publicUrl = "http://localhost",
    db = TestDatabase.dbConfig,
    jwt = JwtConfig(secret = "test-secret-test-secret-test-secret!", issuer = "test", accessTokenTtl = 15.minutes),
    refreshTokenTtl = 60.days,
    registrationCode = registrationCode,
    dataDir = Files.createTempDirectory("hamstern-test"),
)

fun withApp(registrationCode: String? = null, block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) =
    testApplication {
        application { module(testConfig(registrationCode), TestDatabase.db) }
        val client = createClient { install(ContentNegotiation) { json() } }
        block(client)
    }
