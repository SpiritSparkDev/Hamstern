package app.hamstern

import android.app.Application
import app.hamstern.data.HamsternDb
import app.hamstern.data.Preferences
import app.hamstern.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HamsternApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repository by lazy { Repository(HamsternDb.open(this), Preferences(this), scope) }

    override fun onCreate() {
        super.onCreate()
        scope.launch { repository.prepare() }
    }
}
