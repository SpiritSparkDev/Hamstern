package app.hamstern.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.look
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.ItemWithRefs
import app.hamstern.domain.formatCents
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.hostOf
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Ein Artikel. Der Haken ist ein eigenes, großes Ziel; der Rest öffnet die Details. */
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
    currentStoreId: String? = null,
    /** Öffnet das Verschieben, über die drei Punkte vor dem Namen oder per Wischen zur Seite. */
    onMove: (() -> Unit)? = null,
    /** Öffnet, wofür der Artikel laut Gerichte-Planer gebraucht wird. Ohne steht der Hinweis nur da. */
    onNeeds: (() -> Unit)? = null,
) {
    if (onMove == null) {
        RowContent(row, data, onCheckedChange, onClick, modifier, shopping, currentChainId, listName, mark, hint, currentStoreId, null, onNeeds)
    } else {
        SwipeToMove(onMove, modifier) {
            RowContent(row, data, onCheckedChange, onClick, Modifier, shopping, currentChainId, listName, mark, hint, currentStoreId, onMove, onNeeds)
        }
    }
}

/** Zieht die Zeile mit dem Finger mit. Sie federt immer zurück, weit genug gezogen öffnet sich das Verschieben. */
@Composable
private fun SwipeToMove(onMove: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    val pulled = offset.value
    Box(
        modifier.clipToBounds().draggable(
            rememberDraggableState { delta -> scope.launch { offset.snapTo((offset.value + delta).coerceIn(-threshold * 2, threshold * 2)) } },
            Orientation.Horizontal,
            onDragStopped = {
                val far = abs(offset.value) >= threshold
                launch { offset.animateTo(0f) }
                if (far) onMove()
            },
        ),
    ) {
        if (pulled != 0f) {
            val ready = abs(pulled) >= threshold
            Box(
                Modifier.matchParentSize().background(if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 20.dp),
                if (pulled > 0) Alignment.CenterStart else Alignment.CenterEnd,
            ) { Ic(R.drawable.ic_arrows_exchange, null, tint = MaterialTheme.colorScheme.onSurface) }
        }
        Box(Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }.then(if (pulled != 0f) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowContent(
    row: ItemWithRefs,
    data: AppData,
    onCheckedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    shopping: Boolean,
    currentChainId: String?,
    listName: String?,
    mark: Color?,
    hint: String?,
    currentStoreId: String?,
    onMove: (() -> Unit)?,
    onNeeds: (() -> Unit)?,
) {
    val item = row.item
    val chains = data.chains.filter { it.id in row.chainIds && it.id != currentChainId }
    val people = if (Feature.REQUESTERS in data) row.requesterIds.mapNotNull(data::person) else emptyList()
    val adder = data.person(item.addedBy)?.takeIf { it.id != data.meId }
    val rowModifier = if (shopping) {
        Modifier.toggleable(item.checked, role = Role.Checkbox, onValueChange = onCheckedChange)
    } else {
        Modifier.clickable(onClickLabel = "Bearbeiten", onClick = onClick)
    }
    Row(
        modifier.fillMaxWidth().then(if (mark == null) Modifier else Modifier.marked(mark)).then(rowModifier).heightIn(min = if (shopping) 64.dp else 56.dp)
            .padding(start = if (onMove == null) 12.dp else 0.dp, end = 4.dp).alpha(if (item.checked) 0.55f else 1f),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (onMove != null) {
            // Die Kachel rückt an die Punkte heran, sonst verliert der Name zu viel Platz.
            Box(Modifier.width(36.dp)) {
                IconButton(onMove, Modifier.requiredSize(48.dp)) {
                    Ic(R.drawable.ic_dots_vertical, "${item.name} verschieben", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        LookTile(item.look, data.tree, size = if (shopping) 44.dp else 38.dp)
        Column(Modifier.weight(1f).padding(vertical = 8.dp), Arrangement.spacedBy(3.dp)) {
            Text(
                item.name,
                style = if (shopping) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                textDecoration = if (item.checked) TextDecoration.LineThrough else null,
            )
            val price = data.prices.estimate(item, currentChainId ?: data.likelyChain(row), currentStoreId)
            val details = listOfNotNull(formatQuantity(item.quantity, item.unit), item.note, item.url?.takeIf { Feature.LINKS in data }?.let(::hostOf), listName, price?.let { "ca. ${formatCents(it.cents)}" })
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            data.plan.describe(item.id)?.let { needs ->
                Row(
                    if (onNeeds == null) Modifier else Modifier.clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Menge anpassen", onClick = onNeeds).heightIn(min = 48.dp).padding(end = 8.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
                ) {
                    Ic(R.drawable.ic_tools_kitchen_2, null, Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
                    Text("Für $needs", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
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
