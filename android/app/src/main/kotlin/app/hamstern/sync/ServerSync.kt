package app.hamstern.sync

import android.util.Log
import app.hamstern.data.Feature
import app.hamstern.data.ImportException
import app.hamstern.data.Repository
import app.hamstern.data.ServerAccount
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "ServerSync"

/** So lange dauert es höchstens, bis ein diktierter Artikel auf dem offenen Handy steht. */
private const val POLL = 10_000L
private const val MAX_WAIT = 120_000L

enum class ServerState { IDLE, SYNCING, OFFLINE, FAILED }

/** Abgleich mit dem eigenen Server. Läuft wie der Abgleich im WLAN nur, solange die App offen ist. */
class ServerSync(private val repo: Repository, private val scope: CoroutineScope) {
    private val account get() = repo.preferences.server.value
    private val syncing = Mutex()
    private val refreshing = Mutex()
    private var running: Job? = null

    /** Stand der eigenen Daten und Nummer des Server-Stands beim letzten vollständigen Abgleich. */
    private var settled: String? = null
    private var revision = -1L

    private val _state = MutableStateFlow(ServerState.IDLE)
    val state: StateFlow<ServerState> = _state

    /** Was der Server zuletzt abgelehnt hat. */
    var problem: String? = null
        private set

    /** Gerade gescannter QR-Code. Angemeldet wird erst, wenn man die Adresse bestätigt hat. */
    val scanned = MutableStateFlow<LoginCode?>(null)

    /** Gerade gescannte Einladung in einen Haushalt. Beigetreten wird erst nach dem Anmelden und einer Rückfrage. */
    val invited = MutableStateFlow<InviteLink?>(null)

    fun start() {
        if (running?.isActive == true) return
        running = scope.launch {
            combine(repo.preferences.server, repo.preferences.features) { a, on -> if (a?.refreshToken != null && Feature.SERVER in on) a.url to a.email else null }
                .distinctUntilChanged().collectLatest { if (it != null) follow() }
        }
    }

    /** Was gerade noch eingetippt wurde, geht noch hinaus. */
    fun stop() {
        val wasRunning = running?.isActive == true
        running?.cancel()
        running = null
        if (wasRunning && account?.refreshToken != null && Feature.SERVER in repo.preferences.features.value) {
            scope.launch { if (repo.serverFingerprint() != settled) syncNow() }
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun follow() = coroutineScope {
        val changes = Channel<Unit>(Channel.CONFLATED)
        launch { repo.data.filterNotNull().debounce(1_500).collect { changes.trySend(Unit) } }
        var wait = POLL
        var changed = true
        while (true) {
            val ok = try {
                if ((changed && repo.serverFingerprint() != settled) || authorized { api, access -> api.revision(access) } != revision) syncNow() else true.also { _state.value = ServerState.IDLE }
            } catch (e: IOException) {
                _state.value = ServerState.OFFLINE
                false
            } catch (e: ServerException) {
                fail(e)
                false
            }
            wait = if (ok) POLL else (wait * 2).coerceAtMost(MAX_WAIT)
            changed = withTimeoutOrNull(wait) { changes.receive() } != null || !ok
        }
    }

    /** Gibt zurück, ob beide jetzt denselben Stand haben. Der Grund für ein Nein steht in [state] und [problem]. */
    suspend fun syncNow(): Boolean = syncing.withLock {
        _state.value = ServerState.SYNCING
        try {
            // Der zweite Durchgang bestätigt, was der erste mitgebracht hat, etwa zwei zusammengelegte Haushalte.
            for (attempt in 1..3) {
                val before = repo.serverFingerprint()
                val export = repo.exportForServer()
                val (merged, number) = authorized { api, access -> api.sync(access, export) }
                repo.mergeShared(merged)
                val after = repo.serverFingerprint()
                revision = number
                settled = after.takeIf { it == before }
                if (settled != null) break
            }
            repo.preferences.updateServer { it?.copy(lastSync = Instant.now()) }
            problem = null
            _state.value = ServerState.IDLE
            true
        } catch (e: IOException) {
            Log.i(TAG, "Server nicht erreichbar: ${e.message}")
            _state.value = ServerState.OFFLINE
            false
        } catch (e: ServerException) {
            fail(e)
            false
        } catch (e: ImportException) {
            problem = e.message
            _state.value = ServerState.FAILED
            false
        }
    }

    private fun fail(e: ServerException) {
        Log.w(TAG, "Server lehnt ab: ${e.code}")
        problem = e.message
        _state.value = ServerState.FAILED
    }

    // --- Konto ----------------------------------------------------------------------------------

    @Throws(IOException::class, ServerException::class)
    suspend fun login(url: String, email: String, password: String) =
        connect(url, ServerApi(url).login(LoginBody(email.trim(), password)))

    @Throws(IOException::class, ServerException::class)
    suspend fun login(scanned: LoginCode) = connect(scanned.url, ServerApi(scanned.url).login(CodeBody(scanned.code)))

    @Throws(IOException::class, ServerException::class)
    suspend fun register(url: String, email: String, password: String, code: String, inviteCode: String? = null) {
        val name = repo.data.value?.let { it.person(it.meId) }?.name ?: email.substringBefore('@')
        connect(url, ServerApi(url).register(RegisterBody(name, email.trim(), password, code.trim().ifEmpty { null }, inviteCode)))
    }

    private fun connect(url: String, answer: TokenAnswer) {
        settled = null
        revision = -1
        problem = null
        _state.value = ServerState.IDLE
        repo.preferences.updateServer { ServerAccount(url, answer.user.email, answer.accessToken, answer.refreshToken, expiry(answer)) }
    }

    /** Die Listen bleiben auf dem Handy und auf dem Server. */
    suspend fun logout() {
        val old = account
        repo.preferences.updateServer { null }
        try {
            old?.refreshToken?.let { ServerApi(old.url).logout(it) }
        } catch (e: IOException) {
            Log.i(TAG, "Abmeldung kam nicht an: ${e.message}")
        } catch (e: ServerException) {
            Log.i(TAG, "Abmeldung abgelehnt: ${e.code}")
        }
    }

    // --- Haushalt -------------------------------------------------------------------------------

    suspend fun household(): HouseholdAnswer = authorized { api, access -> api.household(access) }
    suspend fun invite(): InviteAnswer = authorized { api, access -> api.invite(access) }
    suspend fun checkInvite(code: String): InvitePreview = authorized { api, access -> api.checkInvite(access, code) }

    /** Vorher muss der Server alles von hier kennen, denn er legt dabei Haushalte und Töpfe zusammen. */
    suspend fun join(code: String) = move { api, access -> api.join(access, code) }
    suspend fun leave() = move { api, access -> api.leave(access) }

    private suspend fun move(block: suspend (ServerApi, String) -> Unit) {
        if (!syncNow()) throw if (state.value == ServerState.OFFLINE) IOException("Server nicht erreichbar") else ServerException(0, "sync_failed", problem.orEmpty())
        authorized(block)
        settled = null
        revision = -1
        syncNow()
    }

    suspend fun assistants(): AssistantsAnswer = authorized { api, access -> api.assistants(access) }
    suspend fun removeAssistant(id: String) = authorized { api, access -> api.removeAssistant(access, id) }

    /** Ruft [block] mit gültigem Access-Token auf und erneuert es vorher oder nach einer Ablehnung. */
    private suspend fun <T> authorized(block: suspend (ServerApi, String) -> T): T {
        val current = account ?: throw signedOut()
        val access = current.accessToken?.takeIf { current.expiresAt.isAfter(Instant.now()) } ?: refresh(current.accessToken)
        return try {
            block(ServerApi(current.url), access)
        } catch (e: ServerException) {
            if (e.status != 401) throw e
            block(ServerApi(current.url), refresh(access))
        }
    }

    /** Nicht abbrechbar: Ginge das neue Token beim Schließen der App verloren, müsste man sich neu anmelden. */
    private suspend fun refresh(old: String?): String = withContext(NonCancellable) {
        refreshing.withLock {
            val current = account ?: throw signedOut()
            // Ein anderer Aufruf war schneller.
            if (current.accessToken != null && current.accessToken != old && current.expiresAt.isAfter(Instant.now())) return@withLock current.accessToken
            val token = current.refreshToken ?: throw signedOut()
            val answer = try {
                ServerApi(current.url).refresh(token)
            } catch (e: ServerException) {
                if (e.status != 401) throw e
                repo.preferences.updateServer { if (it?.refreshToken == token) it.copy(accessToken = null, refreshToken = null) else it }
                throw signedOut()
            }
            repo.preferences.updateServer { if (it?.refreshToken == token) it.copy(accessToken = answer.accessToken, refreshToken = answer.refreshToken, expiresAt = expiry(answer)) else it }
            answer.accessToken
        }
    }

    private fun signedOut() = ServerException(401, "signed_out", "Bitte melde dich neu am Server an")

    /** Etwas früher, damit das Token nicht unterwegs abläuft. */
    private fun expiry(answer: TokenAnswer) = Instant.now().plusSeconds(answer.expiresIn - 30)
}
