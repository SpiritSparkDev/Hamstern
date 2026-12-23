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
import app.hamstern.data.Person
import app.hamstern.domain.CategoryTree
import app.hamstern.ui.theme.LocalTints
import app.hamstern.ui.theme.Tint
import app.hamstern.ui.theme.neutralTint

/** Icon-Namen aus der Datenbank (Tabler) auf Ressourcen. */
private val CATEGORY_ICONS = mapOf(
    "apple" to R.drawable.ic_apple, "basket" to R.drawable.ic_basket, "bath" to R.drawable.ic_bath,
    "battery-2" to R.drawable.ic_battery_2, "beer" to R.drawable.ic_beer, "bone" to R.drawable.ic_bone,
    "bottle" to R.drawable.ic_bottle, "bowl-spoon" to R.drawable.ic_bowl_spoon, "bread" to R.drawable.ic_bread,
    "bulb" to R.drawable.ic_bulb, "cake" to R.drawable.ic_cake, "candy" to R.drawable.ic_candy,
    "carrot" to R.drawable.ic_carrot, "cheese" to R.drawable.ic_cheese, "coffee" to R.drawable.ic_coffee,
    "cookie" to R.drawable.ic_cookie, "dental" to R.drawable.ic_dental, "device-laptop" to R.drawable.ic_device_laptop,
    "diaper" to R.drawable.ic_diaper, "droplet" to R.drawable.ic_droplet, "egg" to R.drawable.ic_egg,
    "fish" to R.drawable.ic_fish, "glass-full" to R.drawable.ic_glass_full, "hanger" to R.drawable.ic_hanger,
    "headphones" to R.drawable.ic_headphones, "ice-cream" to R.drawable.ic_ice_cream, "leaf" to R.drawable.ic_leaf,
    "map-pin" to R.drawable.ic_map_pin, "meat" to R.drawable.ic_meat, "milk" to R.drawable.ic_milk,
    "package" to R.drawable.ic_package, "paw" to R.drawable.ic_paw, "pepper" to R.drawable.ic_pepper,
    "pig" to R.drawable.ic_pig, "pill" to R.drawable.ic_pill, "pizza" to R.drawable.ic_pizza,
    "plant-2" to R.drawable.ic_plant_2, "sausage" to R.drawable.ic_sausage, "shirt" to R.drawable.ic_shirt,
    "shoe" to R.drawable.ic_shoe, "snowflake" to R.drawable.ic_snowflake, "soup" to R.drawable.ic_soup,
    "spray" to R.drawable.ic_spray, "toilet-paper" to R.drawable.ic_toilet_paper,
    "tools-kitchen-2" to R.drawable.ic_tools_kitchen_2, "wash-machine" to R.drawable.ic_wash_machine,
    "wheat" to R.drawable.ic_wheat,
)

@DrawableRes
fun categoryIcon(name: String?): Int = CATEGORY_ICONS[name] ?: R.drawable.ic_package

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
fun CategoryTile(categoryId: String?, tree: CategoryTree, modifier: Modifier = Modifier, size: Dp = 40.dp, icon: String? = null) =
    IconTile(categoryIcon(icon ?: tree[categoryId]?.icon), tintFor(categoryId, tree), modifier, size)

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
