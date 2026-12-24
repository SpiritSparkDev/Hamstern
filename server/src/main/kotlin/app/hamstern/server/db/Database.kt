package app.hamstern.server.db

import app.hamstern.server.DbConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection

class Db(config: DbConfig) : AutoCloseable {
    val dataSource = HikariDataSource(
        HikariConfig().apply {
            jdbcUrl = config.url
            username = config.user
            password = config.password
            maximumPoolSize = 10
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
        },
    )

    val database: Database = Database.connect(dataSource)

    fun migrate() {
        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()
            .migrate()
    }

    /** Führt [block] in einer Transaktion auf dem IO-Dispatcher aus. */
    suspend fun <T> tx(block: JdbcTransaction.() -> T): T =
        withContext(Dispatchers.IO) { transaction(database) { block() } }

    /**
     * Wie [tx], aber mit reinem SQL. READ COMMITTED, damit nach dem Warten auf eine Zeilensperre der neueste
     * Stand zu sehen ist.
     */
    suspend fun <T> sql(block: Connection.() -> T): T = withContext(Dispatchers.IO) {
        dataSource.connection.use { c ->
            c.transactionIsolation = Connection.TRANSACTION_READ_COMMITTED
            try {
                c.block().also { c.commit() }
            } catch (e: Throwable) {
                c.rollback()
                throw e
            }
        }
    }

    fun isHealthy(): Boolean = runCatching {
        dataSource.connection.use { it.isValid(2) }
    }.getOrDefault(false)

    override fun close() = dataSource.close()
}
