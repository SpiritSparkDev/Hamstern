package app.hamstern.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

/** Stand der automatischen Sicherung. files: Tag und Ort, älteste zuerst. */
@Serializable
data class BackupState(val lastAt: Timestamp? = null, val fingerprint: String? = null, val files: List<BackupFile> = emptyList(), val failed: Boolean = false)

@Serializable
data class BackupFile(val day: String, val place: String)

/** Wo Sicherungen landen. */
interface BackupStore {
    /** Schreibt eine neue Datei und gibt zurück, wo sie liegt. */
    fun write(name: String, text: String): String
    fun delete(place: String)
}

/**
 * Sichert, wenn die App in den Hintergrund geht und sich etwas geändert hat. Eine Datei pro Tag, die letzten sieben bleiben.
 */
class AutoBackup(private val repo: Repository, private val store: BackupStore, private val today: () -> LocalDate = LocalDate::now) {
    private val lock = Mutex()

    suspend fun run() = lock.withLock {
        val preferences = repo.preferences
        if (preferences.meId.value == null || Feature.BACKUP !in preferences.features.value) return@withLock
        val fingerprint = repo.transfer.fingerprint()
        val old = preferences.backup.value
        if (fingerprint == old.fingerprint) return@withLock
        val text = repo.export()
        val day = today().toString()
        val state = withContext(Dispatchers.IO) {
            try {
                // Erst die neue Datei schreiben, dann aufräumen. So gibt es immer mindestens eine vollständige.
                val place = store.write("hamstern-$day.json", text)
                val (outdated, kept) = old.files.partition { it.day == day }
                val drop = outdated + kept.dropLast(KEEP - 1)
                drop.filter { it.place != place }.forEach { runCatching { store.delete(it.place) } }
                BackupState(Instant.now(), fingerprint, kept.takeLast(KEEP - 1) + BackupFile(day, place))
            } catch (_: IOException) {
                old.copy(failed = true)
            } catch (_: SecurityException) {
                old.copy(failed = true)
            }
        }
        preferences.setBackup(state)
    }

    companion object {
        const val KEEP = 7

        fun store(context: Context): BackupStore = if (Build.VERSION.SDK_INT >= 29) DownloadStore(context) else FolderStore(context)
    }
}

/** Ordner Download/Hamstern. Bleibt erhalten, wenn die App gelöscht wird, und braucht keine Berechtigung. */
@RequiresApi(29)
private class DownloadStore(private val context: Context) : BackupStore {
    private val resolver get() = context.contentResolver

    override fun write(name: String, text: String): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Hamstern")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Kein Platz für die Sicherung")
        try {
            resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: throw IOException("Sicherung nicht geschrieben")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
        return ContentUris.parseId(uri).toString()
    }

    override fun delete(place: String) {
        resolver.delete(Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, place), null, null)
    }
}

/** Vor Android 10 geht der Download-Ordner nicht ohne Berechtigung, deshalb der eigene Ordner der App. */
private class FolderStore(private val context: Context) : BackupStore {
    override fun write(name: String, text: String): String {
        val folder = context.getExternalFilesDir("Sicherungen") ?: throw IOException("Kein Speicher")
        val part = File(folder, "$name.part").apply { writeText(text) }
        val file = File(folder, name)
        if (!part.renameTo(file)) throw IOException("Sicherung nicht geschrieben")
        return file.path
    }

    override fun delete(place: String) {
        File(place).delete()
    }
}
