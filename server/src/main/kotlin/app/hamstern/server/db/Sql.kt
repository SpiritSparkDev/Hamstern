package app.hamstern.server.db

import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.UUID

/** Dünne Hülle um JDBC. Werte gehen immer als Parameter hinein, nie als Text in das SQL. */
fun <T> Connection.query(sql: String, vararg args: Any?, read: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { st ->
        st.bind(args)
        st.executeQuery().use { rs -> buildList { while (rs.next()) add(read(rs)) } }
    }

fun Connection.exec(sql: String, vararg args: Any?): Int = prepareStatement(sql).use { it.bind(args); it.executeUpdate() }

private fun PreparedStatement.bind(args: Array<out Any?>) = args.forEachIndexed { i, value -> setObject(i + 1, value) }

fun ResultSet.uuid(column: String): UUID = getObject(column, UUID::class.java)
fun ResultSet.uuidOrNull(column: String): UUID? = getObject(column, UUID::class.java)
