package app.hamstern.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Wer eine ältere Version benutzt, behält beim Update seine Daten. Room prüft beim Öffnen jede Tabelle. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class MigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test fun `jede ältere Datenbank lässt sich öffnen`() = runBlocking {
        val schemas = File("schemas/app.hamstern.data.HamsternDb").listFiles()!!.sortedBy { it.nameWithoutExtension.toInt() }
        schemas.dropLast(1).forEach { file ->
            context.deleteDatabase("hamstern.db")
            val schema = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
            val path = context.getDatabasePath("hamstern.db").apply { parentFile!!.mkdirs() }
            SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
                schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { table ->
                    val name = table.text("tableName")
                    db.execSQL(table.text("createSql").replace("\${TABLE_NAME}", name))
                    table["indices"]?.jsonArray?.forEach { db.execSQL(it.jsonObject.text("createSql").replace("\${TABLE_NAME}", name)) }
                }
                schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
                db.execSQL("INSERT INTO chain (id, name, color, updated_at) VALUES ('c', 'Hofladen', 0, 0)")
                db.version = file.nameWithoutExtension.toInt()
            }
            val db = HamsternDb.open(context)
            assertEquals("aus Version ${file.nameWithoutExtension}", "Hofladen", db.dao().chain("c")?.name)
            db.close()
        }
    }
}
