package id.rikh.stow

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------- Tokens ----------

object Sx {
    val Ink = Color(0xFF0D1420)
    val Deep = Color(0xFF111D2B)
    val Tide = Color(0xFF12303A)
    val Mint = Color(0xFF3FD0AE)
    val MintHi = Color(0xFF7CE3CB)
    val Paper = Color(0xFFF2F5F7)
    val Dim = Color(0xB8F2F5F7)
    val Good = Color(0xFF5CCB8A)
    val Warn = Color(0xFFF0B03C)
    val Bad = Color(0xFFEF6B5A)
    val Stroke = Color(0x2EFFFFFF)
    val FieldFill = Color(0x14FFFFFF)
    val CardTop = Color(0xFF18283A)
    val CardBottom = Color(0xFF131F2E)
}

// ---------- Text ----------

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun jakarta(weight: Int) = Font(
    R.font.plus_jakarta_sans, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

/** Plus Jakarta Sans (SIL Open Font License), one variable font file. */
val Jakarta = FontFamily(jakarta(400), jakarta(500), jakarta(600), jakarta(700), jakarta(800))

@Composable
fun Tx(
    text: String,
    size: TextUnit = 14.sp,
    color: Color = Sx.Paper,
    weight: FontWeight = FontWeight.Normal,
    spacing: TextUnit = 0.sp,
    modifier: Modifier = Modifier,
    align: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    lineHeight: TextUnit = TextUnit.Unspecified,
) = Text(
    text = text, modifier = modifier, color = color, fontSize = size, fontWeight = weight, fontFamily = Jakarta,
    letterSpacing = spacing, textAlign = align, lineHeight = lineHeight,
    overflow = TextOverflow.Ellipsis, maxLines = maxLines,
)

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = Sx.Dim, size: TextUnit = 11.sp) =
    Tx(text.uppercase(), size, color, FontWeight.SemiBold, 1.6.sp, modifier)

// ---------- Background ----------

@Composable
fun AppBackground(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Sx.Ink, 0.55f to Sx.Deep, 1f to Sx.Tide)),
        content = content,
    )
}

// ---------- Building blocks ----------

val CardShape = RoundedCornerShape(22.dp)
val CardFill: Brush = Brush.verticalGradient(listOf(Sx.CardTop, Sx.CardBottom))

@Composable
fun SxCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    var m = modifier.clip(CardShape).background(CardFill).border(1.dp, Sx.Stroke, CardShape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(padding), content = content)
}

@Composable
fun SxButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    val brush = if (enabled) Brush.horizontalGradient(listOf(Sx.Mint, Sx.MintHi)) else SolidColor(Color(0x26FFFFFF))
    Box(
        modifier.fillMaxWidth().height(54.dp).clip(shape).background(brush).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) { Tx(text, 16.sp, if (enabled) Sx.Ink else Sx.Dim, FontWeight.Bold, 0.3.sp, maxLines = 1) }
}

@Composable
fun SxOutlineButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Sx.MintHi, onClick: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier.height(50.dp).clip(shape).border(1.5.dp, if (enabled) color else Sx.Stroke, shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) { Tx(text, 14.sp, if (enabled) color else Sx.Dim, FontWeight.Bold, 0.3.sp, maxLines = 1) }
}

@Composable
fun Chip(text: String, modifier: Modifier = Modifier, color: Color = Sx.MintHi, filled: Boolean = false, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(50)
    var m = modifier.clip(shape)
    m = if (filled) m.background(color) else m.background(Color(0x1AFFFFFF)).border(1.dp, color.copy(alpha = 0.7f), shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Box(m.padding(horizontal = 11.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
        Tx(text, 11.sp, if (filled) Sx.Ink else color, FontWeight.SemiBold, 0.4.sp, maxLines = 1)
    }
}

@Composable
fun NetChip(net: Net, modifier: Modifier = Modifier) = when (net) {
    Net.OFFLINE -> Chip("Offline", modifier, Sx.Warn)
    Net.WIFI -> Chip("Online · Wi-Fi", modifier, Sx.Dim)
    Net.CELLULAR -> Chip("Online · mobile data", modifier, Sx.Dim)
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Sx.Paper)
            }
        } else Spacer(Modifier.width(12.dp))
        Tx(title, 20.sp, Sx.Paper, FontWeight.Bold, modifier = Modifier.weight(1f).padding(horizontal = 6.dp), maxLines = 1)
        if (trailing != null) {
            trailing()
            Spacer(Modifier.width(12.dp))
        }
    }
}

@Composable
fun SxField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minHeight: Dp = 48.dp,
    textSize: TextUnit = 16.sp,
    leading: ImageVector? = null,
    action: ImeAction = ImeAction.Default,
    onAction: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        textStyle = TextStyle(color = Sx.Paper, fontSize = textSize, fontFamily = Jakarta),
        cursorBrush = SolidColor(Sx.Mint),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = action),
        keyboardActions = KeyboardActions(onAny = { onAction?.invoke() }),
        decorationBox = { inner ->
            Row(
                Modifier.clip(shape).background(Sx.FieldFill).border(1.dp, Sx.Stroke, shape)
                    .heightIn(min = minHeight).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                if (leading != null) {
                    Icon(leading, null, tint = Sx.Dim, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Tx(placeholder, textSize, Sx.Paper.copy(alpha = 0.5f), maxLines = if (singleLine) 1 else 3)
                    inner()
                }
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
            }
        },
    )
}

@Composable
fun <T> SxDropdown(value: T, options: List<T>, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(shape).background(Sx.FieldFill).border(1.dp, Sx.Stroke, shape)
                .clickable { open = true }.heightIn(min = 48.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tx(label(value), 16.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Icon(Icons.Filled.KeyboardArrowDown, null, tint = Sx.Paper)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(label(o)) }, onClick = { open = false; onSelect(o) }) }
        }
    }
}

@Composable
fun IconChip(icon: ImageVector, size: Dp = 38.dp, tint: Color = Sx.Paper) {
    Box(Modifier.size(size).clip(CircleShape).background(Color(0x24FFFFFF)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

@Composable
fun Divider(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(Sx.Stroke))

@Composable
fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Sx.Dim)

/** Green check when code confirmed the value in the document, amber warning when it could not. */
/** One detail being checked: its label small on top, the value below, the check mark and a remove button. */
@Composable
fun FactEditor(label: String, onLabel: (String) -> Unit, value: String, onValue: (String) -> Unit, found: Boolean, onRemove: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Sx.FieldFill).border(1.dp, if (value.isNotBlank() && !found) Sx.Warn.copy(alpha = 0.6f) else Sx.Stroke, shape)
        .padding(start = 14.dp, top = 6.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (label.isEmpty()) Text("Label", color = Sx.Dim.copy(alpha = 0.6f), fontSize = 12.sp, fontFamily = Jakarta)
                BasicTextField(label, onLabel, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(color = Sx.Dim, fontSize = 12.sp, fontFamily = Jakarta, fontWeight = FontWeight.SemiBold),
                    cursorBrush = SolidColor(Sx.Mint), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            }
            Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = "Remove this detail", onClick = onRemove), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Remove this detail", tint = Sx.Dim, modifier = Modifier.size(16.dp))
            }
        }
        Row(Modifier.padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text("Value", color = Sx.Dim.copy(alpha = 0.6f), fontSize = 16.sp, fontFamily = Jakarta)
                BasicTextField(value, onValue, modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(color = Sx.Paper, fontSize = 16.sp, fontFamily = Jakarta, fontWeight = FontWeight.Medium),
                    cursorBrush = SolidColor(Sx.Mint))
            }
            if (value.isNotBlank()) { Spacer(Modifier.width(8.dp)); VerifyMark(found) }
        }
    }
}

@Composable
fun VerifyMark(ok: Boolean, size: Dp = 18.dp) = Icon(
    if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
    if (ok) "Found in the text read from the photo" else "Not found in the text read from the photo",
    tint = if (ok) Sx.Good else Sx.Warn, modifier = Modifier.size(size),
)

@Composable
fun Thumb(path: String, size: Dp, modifier: Modifier = Modifier) {
    val bmp = remember(path) { if (path.isBlank()) null else runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull() }
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.size(size).clip(shape).background(Color(0x24FFFFFF)), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else PageGlyph(size * 0.5f, Sx.Dim)
    }
}

// ---------- Bottom bar ----------

val NavBarHeight = 68.dp
private val NavRaise = 11.dp

/** Four tabs with a round "add a document" button in the middle. */
@Composable
fun BottomNav(tab: Tab, modifier: Modifier = Modifier, onAdd: () -> Unit, onSelect: (Tab) -> Unit) {
    Box(modifier.fillMaxWidth().height(NavBarHeight + NavRaise)) {
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(NavBarHeight).background(Sx.Ink.copy(alpha = 0.94f)),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem("Home", Icons.Filled.Home, tab == Tab.HOME) { onSelect(Tab.HOME) }
            NavItem("All files", Icons.AutoMirrored.Filled.List, tab == Tab.DOCS) { onSelect(Tab.DOCS) }
            Spacer(Modifier.width(76.dp))
            NavItem("Ask", Icons.Filled.Search, tab == Tab.ASK) { onSelect(Tab.ASK) }
            NavItem("People", Icons.Filled.Person, tab == Tab.PEOPLE) { onSelect(Tab.PEOPLE) }
        }
        Box(
            Modifier.align(Alignment.TopCenter).size(72.dp).clip(CircleShape).background(Sx.Ink).padding(5.dp)
                .clip(CircleShape).background(Brush.linearGradient(listOf(Sx.Mint, Sx.MintHi)))
                .clickable(onClickLabel = "Add a document", onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) { PlusGlyph(28.dp, Sx.Ink) }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val tint = if (selected) Sx.Mint else Sx.Dim
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).widthIn(min = 64.dp).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(2.dp))
        Tx(label, 10.sp, tint, FontWeight.SemiBold, 0.3.sp, maxLines = 1)
    }
}

// ---------- Glyphs drawn in code ----------

@Composable
fun LogoMark(dp: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(dp)) {
    val s = size.width
    val page = Path().apply {
        moveTo(s * .20f, s * .08f); lineTo(s * .62f, s * .08f); lineTo(s * .82f, s * .28f)
        lineTo(s * .82f, s * .92f); lineTo(s * .20f, s * .92f); close()
    }
    drawPath(page, Sx.Paper)
    val fold = Path().apply { moveTo(s * .62f, s * .08f); lineTo(s * .62f, s * .28f); lineTo(s * .82f, s * .28f); close() }
    drawPath(fold, Color(0xFFB9C6CF))
    val check = Path().apply { moveTo(s * .34f, s * .58f); lineTo(s * .46f, s * .70f); lineTo(s * .68f, s * .46f) }
    drawPath(check, Color(0xFF1FA98C), style = Stroke(s * .09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
fun PageGlyph(dp: Dp, tint: Color = Sx.Paper) = Canvas(Modifier.size(dp)) {
    val s = size.width
    val st = Stroke(s * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val page = Path().apply {
        moveTo(s * .22f, s * .10f); lineTo(s * .60f, s * .10f); lineTo(s * .80f, s * .30f)
        lineTo(s * .80f, s * .90f); lineTo(s * .22f, s * .90f); close()
    }
    drawPath(page, tint, style = st)
    drawLine(tint, Offset(s * .36f, s * .52f), Offset(s * .66f, s * .52f), s * .07f, StrokeCap.Round)
    drawLine(tint, Offset(s * .36f, s * .70f), Offset(s * .58f, s * .70f), s * .07f, StrokeCap.Round)
}

private val SPACE_PALETTE = listOf(
    Color(0xFF5FE3C0), Color(0xFFFFB86B), Color(0xFF8FB7FF), Color(0xFFFF8FA3), Color(0xFFC6A7FF), Color(0xFFFFE07A),
    Color(0xFF7FD4FF), Color(0xFFB8C4D6),
)

fun spaceColor(s: Space): Color = SPACE_PALETTE[Math.floorMod(s.color, SPACE_PALETTE.size)]

@Composable
fun PlusGlyph(dp: Dp, tint: Color = Sx.Paper) = Canvas(Modifier.size(dp)) {
    val s = size.width
    val w = s * 0.12f
    drawLine(tint, Offset(s * .5f, s * .14f), Offset(s * .5f, s * .86f), w, StrokeCap.Round)
    drawLine(tint, Offset(s * .14f, s * .5f), Offset(s * .86f, s * .5f), w, StrokeCap.Round)
}

@Composable
fun CameraGlyph(dp: Dp, tint: Color = Sx.Paper) = Canvas(Modifier.size(dp)) {
    val s = size.width
    val st = Stroke(s * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawRoundRect(tint, Offset(s * .08f, s * .26f), Size(s * .84f, s * .58f), CornerRadius(s * .12f), style = st)
    val top = Path().apply { moveTo(s * .34f, s * .26f); lineTo(s * .40f, s * .14f); lineTo(s * .60f, s * .14f); lineTo(s * .66f, s * .26f) }
    drawPath(top, tint, style = st)
    drawCircle(tint, s * .15f, Offset(s * .50f, s * .55f), style = st)
}

@Composable
fun FolderGlyph(dp: Dp, tint: Color = Sx.Paper) = Canvas(Modifier.size(dp)) {
    val s = size.width
    val st = Stroke(s * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p = Path().apply {
        moveTo(s * .10f, s * .26f); lineTo(s * .40f, s * .26f); lineTo(s * .48f, s * .36f); lineTo(s * .90f, s * .36f)
        lineTo(s * .90f, s * .80f); lineTo(s * .10f, s * .80f); close()
    }
    drawPath(p, tint, style = st)
}

@Composable
fun BoltGlyph(dp: Dp, tint: Color = Sx.Paper, filled: Boolean = false) = Canvas(Modifier.size(dp)) {
    val s = size.width
    val p = Path().apply {
        moveTo(s * .58f, s * .08f); lineTo(s * .24f, s * .56f); lineTo(s * .46f, s * .56f)
        lineTo(s * .40f, s * .92f); lineTo(s * .76f, s * .42f); lineTo(s * .54f, s * .42f); close()
    }
    if (filled) drawPath(p, tint) else drawPath(p, tint, style = Stroke(s * 0.07f, join = StrokeJoin.Round))
}
