package app.hamstern

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import app.hamstern.ui.HamsternRoot
import app.hamstern.ui.MAX_SHARED
import app.hamstern.ui.theme.HamsternTheme
import app.hamstern.widget.ListWidget
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as HamsternApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            HamsternTheme { HamsternRoot(app) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    // Abgeglichen wird nur, solange die App zu sehen ist.
    override fun onStart() {
        super.onStart()
        app.lanSync.start()
        app.serverSync.start()
    }

    override fun onStop() {
        app.lanSync.stop()
        app.serverSync.stop()
        app.scope.launch { app.backup.run() }
        super.onStop()
    }

    private fun receive(intent: Intent) {
        when (intent.action) {
            ListWidget.ACTION_ADD -> app.openShop.value = false
            ListWidget.ACTION_SHOP -> app.openShop.value = true
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            // Shops schicken den Produktnamen oft nur im Betreff und im Text bloß den Link.
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
            val all = if (text.startsWith("http") && text.none { it.isWhitespace() }) "$subject\n$text" else text
            if (all.isNotBlank()) app.sharedText.value = all.trim().take(MAX_SHARED)
            return
        }
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        // Nur von anderen Apps freigegebene Inhalte, keine Pfade in die eigenen Dateien.
        if (uri?.scheme == "content") app.incoming.value = uri
    }
}
