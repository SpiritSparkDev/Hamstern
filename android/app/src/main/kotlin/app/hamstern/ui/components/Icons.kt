package app.hamstern.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hamstern.R
import app.hamstern.data.Chain
import app.hamstern.data.Look
import app.hamstern.data.Person
import app.hamstern.domain.CategoryTree
import app.hamstern.ui.theme.LocalTints
import app.hamstern.ui.theme.Tint
import app.hamstern.ui.theme.neutralTint

private val DRAWABLES = LOOK_ICONS.flatMap { it.second }.associate { it.id to it.drawable }

/** Icon-Name aus der Datenbank (Tabler) auf die Ressource. */
@DrawableRes
fun categoryIcon(name: String?): Int = DRAWABLES[name] ?: R.drawable.ic_package

@Composable
fun Ic(@DrawableRes id: Int, description: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(id), description, modifier, tint)

@Composable
fun tintFor(categoryId: String?, tree: CategoryTree): Tint {
    val index = tree.mids.indexOf(tree.mid(categoryId))
    val tints = LocalTints.current
    return if (index < 0) neutralTint() else tints[index % tints.size]
}

@Composable
fun IconTile(@DrawableRes icon: Int, tint: Tint, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(modifier.size(size).background(tint.background, RoundedCornerShape(size * 0.3f)), Alignment.Center) {
        Ic(icon, null, Modifier.size(size * 0.58f), tint.icon)
    }
}

@Composable
fun CategoryTile(categoryId: String?, tree: CategoryTree, modifier: Modifier = Modifier, size: Dp = 40.dp, icon: String? = null, color: Int? = null) =
    IconTile(categoryIcon(icon?.takeIf(DRAWABLES::containsKey) ?: tree[categoryId]?.icon), color?.let { lookTint(it) } ?: tintFor(categoryId, tree), modifier, size)

/** Kachel im Aussehen eines Artikels oder Produkts. */
@Composable
fun LookTile(look: Look?, tree: CategoryTree, modifier: Modifier = Modifier, size: Dp = 40.dp) =
    CategoryTile(look?.categoryId, tree, modifier, size, look?.icon, look?.color)

@Composable
fun lookTint(color: Int): Tint = LocalTints.current.let { it[color.mod(it.size)] }

private val AVATAR_COLORS = listOf(
    0xFF8A4B1F, 0xFF2E6B4F, 0xFF3446A5, 0xFF96286A, 0xFF0D6274, 0xFF5F3796, 0xFF9B2C20, 0xFF65502F,
).map(::Color)

@Composable
fun Avatar(person: Person, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Box(
        modifier.size(size).background(AVATAR_COLORS[person.color.mod(AVATAR_COLORS.size)], CircleShape)
            .semantics { contentDescription = person.name },
        Alignment.Center,
    ) {
        Text(person.name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.48f).sp, lineHeight = (size.value * 0.5f).sp)
    }
}

/** Kette als farbiges Etikett; Text je nach Helligkeit der Farbe dunkel oder hell. */
@Composable
fun ChainBadge(chain: Chain, modifier: Modifier = Modifier, only: Boolean = false) {
    val background = Color(chain.color)
    val foreground = onColor(background)
    Box(modifier.background(background, RoundedCornerShape(6.dp))) {
        Text(
            if (only) "nur ${chain.name}" else chain.name,
            Modifier.badgePadding(),
            color = foreground,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

fun onColor(background: Color): Color = if (background.luminance() > 0.4f) Color(0xFF231A0E) else Color.White
