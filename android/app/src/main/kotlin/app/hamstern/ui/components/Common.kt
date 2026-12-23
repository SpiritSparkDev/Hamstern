package app.hamstern.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.hamstern.R
import app.hamstern.domain.CategoryTree

fun Modifier.badgePadding() = padding(horizontal = 6.dp, vertical = 1.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HamsternTopBar(title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = {
            Column {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                if (subtitle != null) {
                    Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        navigationIcon = {
            if (onBack != null) IconButton(onBack) { Ic(R.drawable.ic_arrow_left, "Zurück") }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

/** Die eine Hauptaktion eines Bildschirms. */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Int? = null, enabled: Boolean = true) {
    Button(
        onClick,
        modifier.heightIn(min = 54.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        if (icon != null) {
            Ic(icon, null, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    if (onClick != null) Card(onClick, modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, colors = colors, content = content)
    else Card(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, colors = colors, content = content)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        action()
    }
}

@Composable
fun EmptyState(icon: Int, title: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Ic(icon, null, Modifier.size(44.dp), MaterialTheme.colorScheme.outline)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun ToggleChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Int? = null) {
    FilterChip(
        selected, onClick, { Text(text) }, modifier,
        leadingIcon = when {
            selected -> { { Ic(R.drawable.ic_check, null, Modifier.size(18.dp)) } }
            icon != null -> { { Ic(icon, null, Modifier.size(18.dp)) } }
            else -> null
        },
    )
}

/** Eingabe-Dialog mit einem Namen und optional weiteren Feldern. */
@Composable
fun NameDialog(
    title: String,
    label: String,
    initial: String = "",
    confirm: String = "Speichern",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    valid: Boolean = true,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    // Cursor ans Ende, damit man bei "Lidl " direkt weiterschreiben kann.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val name = field.text
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(horizontal = 24.dp),
        // Mit der Standardbreite misst Compose ein Fenster mit Textfeld in den Tests endlos neu.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    field, { if (it.text.length <= 80) field = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(label) },
                    singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                )
                extra()
            }
        },
        confirmButton = { TextButton({ onConfirm(name.trim()) }, enabled = name.isNotBlank() && valid) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

/** Kategorie wählen: Bereich antippen oder darunter genauer werden. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CategoryPickerSheet(
    tree: CategoryTree,
    selected: String?,
    onDismiss: () -> Unit,
    /** Nur Bereiche (mittlere Ebene) und grobe Kategorien anbieten. */
    areasOnly: Boolean = false,
    onSelect: (String?) -> Unit,
) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Kategorie wählen", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (selected != null) TextButton({ onSelect(null) }) { Text("Keine") }
                }
            }
            tree.coarse.forEach { coarse ->
                item(coarse.id) {
                    if (areasOnly) {
                        CategoryRow(coarse.id, tree, selected == coarse.id) { onSelect(coarse.id) }
                    } else {
                        Text(coarse.name, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(tree.childrenOf(coarse.id), key = { it.id }) { mid ->
                    Column {
                        CategoryRow(mid.id, tree, selected == mid.id) { onSelect(mid.id) }
                        if (!areasOnly) {
                            FlowRow(Modifier.padding(start = 52.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                tree.childrenOf(mid.id).forEach { fine ->
                                    ToggleChip(fine.name, selected == fine.id, { onSelect(fine.id) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(id: String, tree: CategoryTree, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        CategoryTile(id, tree)
        Text(tree[id]?.name.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (selected) Ic(R.drawable.ic_check, "Ausgewählt")
    }
}

/** Zahl mit Minus und Plus, etwa für Personen. */
@Composable
fun Stepper(value: Int, label: String, range: IntRange, modifier: Modifier = Modifier, onChange: (Int) -> Unit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onChange(value - 1) }, enabled = value > range.first) { Ic(R.drawable.ic_minus, "$label verringern") }
        Text("$value", Modifier.widthIn(min = 32.dp), style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconButton({ onChange(value + 1) }, enabled = value < range.last) { Ic(R.drawable.ic_plus, "$label erhöhen") }
    }
}
