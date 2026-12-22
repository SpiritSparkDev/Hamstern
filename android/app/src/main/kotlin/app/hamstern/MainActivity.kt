package app.hamstern

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.hamstern.ui.HamsternRoot
import app.hamstern.ui.theme.HamsternTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as HamsternApp
        setContent {
            HamsternTheme { HamsternRoot(app.repository, app.scope) }
        }
    }
}
