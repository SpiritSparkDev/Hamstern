package app.hamstern.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.widget.RemoteViews
import app.hamstern.HamsternApp
import app.hamstern.MainActivity
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.domain.formatQuantity
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Offene Artikel auf dem Startbildschirm, mit Knöpfen zum Eintippen und Einkaufen. */
class ListWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as HamsternApp
        val pending = goAsync()
        app.scope.launch {
            try {
                withTimeoutOrNull(8_000) { show(context, WidgetText.of(app.repository.data.filterNotNull().first())) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_ADD = "app.hamstern.ADD"
        const val ACTION_SHOP = "app.hamstern.SHOP"

        private fun component(context: Context) = ComponentName(context, ListWidget::class.java)

        internal fun show(context: Context, text: WidgetText) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            if (manager.getAppWidgetIds(component(context)).isEmpty()) return
            manager.updateAppWidget(component(context), views(context, text))
        }

        internal fun views(context: Context, text: WidgetText) = RemoteViews(context.packageName, R.layout.widget_list).apply {
            setTextViewText(R.id.widget_title, text.title)
            setTextViewText(R.id.widget_items, text.items)
            setViewVisibility(R.id.widget_items, if (text.items.isEmpty()) View.GONE else View.VISIBLE)
            setOnClickPendingIntent(R.id.widget_root, open(context, Intent.ACTION_MAIN))
            setOnClickPendingIntent(R.id.widget_add, open(context, ACTION_ADD))
            setOnClickPendingIntent(R.id.widget_shop, open(context, ACTION_SHOP))
        }

        private fun open(context: Context, action: String) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Abgeschaltet verschwindet das Widget auch aus der Auswahl des Startbildschirms. */
        internal fun setEnabled(context: Context, on: Boolean) = context.packageManager.setComponentEnabledSetting(
            component(context), if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
        )

        /** Fragt den Startbildschirm, ob er das Widget gleich ablegen mag. false = kann er nicht. */
        fun pin(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context) ?: return false
            return manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(component(context), null, null)
        }
    }
}

data class WidgetText(val title: String, val items: String) {
    companion object {
        private const val LINES = 12

        fun of(data: AppData): WidgetText {
            val open = data.openItems.asReversed()
            val names = open.map { row -> listOfNotNull(formatQuantity(row.item.quantity, row.item.unit), row.item.name).joinToString(" ") }
            val more = names.size - LINES
            return WidgetText(
                if (open.isEmpty()) "Alles da" else "${open.size} Artikel offen",
                (names.take(LINES) + listOfNotNull("und $more weitere".takeIf { more > 0 })).joinToString("\n"),
            )
        }
    }
}

@OptIn(FlowPreview::class)
suspend fun keepWidgetFresh(app: HamsternApp) {
    combine(app.repository.data.filterNotNull(), app.repository.preferences.features) { data, features -> WidgetText.of(data) to (Feature.WIDGET in features) }
        .distinctUntilChanged().debounce(300)
        .collect { (text, on) ->
            ListWidget.setEnabled(app, on)
            if (on) ListWidget.show(app, text)
        }
}
