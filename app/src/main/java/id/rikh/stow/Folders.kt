package id.rikh.stow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Settings, reachable from the top of every tab. */
@Composable
fun GearButton(app: AppState) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = "Settings") { app.tab = Tab.SETTINGS }, contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Settings, "Settings", tint = Sx.Dim, modifier = Modifier.size(22.dp))
    }
}

fun categoryIcon(code: String): ImageVector = when (Category.of(code)) {
    Category.DISASTER -> Icons.Filled.Warning
    Category.MEDICAL -> Icons.Filled.Favorite
    Category.JOURNALIST -> Icons.Filled.Create
    Category.TRAINING -> Icons.Filled.Build
    Category.EDUCATION -> Icons.Filled.Info
    Category.OFFICE -> Icons.Filled.AccountBox
    Category.EXPLORATION -> Icons.Filled.LocationOn
    else -> if (code.isBlank()) Icons.AutoMirrored.Filled.List else Icons.Filled.MoreVert
}

/** "13 Feb 2026" from an ISO date; blank when there is none. */
fun folderDate(iso: String): String = runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)) }.getOrDefault("")

/** The big word on a folder card: the place, or the whole name for older spaces. */
fun folderTitle(s: Space): String = if (s.isFolder && s.location.isNotBlank()) s.location else s.name

fun folderKind(s: Space): String = when {
    !s.isFolder -> "Folder"
    else -> Category.of(s.category)?.label ?: s.category.lowercase().replaceFirstChar { it.uppercase() }
}

// ---------- Home: the folders ----------

@Composable
fun HomeTab(app: AppState) {
    val today = remember { LocalDate.now() }
    val docs = app.store.docs
    val expiring = docs.count { d -> daysUntil(d.expires, today)?.let { it <= EXPIRY_WINDOW_DAYS } == true }
    val counts = folderCounts(app)
    var making by remember { mutableStateOf(false) }
    // newest folders first; folders made with a category before older plain spaces
    val folders = app.store.spaces.sortedWith(compareByDescending<Space> { it.isFolder }.thenByDescending { it.date })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoMark(30.dp)
            Spacer(Modifier.width(10.dp))
            Tx("Stow", 22.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            NetChip(app.network)
            Spacer(Modifier.width(4.dp))
            GearButton(app)
        }
        Spacer(Modifier.height(18.dp))
        Tx("Your work folders", 26.sp, weight = FontWeight.Bold, lineHeight = 32.sp)
        Spacer(Modifier.height(4.dp))
        Tx("Photos and documents for each job, read and answered on this phone, even with no signal.", 14.sp, Sx.Dim, lineHeight = 20.sp)
        if (People.asks.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth(), onClick = { app.tab = Tab.PEOPLE }) {
                Label("Waiting for your approval", color = Sx.MintHi)
                Tx("${People.asks.size} ${if (People.asks.size == 1) "person wants" else "people want"} to open a file you sent. Open People to allow.", 14.sp, lineHeight = 19.sp)
            }
        }
        if (expiring > 0) {
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth(), onClick = { app.tab = Tab.DOCS }) {
                Label("Expiring within 90 days", color = Sx.Warn)
                Tx("$expiring document${if (expiring == 1) "" else "s"} to check.", 14.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        NewFolderCard { making = true }
        folders.forEach { sp ->
            Spacer(Modifier.height(12.dp))
            FolderHero(sp, counts[sp.id] ?: (0 to 0)) { app.openFolder(sp.id) }
        }
        Spacer(Modifier.height(28.dp))
    }
    if (making) NewFolderDialog(onDismiss = { making = false }) { code, date, place ->
        making = false
        app.openFolder(app.store.addFolder(code, date, place).id)
    }
}

/** Photos and files per folder, saved and linked together. */
@Composable
fun folderCounts(app: AppState): Map<String, Pair<Int, Int>> {
    val docs = app.store.docs
    return remember(docs.toList(), Library.version, app.store.spaces.size) {
        val linked = Library.itemsLinked()
        app.store.spaces.associate { sp ->
            val mine = docs.filter { it.spaceId() == sp.id }
            val lib = linked.filter { it.space == sp.id }
            sp.id to ((mine.count { it.kind == "photo" } + lib.count { it.kind == Indexed.PHOTO }) to (mine.count { it.kind != "photo" } + lib.count { it.kind != Indexed.PHOTO }))
        }
    }
}

@Composable
private fun NewFolderCard(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).border(1.5.dp, Sx.Mint, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(Sx.Mint), contentAlignment = Alignment.Center) { Tx("+", 22.sp, Sx.Ink, FontWeight.Bold) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Tx("New folder", 16.sp, Sx.MintHi, FontWeight.SemiBold)
            Tx("Pick what it is for, then where", 12.sp, Sx.Dim)
        }
    }
}

/** A folder as a hero card: category, place, date, what is inside. */
@Composable
fun FolderHero(sp: Space, count: Pair<Int, Int>, onClick: () -> Unit) {
    val c = spaceColor(sp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 150.dp).clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(c.copy(alpha = 0.55f), Color(0xFF111A2A))))
            .border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(18.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0x33000000)), contentAlignment = Alignment.Center) {
                    Icon(categoryIcon(sp.category), null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Label(folderKind(sp).uppercase(), Modifier.weight(1f), color = Color.White)
                if (sp.isFolder) Tx(folderDate(sp.date), 13.sp, Color(0xDDFFFFFF))
            }
            Spacer(Modifier.height(14.dp))
            Tx(folderTitle(sp), 28.sp, Color.White, FontWeight.Bold, maxLines = 1)
            if (sp.isFolder) Tx(sp.name, 12.sp, Color(0xB3FFFFFF), maxLines = 1)
            Spacer(Modifier.height(12.dp))
            Tx("${count.first} photo${if (count.first == 1) "" else "s"} · ${count.second} document${if (count.second == 1) "" else "s"}", 13.sp, Color(0xE6FFFFFF), FontWeight.Medium)
        }
    }
}

// ---------- New folder ----------

/** Category first, then the place; the name is made from both and the date. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewFolderDialog(onDismiss: () -> Unit, onCreate: (code: String, date: LocalDate, place: String) -> Unit) {
    var cat by remember { mutableStateOf<Category?>(null) }
    var other by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var picking by remember { mutableStateOf(false) }
    val code = when (cat) { null -> ""; Category.OTHER -> folderWord(other, 16).ifBlank { "OTHER" }; else -> cat!!.code }
    val ok = cat != null && folderWord(place).isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Sx.Deep,
        title = { Tx(if (cat == null) "What is this folder for?" else "Where?", 19.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (cat == null) {
                    Category.entries.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { k -> CategoryTile(k, Modifier.weight(1f)) { cat = k } }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(categoryIcon(cat!!.code), null, tint = SPACE_TINT(cat!!.color), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Tx("${cat!!.label} · ${cat!!.local}", 14.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Tx("Change", 13.sp, Sx.MintHi, FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { cat = null }.padding(8.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    if (cat == Category.OTHER) {
                        SxField(other, { other = it.take(16) }, "What kind? (optional, e.g. Wedding)")
                        Spacer(Modifier.height(8.dp))
                    }
                    SxField(place, { place = it.take(40) }, "Location, e.g. Aceh or Gunung Lawu")
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(Sx.CardTop).clickable { picking = true }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.DateRange, null, tint = Sx.Dim, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Tx(date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)), 15.sp, modifier = Modifier.weight(1f))
                        Tx("Change", 13.sp, Sx.MintHi, FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(14.dp))
                    Label("Folder name")
                    Tx(if (ok) folderName(code, date, place) else folderName(code, date, "…"), 17.sp, Sx.MintHi, FontWeight.Bold)
                    Tx("Every photo and document added here is stamped with this name.", 12.sp, Sx.Dim, lineHeight = 17.sp)
                }
            }
        },
        confirmButton = {
            if (cat != null) TextButton(onClick = { if (ok) onCreate(code, date, place) }, enabled = ok) {
                Tx("Create", 15.sp, if (ok) Sx.MintHi else Sx.Dim, FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    )
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    picking = false
                }) { Tx("OK", 15.sp, Sx.MintHi, FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Tx("Cancel", 15.sp, Sx.Dim) } },
        ) { DatePicker(state) }
    }
}

private fun SPACE_TINT(i: Int): Color = spaceColor(Space("", "", i))

@Composable
private fun CategoryTile(k: Category, modifier: Modifier, onClick: () -> Unit) {
    val c = SPACE_TINT(k.color)
    Column(
        modifier.heightIn(min = 76.dp).clip(RoundedCornerShape(16.dp)).background(c.copy(alpha = 0.16f)).border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(12.dp),
    ) {
        Icon(categoryIcon(k.code), null, tint = c, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(6.dp))
        Tx(k.label, 14.sp, weight = FontWeight.SemiBold, maxLines = 1)
        Tx(k.local, 12.sp, Sx.Dim, maxLines = 1)
    }
}
