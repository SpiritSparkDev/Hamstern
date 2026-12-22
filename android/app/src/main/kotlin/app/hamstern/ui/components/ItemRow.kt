package app.hamstern.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.ItemWithRefs
import app.hamstern.domain.formatQuantity

/** Ein Artikel. Der Haken ist ein eigenes, großes Ziel; der Rest öffnet die Details. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ItemRow(
    row: ItemWithRefs,
    data: AppData,
    onCheckedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Im Einkaufsmodus: ganze Zeile hakt ab, größer, ohne die Kette, in der man gerade steht. */
    shopping: Boolean = false,
    currentChainId: String? = null,
    listName: String? = null,
    /** Hinterlegt die Zeile farbig, für Artikel von der Liste eines anderen Ladens. */
    mark: Color? = null,
    /** Erklärt die Farbe in Worten. */
    hint: String? = null,
) {
    val item = row.item
    val chains = data.chains.filter { it.id in row.chainIds && it.id != currentChainId }
    val people = row.requesterIds.mapNotNull(data::person)
    val adder = data.person(item.addedBy)?.takeIf { it.id != data.meId }
    val rowModifier = if (shopping) {
        Modifier.toggleable(item.checked, role = Role.Checkbox, onValueChange = onCheckedChange)
    } else {
        Modifier.clickable(onClickLabel = "Bearbeiten", onClick = onClick)
    }
    Row(
        modifier.fillMaxWidth().then(if (mark == null) Modifier else Modifier.marked(mark)).then(rowModifier).heightIn(min = if (shopping) 64.dp else 56.dp)
            .padding(start = 12.dp, end = 4.dp).alpha(if (item.checked) 0.55f else 1f),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        CategoryTile(item.categoryId, data.tree, size = if (shopping) 44.dp else 38.dp)
        Column(Modifier.weight(1f).padding(vertical = 8.dp), Arrangement.spacedBy(3.dp)) {
            Text(
                item.name,
                style = if (shopping) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                textDecoration = if (item.checked) TextDecoration.LineThrough else null,
            )
            val details = listOfNotNull(formatQuantity(item.quantity, item.unit), item.note, listName)
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (chains.isNotEmpty() || people.isNotEmpty() || adder != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    chains.forEach { ChainBadge(it.chain, only = item.onlyAtChain) }
                    if (people.isNotEmpty()) {
                        Text("für", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        people.forEach { Avatar(it, size = 20.dp) }
                    }
                    if (adder != null) {
                        Text("von", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Avatar(adder, size = 20.dp)
                    }
                }
            }
        }
        val check = Modifier.size(48.dp)
        if (shopping) {
            Box(check, Alignment.Center) { CheckMark(item.checked) }
        } else {
            Box(
                check.toggleable(item.checked, role = Role.Checkbox, onValueChange = onCheckedChange)
                    .semantics { contentDescription = "${item.name} abhaken" },
                Alignment.Center,
            ) { CheckMark(item.checked) }
        }
    }
}

private fun Modifier.marked(color: Color) = drawBehind {
    drawRect(color.copy(alpha = 0.16f))
    drawRect(color, size = Size(5.dp.toPx(), size.height))
}

@Composable
private fun CheckMark(checked: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        Modifier.size(28.dp),
        shape = CircleShape,
        color = if (checked) scheme.tertiary else scheme.surfaceContainerLowest,
        border = if (checked) null else BorderStroke(2.dp, scheme.outline),
    ) {
        if (checked) Box(contentAlignment = Alignment.Center) { Ic(R.drawable.ic_check, null, Modifier.size(18.dp), scheme.onTertiary) }
    }
}
