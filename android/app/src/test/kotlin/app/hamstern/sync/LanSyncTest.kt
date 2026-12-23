package app.hamstern.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hamstern.data.HamsternDb
import app.hamstern.data.Preferences
import app.hamstern.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class LanSyncTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val databases = mutableListOf<HamsternDb>()

    @After fun tearDown() {
        scope.cancel()
        databases.forEach { it.close() }
    }

    private suspend fun device(name: String): Repository {
        context.getSharedPreferences("hamstern", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, HamsternDb::class.java).build().also(databases::add)
        return Repository(db, Preferences(context), scope).also { it.prepare(); it.createMe(name) }
    }

    /** Verbindet beide Seiten im Speicher. [tamper] verändert, was der Anrufer schickt. */
    private fun talk(callerKey: ByteArray, keys: List<ByteArray>, tamper: (ByteArray) -> ByteArray = { it }): Pair<CompletableFuture<String>, CompletableFuture<Pair<ByteArray, String>>> {
        val toServer = PipedInputStream(1 shl 20)
        val toClient = PipedInputStream(1 shl 20)
        val out = PipedOutputStream(toServer)
        val changing = object : java.io.OutputStream() {
            override fun write(b: Int) = out.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(tamper(b.copyOfRange(off, off + len)))
            override fun flush() = out.flush()
        }
        val back = PipedOutputStream(toClient)
        val server = CompletableFuture.supplyAsync {
            back.use { answer(DataInputStream(toServer), DataOutputStream(it), keys) { "vom Empfänger" } }
        }
        val client = CompletableFuture.supplyAsync { call(DataInputStream(toClient), DataOutputStream(changing), callerKey, "vom Anrufer") }
        return client to server
    }

    private fun CompletableFuture<*>.failure() = assertThrows(ExecutionException::class.java) { get(10, TimeUnit.SECONDS) }.cause

    @Test fun `beide Seiten bekommen die Daten der anderen`() {
        val key = newKey()
        val (client, server) = talk(key, listOf(newKey(), key))
        assertEquals("vom Empfänger", client.get(10, TimeUnit.SECONDS))
        val (used, text) = server.get(10, TimeUnit.SECONDS)
        assertTrue(used.contentEquals(key))
        assertEquals("vom Anrufer", text)
    }

    @Test fun `mit falschem Schlüssel gibt es keine Daten`() {
        val (client, server) = talk(newKey(), listOf(newKey()))
        assertTrue(server.failure() is NotPairedException)
        assertTrue(client.failure() is IOException)
    }

    @Test fun `veränderte Daten werden abgelehnt`() {
        val key = newKey()
        val (client, server) = talk(key, listOf(key)) { b -> if (b.size in 17..67) b.also { it[b.size - 1] = (it[b.size - 1] + 1).toByte() } else b }
        assertTrue(server.failure() is IOException)
        assertTrue(client.failure() is IOException)
    }

    @Test fun `QR-Code lässt nur Adressen im eigenen Netz zu`() {
        val key = "A".repeat(43)
        val invitation = Invitation(key, 4711, listOf("192.168.1.20", "10.0.0.3"))
        assertEquals(invitation, Invitation.parse(invitation.toString()))
        assertNull(Invitation.parse("https://example.org"))
        assertNull(Invitation.parse("hamstern:1:kurz:4711:192.168.1.20"))
        assertNull(Invitation.parse("hamstern:1:$key:4711:8.8.8.8,example.org,999.1.1.1"))
        assertNull(Invitation.parse("hamstern:1:$key:99999:192.168.1.20"))
    }

    @Test fun `Koppeln per QR-Code über eine echte Verbindung`() = runBlocking {
        val andre = device("André")
        val mia = device("Mia")
        andre.quickAdd(withTimeout(10_000) { andre.data.first { it?.inbox != null } }!!.inbox!!.id, "Milch")
        val host = LanSync(context, andre, scope)
        val guest = LanSync(context, mia, scope)
        host.addresses = { listOf("127.0.0.1") }
        host.start()
        try {
            val offered = host.invite()!!
            val person = guest.join(offered)
            assertEquals("André", person?.name)
            assertEquals("Mia", withTimeout(10_000) { host.paired.first { it != null } }?.name)
            withTimeout(10_000) { mia.data.first { d -> d!!.items.any { it.item.name == "Milch" } } }
            withTimeout(10_000) { andre.data.first { it!!.persons.size == 2 } }
            assertEquals(setOf(offered.key), andre.preferences.links.value.keys)
            assertEquals(setOf(offered.key), mia.preferences.links.value.keys)
        } finally {
            host.stop()
        }
    }
}
