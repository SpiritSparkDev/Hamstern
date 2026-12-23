package app.hamstern.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.FeatureGroup
import app.hamstern.ui.Ui
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle
import app.hamstern.widget.ListWidget

/** Alle Zusatzfunktionen in Gruppen. Der Schalter neben der Überschrift gilt für die ganze Gruppe. */
@Composable
fun FeaturesScreen(ui: Ui, data: AppData) {
    val context = LocalContext.current
    val off by ui.repo.preferences.off.collectAsStateWithLifecycle()
    fun set(features: List<Feature>, on: Boolean) = ui.repo.preferences.setFeatures(features, on)

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Funktionen", ui::back)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(
                    "Was du ausschaltest, verschwindet nur aus der Oberfläche. Deine Daten bleiben und sind wieder da, wenn du es einschaltest. Die Schalter gelten nur für dieses Handy.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(FeatureGroup.entries, key = { it.name }) { group ->
                val features = Feature.entries.filter { it.group == group }
                Column {
                    SectionTitle(group.title, Modifier.padding(top = 10.dp, end = 16.dp)) {
                        Switch(features.any { it !in off }, { set(features, it) }, Modifier.semantics { contentDescription = "Alles unter ${group.title}" })
                    }
                    Panel {
                        features.forEach { feature ->
                            // Fehlt die Grundlage, bleibt der Schalter stehen, wirkt aber erst mit ihr wieder.
                            val missing = feature.needs?.takeIf { it in off }
                            FeatureRow(feature, feature !in off, missing) { set(listOf(feature), it) }
                            if (feature == Feature.WIDGET && Feature.WIDGET in data) {
                                TextButton({
                                    if (!ListWidget.pin(context)) ui.message("Halte eine freie Stelle auf dem Startbildschirm gedrückt und wähle dort Widgets")
                                }, Modifier.padding(start = 4.dp)) { Text("Auf den Startbildschirm legen") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(feature: Feature, on: Boolean, missing: Feature?, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, enabled = missing == null, role = Role.Switch, onValueChange = onChange).alpha(if (missing == null) 1f else 0.6f)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(feature.title, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (missing == null) feature.text else "Braucht „${missing.title}“",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(on && missing == null, null, enabled = missing == null)
    }
}
