package id.rikh.stow

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

const val EXPIRY_WINDOW_DAYS = 90L

// ---------- Tabs ----------

@Composable
fun TabsScreen(app: AppState) {
    var adding by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.importUri(uri, "")
    }
    val chooseFile: () -> Unit = { adding = false; pick.launch(PICK_TYPES) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(bottom = NavBarHeight)) {
            when (app.tab) {
                Tab.HOME -> HomeTab(app)
                Tab.DOCS -> DocsTab(app, chooseFile)
                Tab.ASK -> AskTab(app)
                Tab.PEOPLE -> PeopleTab(app)
                Tab.SETTINGS -> SettingsTab(app)
            }
        }
        BottomNav(app.tab, Modifier.align(Alignment.BottomCenter), onAdd = { adding = true }) { app.tab = it }
        if (adding) AddSheet(app, onClose = { adding = false }, onCamera = { adding = false; app.go(Route.Capture) }, onFile = chooseFile)
        app.pendingPack?.let { uri ->
            OpenSealedDialog(app.passphraseError, app.transferBusy, onDismiss = { app.pendingPack = null; app.passphraseError = "" }) { pass -> app.openPack(uri, pass) }
        }
    }
}

/** Documents per space: saved ones plus those read from albums and folders linked to it. */
@Composable
fun spaceCounts(app: AppState): Map<String, Int> {
    val docs = app.store.docs
    return remember(docs.toList(), Library.version, app.store.spaces.size) {
        val linked = Library.itemsLinked().groupingBy { it.space }.eachCount()
        val ids = app.store.spaces.map { it.id }.toSet()
        // items linked to a space that no longer exists still count in "All" (key "" is only summed)
        app.store.spaces.associate { sp -> sp.id to docs.count { it.spaceId() == sp.id } + (linked[sp.id] ?: 0) } +
            ("" to linked.filterKeys { it !in ids }.values.sum())
    }
}

/** Where the document goes, then the two ways to add it; shown when the + button is tapped. */
@Composable
private fun AddSheet(app: AppState, onClose: () -> Unit, onCamera: () -> Unit, onFile: () -> Unit) {
    BackHandler(onBack = onClose)
    var naming by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color(0xCC060A12)).pointerInput(Unit) { detectTapGestures { onClose() } }) {
        Column(
            Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = NavBarHeight + 28.dp).fillMaxWidth()
                .clip(CardShape).background(Sx.Ink).border(1.dp, Sx.Stroke, CardShape)
                .pointerInput(Unit) { detectTapGestures { } }.padding(vertical = 8.dp)
        ) {
            Label("Which folder?", Modifier.padding(start = 18.dp, top = 10.dp, bottom = 8.dp))
            SpaceChips(app, Modifier.padding(horizontal = 18.dp), selected = setOf(app.currentSpace), onNew = { naming = true }) { app.chooseSpace(it) }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.padding(horizontal = 18.dp)) { Divider() }
            AddOption("Take a photo", "Photograph a paper document", onCamera) { CameraGlyph(26.dp, Sx.Mint) }
            Box(Modifier.padding(horizontal = 18.dp)) { Divider() }
            AddOption("Choose a file", "Photo, PDF, Word (.docx) or text file", onFile) { FolderGlyph(26.dp, Sx.Mint) }
        }
    }
    if (naming) NewFolderDialog(onDismiss = { naming = false }) { k, d, w -> naming = false; app.chooseSpace(app.store.addFolder(k, d, w).id) }
}

/** One chip per space, plus "New". Selected chips are filled in the space's colour. */
@Composable
fun SpaceChips(
    app: AppState, modifier: Modifier = Modifier, selected: Set<String>, all: Boolean = false, onAll: () -> Unit = {},
    onNew: (() -> Unit)? = null, counts: Map<String, Int>? = null, onPick: (String) -> Unit,
) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun n(id: String?) = counts?.let { c -> " " + (if (id == null) c.values.sum() else c[id] ?: 0) } ?: ""
        if (all) Chip("All" + n(null), filled = selected.isEmpty(), onClick = onAll)
        app.store.spaces.forEach { sp -> Chip(sp.name + n(sp.id), color = spaceColor(sp), filled = sp.id in selected) { onPick(sp.id) } }
        if (onNew != null) Chip("+ New", color = Sx.Dim, onClick = onNew)
    }
}

@Composable
fun NewSpaceDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sx.Deep,
        title = { Tx("New space", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column {
                Tx("One space per area, for example Medical, Disaster response, Car, Work.", 13.sp, Sx.Dim, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                SxField(name, { name = it.take(30) }, "Name")
                if (name.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Tx("Search it with #${tagOf(name)}", 12.sp, Sx.MintHi)
                }
            }
        },
        confirmButton = { TextButton(onClick = { if (tagOf(name).isNotEmpty()) onCreate(name) }, enabled = tagOf(name).isNotEmpty()) { Tx("Create", 15.sp, Sx.MintHi, FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    )
}

@Composable
private fun AddOption(title: String, sub: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        icon()
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Tx(title, 16.sp, weight = FontWeight.SemiBold)
            Tx(sub, 12.sp, Sx.Dim)
        }
        Chevron()
    }
}

@Composable
private fun ExpiryChip(d: Doc, today: LocalDate) {
    val days = daysUntil(d.expires, today) ?: return
    when {
        days < 0 -> Chip("Expired", color = Sx.Bad)
        days == 0L -> Chip("Expires today", color = Sx.Bad)
        days <= EXPIRY_WINDOW_DAYS -> Chip("in $days days", color = Sx.Warn)
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun DocRow(
    d: Doc, today: LocalDate, space: Space? = null,
    selecting: Boolean = false, selected: Boolean = false, onLongClick: (() -> Unit)? = null, onDelete: (() -> Unit)? = null, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) Color(0x2234D1B0) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select").padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) { SelectDot(selected); Spacer(Modifier.width(12.dp)) }
        Thumb(d.thumbPath, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Tx(d.title, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
            val sub = d.facts.firstOrNull()?.let { "${d.type.label} · ${it.value}" } ?: d.type.label
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (space != null) {
                    Tx(space.tag, 12.sp, spaceColor(space), FontWeight.SemiBold, maxLines = 1)
                    Tx(" · ", 12.sp, Sx.Dim)
                }
                if (d.owner.isNotBlank()) {
                    Tx("by ${d.owner}", 12.sp, Sx.MintHi, FontWeight.Medium, maxLines = 1)
                    Tx(" · ", 12.sp, Sx.Dim)
                }
                Tx(sub, 12.sp, Sx.Dim, maxLines = 1)
            }
        }
        Spacer(Modifier.width(8.dp))
        ExpiryChip(d, today)
        if (!selecting) { if (onDelete != null) TrashButton(onDelete) else Chevron() }
    }
}

@Composable
private fun SendButton(enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(if (enabled) Sx.Mint else Color(0x24FFFFFF)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.AutoMirrored.Filled.Send, "Ask", tint = if (enabled) Sx.Ink else Sx.Dim, modifier = Modifier.size(18.dp)) }
}

@Composable
private fun ModelLine(app: AppState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (app.modelReady) Sx.Good else Sx.Warn))
        Spacer(Modifier.width(8.dp))
        Tx("On-device model: ${app.modelStatus}", 12.sp, Sx.Dim, maxLines = 2, lineHeight = 16.sp)
    }
}

@Composable
private fun StatTile(label: String, value: Int, caption: String, icon: ImageVector, fill: Brush, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight().clip(CardShape).background(fill).border(1.dp, Sx.Stroke, CardShape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Tx(label, 13.sp, Sx.Paper, FontWeight.Medium, lineHeight = 17.sp, modifier = Modifier.weight(1f))
            IconChip(icon, 34.dp)
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Tx(value.toString(), 36.sp, weight = FontWeight.SemiBold, lineHeight = 38.sp)
                Tx(caption, 12.sp, Sx.Dim, maxLines = 1)
            }
            IconChip(Icons.AutoMirrored.Filled.ArrowForward, 28.dp)
        }
    }
}

// ---------- Documents ----------

@Composable
fun DocsTab(app: AppState, chooseFile: () -> Unit, folder: String? = null) {
    val docs = app.store.docs
    val today = remember { LocalDate.now() }
    var space by remember(folder) { mutableStateOf(folder) }
    var kind by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }
    val inSpace = docs.filter { space == null || it.spaceId() == space }
    val shown = inSpace.filter { kind.isEmpty() || it.kind == kind }
    // photos and files from albums and folders linked to the chosen space
    val lib = remember(space, Library.version) { space?.let { Library.itemsIn(it) } ?: Library.itemsLinked() }
    val libShown = lib.filter { kind.isEmpty() || it.kind == kind }
    val picked = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var selectMode by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var single by remember { mutableStateOf<String?>(null) }
    val selecting = selectMode || picked.isNotEmpty()
    BackHandler(enabled = selecting) { picked.clear(); selectMode = false }
    val toggle = { id: String -> if (id in picked) picked.remove(id) else picked.add(id); Unit }
    Column(Modifier.fillMaxSize()) {
        val total = remember(docs.size, Library.version) { docs.size + Library.itemsLinked().size }
        var sharing by remember { mutableStateOf(false) }
        if (selecting) {
            // selection bar: close, count, select all, delete
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = "Stop selecting") { picked.clear(); selectMode = false }, contentAlignment = Alignment.Center) {
                    Tx("✕", 20.sp, Sx.Paper)
                }
                Tx("${picked.size} selected", 20.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                val every = shown.map { it.id } + libShown.take(200).map { it.uri }
                val all = every.isNotEmpty() && every.all { it in picked }
                Tx(if (all) "None" else "All", 15.sp, Sx.MintHi, FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable { if (all) picked.removeAll(every.toSet()) else every.forEach { if (it !in picked) picked.add(it) } }.padding(horizontal = 12.dp, vertical = 10.dp))
                Spacer(Modifier.width(4.dp))
                Row(
                    Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(if (picked.isEmpty()) Color(0x24FFFFFF) else Sx.Bad)
                        .clickable(enabled = picked.isNotEmpty()) { confirmDelete = true }.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { Tx("Delete", 14.sp, if (picked.isEmpty()) Sx.Dim else Color.White, FontWeight.SemiBold) }
            }
        } else if (folder != null) {
            FolderHeader(app, app.store.space(folder), canSelect = inSpace.isNotEmpty() || lib.isNotEmpty(), onSelect = { selectMode = true }, onShare = { sharing = true })
        } else TopBar("All files", null, trailing = {
            Tx("$total", 14.sp, Sx.Dim)
            Spacer(Modifier.width(6.dp))
            if (docs.isNotEmpty() || lib.isNotEmpty()) {
                Tx("Select", 14.sp, Sx.MintHi, FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable { selectMode = true }.padding(horizontal = 10.dp, vertical = 10.dp))
                Spacer(Modifier.width(4.dp))
            }
            ShareButton { sharing = true }
            GearButton(app)
        })
        if (sharing) ShareSpacesDialog(app, setOfNotNull(space)) { sharing = false }
        if (folder == null) SpaceChips(app, Modifier.padding(horizontal = 20.dp), selected = setOfNotNull(space), all = true, onAll = { space = null }, onNew = { naming = true },
            counts = spaceCounts(app)) {
            space = if (space == it) null else it
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("" to "All", "photo" to "Photos", "file" to "Documents").forEach { (k, label) ->
                val n = if (k.isEmpty()) inSpace.size + lib.size else inSpace.count { it.kind == k } + lib.count { it.kind == k }
                Chip("$label $n", color = Sx.Dim, filled = kind == k) { kind = k }
            }
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            if (folder != null && shown.isEmpty() && libShown.isEmpty()) {
                Tx("Nothing here yet. Take a photo or add photos and files above; each one gets this folder's stamp.", 14.sp, Sx.Dim, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 12.dp))
            } else if (docs.isEmpty() && lib.isEmpty()) {
                Tx("No documents yet. Tap + to take a photo or choose a file.", 14.sp, Sx.Dim, modifier = Modifier.padding(vertical = 12.dp))
                SxOutlineButton("Choose a file", Modifier.fillMaxWidth(), onClick = chooseFile)
            } else if (shown.isEmpty() && libShown.isEmpty()) {
                Tx("Nothing here yet.", 14.sp, Sx.Dim, modifier = Modifier.padding(vertical = 12.dp))
                if (space != null) Tx("Add with +, or link an album or folder to this space in Settings.", 13.sp, Sx.Dim, lineHeight = 18.sp)
            }
            shown.forEach { d ->
                DocRow(d, today, if (space == null) app.store.space(d.spaceId()) else null, selecting, d.id in picked, onLongClick = { toggle(d.id) }, onDelete = { single = d.id; confirmDelete = true }) {
                    if (selecting) toggle(d.id) else app.go(Route.Detail(d.id))
                }
                Divider()
            }
            if (libShown.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Label("From linked albums and folders · ${libShown.size}")
                libShown.take(200).forEach { e ->
                    LibRow(e, if (space == null) app.store.spaces.firstOrNull { it.id == e.space } else null, selecting, e.uri in picked, onLongClick = { toggle(e.uri) }, onDelete = { single = e.uri; confirmDelete = true }) {
                        if (selecting) toggle(e.uri) else app.go(Route.LibraryItem(e.uri))
                    }
                    Divider()
                }
                if (libShown.size > 200) Tx("${libShown.size - 200} more. Ask a question to search them all.", 12.sp, Sx.Dim, modifier = Modifier.padding(vertical = 8.dp))
            }
            Spacer(Modifier.height(28.dp))
        }
    }
    if (naming) NewFolderDialog(onDismiss = { naming = false }) { k, d, w -> naming = false; space = app.store.addFolder(k, d, w).id }
    if (confirmDelete) {
        val targets = single?.let { listOf(it) } ?: picked.toList()
        val own = targets.filter { id -> docs.any { it.id == id } }
        val linkedPicked = targets.filter { it !in own }
        val n = targets.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false; single = null }, containerColor = Sx.Deep,
            title = { Tx(if (own.isEmpty()) "Remove $n from Stow?" else "Delete $n item${if (n == 1) "" else "s"}?", 18.sp, weight = FontWeight.SemiBold) },
            text = {
                Column {
                    if (own.isNotEmpty()) Tx("${own.size} saved document${if (own.size == 1) "" else "s"} and their pictures are deleted from Stow. This cannot be undone. Copies already sent to others stay with them.", 14.sp, Sx.Dim, lineHeight = 20.sp)
                    if (own.isNotEmpty() && linkedPicked.isNotEmpty()) Spacer(Modifier.height(8.dp))
                    if (linkedPicked.isNotEmpty()) Tx("${linkedPicked.size} from linked folders or albums: Stow forgets what it read and will not read them again. The files themselves stay on your phone; delete them in Files or Gallery if you want them gone.", 14.sp, Sx.Dim, lineHeight = 20.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    app.store.removeAll(own.toSet())
                    app.scope.launch { Library.hide(app.appContext, linkedPicked) }
                    if (single == null) { picked.clear(); selectMode = false }
                    single = null; confirmDelete = false
                }) { Tx(if (own.isEmpty()) "Remove" else "Delete", 15.sp, Sx.Bad, FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false; single = null }) { Tx("Cancel", 15.sp, Sx.Dim) } },
        )
    }
}

// ---------- Ask ----------

@Composable
fun AskTab(app: AppState) {
    var q by remember { mutableStateOf("") }
    val send = {
        if (q.isNotBlank()) { app.ask(q); q = "" }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Ask", null, trailing = { NetChip(app.network); Spacer(Modifier.width(4.dp)); GearButton(app) })
        Column(Modifier.padding(horizontal = 20.dp)) {
            SxField(
                q, { q = it }, "Ask, or start with #${tagOf(app.store.spaces.last().name)}", leading = Icons.Filled.Search,
                action = ImeAction.Search, onAction = send, trailing = { SendButton(q.isNotBlank(), send) },
            )
            if (app.store.spaces.size > 1) {
                Spacer(Modifier.height(8.dp))
                SpaceChips(app, selected = app.askSpaces.toSet(), all = true, onAll = { app.askSpaces.clear() }) { id ->
                    if (id in app.askSpaces) app.askSpaces.remove(id) else app.askSpaces.add(id)
                }
            }
            app.askAbout?.let { a ->
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Sx.Tide).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Tx("Asking only: ${a.label}", 13.sp, Sx.MintHi, FontWeight.SemiBold, maxLines = 2)
                        Tx("On this phone only. Works in airplane mode.", 12.sp, Sx.Dim)
                    }
                    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = "Ask all documents") { app.askAbout = null }, contentAlignment = Alignment.Center) {
                        Tx("✕", 16.sp, Sx.Dim)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            ModelLine(app)
            Spacer(Modifier.height(10.dp))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            if (app.qas.isEmpty()) {
                Label("Try asking")
                Spacer(Modifier.height(8.dp))
                listOf("When does my passport expire?", "What is my booking confirmation code?", "What was the total on my last receipt?").forEach { s ->
                    Row { Chip(s) { app.ask(s) } }
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(8.dp))
                Tx(
                    "Answers come from your saved documents" + (if (Library.withText > 0) " and ${Library.withText} photos and files with text" else "") +
                        ". Every value is checked by code against its source before it is shown as confirmed.",
                    13.sp, Sx.Dim, lineHeight = 19.sp,
                )
            }
            app.qas.forEach { qa ->
                QaCard(app, qa)
                Spacer(Modifier.height(12.dp))
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

/** All documents holding the words, so a name finds every document it appears in, not only the one the model used. */
@Composable
private fun ResultsList(app: AppState, qa: QA) {
    val others = qa.results.filter { !(it.first.doc.id == qa.sourceId && qa.found) }
    if (others.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    Label(if (qa.search) "Found in ${others.size} documents" else "Also found in ${others.size} documents")
    Spacer(Modifier.height(2.dp))
    (if (all) others else others.take(6)).forEach { (p, line) ->
        Row(Modifier.fillMaxWidth().clickable { app.open(p.doc.id, p.page) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Tx(p.doc.title, 14.sp, weight = FontWeight.SemiBold, maxLines = 1)
                if (line.isNotBlank()) Tx(line, 12.sp, Sx.Dim, lineHeight = 17.sp, maxLines = 2)
                if (p.page > 0) Tx("page ${p.page}", 11.sp, Sx.Dim)
            }
            Chevron()
        }
    }
    if (!all && others.size > 6) Tx("Show all ${others.size}", 13.sp, Sx.MintHi, FontWeight.SemiBold, modifier = Modifier.clickable { all = true }.padding(vertical = 6.dp))
}

@Composable
private fun QaCard(app: AppState, qa: QA) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    SxCard(Modifier.fillMaxWidth()) {
        Tx(qa.question, 13.sp, Sx.Dim, FontWeight.Medium, lineHeight = 18.sp)
        if (qa.spaces.isNotEmpty()) Tx("in " + qa.spaces.joinToString(" ") { app.store.space(it).tag }, 12.sp, Sx.MintHi)
        Spacer(Modifier.height(8.dp))
        if (qa.running) {
            Tx(if (qa.cloudAsked) "Asking the cloud model…" else "Reading your documents on this phone…", 15.sp, lineHeight = 21.sp)
            return@SxCard
        }
        if (qa.answer.isNotBlank()) Tx(qa.answer, 16.sp, lineHeight = 22.sp)
        val status: @Composable () -> Unit = {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                VerifyMark(qa.verified)
                Spacer(Modifier.width(8.dp))
                Tx(
                    when {
                        qa.verified -> "Confirmed in the document"
                        qa.unsupported.isNotEmpty() -> "The document does not say \"${qa.unsupported.joinToString("\", \"")}\". Open it and check before you rely on this."
                        else -> "Not confirmed in a document. Open it and check before you rely on this."
                    },
                    13.sp, if (qa.verified) Sx.Good else Sx.Warn, FontWeight.Medium, lineHeight = 18.sp,
                )
            }
        }
        // a value that was not confirmed: the warning comes first and the value is muted, so it is read before it is copied
        if (qa.found && !qa.verified) status()
        if (qa.found && qa.value.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Sx.FieldFill)
                    .then(if (qa.verified) Modifier else Modifier.border(1.dp, Sx.Warn.copy(alpha = 0.5f), RoundedCornerShape(14.dp)))
                    .clickable { clipboard.setText(AnnotatedString(qa.value)); copied = true }.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tx(qa.value, if (qa.verified) 20.sp else 16.sp, if (qa.verified) Sx.Paper else Sx.Paper.copy(alpha = 0.6f), FontWeight.SemiBold, modifier = Modifier.weight(1f), lineHeight = 24.sp)
                Tx(if (copied) "Copied" else if (qa.verified) "Copy" else "Copy anyway", 12.sp, if (qa.verified) Sx.MintHi else Sx.Dim, FontWeight.SemiBold)
            }
        }
        if (qa.found && qa.verified) status()
        if (qa.quote.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Sx.Mint))
                Spacer(Modifier.width(10.dp))
                Tx(qa.quote, 13.sp, Sx.Paper.copy(alpha = 0.85f), lineHeight = 19.sp)
            }
        }
        val src = qa.sourceId
        if (src != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { app.open(src, qa.page) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PageGlyph(18.dp, Sx.MintHi)
                Spacer(Modifier.width(8.dp))
                Tx(qa.sourceTitle, 14.sp, Sx.MintHi, FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                if (qa.page > 0) { Tx("page ${qa.page}", 12.sp, Sx.Dim); Spacer(Modifier.width(4.dp)) }
                Chevron()
            }
        }
        if (qa.lines.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Label(if (qa.engine.isBlank()) "Found by plain search" else "Lines that may help")
            qa.lines.forEach { (p, line) ->
                Column(Modifier.fillMaxWidth().clickable { app.open(p.doc.id, p.page) }.padding(vertical = 6.dp)) {
                    Tx(line, 14.sp, lineHeight = 19.sp)
                    Tx(p.where, 11.sp, Sx.Dim, maxLines = 1)
                }
            }
        } else if (!qa.found && qa.engine.isBlank() && qa.answer.isBlank() && qa.results.isEmpty()) {
            Tx("Nothing in your documents matches those words.", 15.sp, lineHeight = 21.sp)
        }
        if (qa.note.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Tx(qa.note, 12.sp, Sx.Warn, lineHeight = 17.sp)
        }
        ResultsList(app, qa)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (qa.engine) {
                "on-device" -> Chip("Answered on this phone · ${qa.millis / 100 / 10.0} s", color = Sx.Dim)
                "cloud" -> Chip("Answered by Gemini in the cloud · ${qa.millis / 100 / 10.0} s", color = Sx.Dim)
                else -> if (qa.search) Chip("Search on this phone", color = Sx.Dim) else if (qa.lines.isNotEmpty() || qa.note.isNotBlank()) Chip("No model used", color = Sx.Dim)
            }
        }
        if (qa.about != null) {
            Spacer(Modifier.height(10.dp))
            Tx("Asked about ${qa.about!!.label}. Shared documents are answered on this phone only; nothing is sent to the cloud.", 12.sp, Sx.Dim, lineHeight = 17.sp)
        }
        if (qa.about == null && !qa.search && app.cloudAssist && app.network != Net.OFFLINE && qa.engine != "cloud" && (app.store.docs.isNotEmpty() || Library.withText > 0)) {
            Spacer(Modifier.height(10.dp))
            SxOutlineButton("Ask the cloud model", Modifier.fillMaxWidth()) { app.askCloud(qa) }
            Spacer(Modifier.height(4.dp))
            Tx("Sends up to $CLOUD_PASSAGES passages from your documents or photos to Gemini.", 11.sp, Sx.Dim)
        }
    }
}

// ---------- Settings ----------

@Composable
fun SettingsTab(app: AppState) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        BackHandler { app.tab = Tab.HOME }
        TopBar("Settings", { app.tab = Tab.HOME })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            SpacesCard(app)
            Spacer(Modifier.height(12.dp))
            BackupCard(app)
            Spacer(Modifier.height(12.dp))
            LibraryCard(app, compact = false)
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth()) {
                Label("On-device model · Gemini Nano")
                Spacer(Modifier.height(4.dp))
                Tx(app.modelStatus, 16.sp, lineHeight = 22.sp)
                Tx("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}", 12.sp, Sx.Dim)
                Spacer(Modifier.height(10.dp))
                SxOutlineButton("Check again", Modifier.fillMaxWidth()) { app.refreshModel(download = true) }
            }
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("Cloud assist")
                        Spacer(Modifier.height(4.dp))
                        Tx(if (app.cloudAssist) "On" else "Off", 16.sp)
                    }
                    Switch(
                        checked = app.cloudAssist, onCheckedChange = { app.changeCloudAssist(it) },
                        colors = SwitchDefaults.colors(checkedThumbColor = Sx.Ink, checkedTrackColor = Sx.Mint, uncheckedThumbColor = Sx.Dim, uncheckedTrackColor = Color(0x24FFFFFF)),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Tx(
                    "Off: everything runs on this phone and no document text leaves it. " +
                        "On: when the phone is online, Stow may send document text to Gemini in the cloud, either because the on-device model is not available or because you tap \"Ask the cloud model\".",
                    13.sp, Sx.Dim, lineHeight = 19.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth()) {
                Label("App Check debug token")
                Spacer(Modifier.height(4.dp))
                Tx(Cloud.debugToken.ifBlank { "Not available" }, 13.sp, weight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Tx("Only needed for Cloud assist. Register it once in the Firebase console: App Check, Apps, the app's menu, Manage debug tokens, Add.", 12.sp, Sx.Dim, lineHeight = 17.sp)
                Spacer(Modifier.height(10.dp))
                SxOutlineButton(if (copied) "Copied" else "Copy token", Modifier.fillMaxWidth(), enabled = Cloud.debugToken.isNotBlank()) {
                    clipboard.setText(AnnotatedString(Cloud.debugToken)); copied = true
                }
            }
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth()) {
                Label("How answers are produced")
                Spacer(Modifier.height(6.dp))
                Tx("1. Text is read from the photo on the phone.\n2. Gemini proposes the details and the answer.\n3. Code checks each value against the document text. A green check means it was found there; an amber mark means it was not, so look at the photo.", 13.sp, lineHeight = 19.sp)
            }
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, null, tint = Sx.MintHi, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Label("Storage")
                }
                Spacer(Modifier.height(6.dp))
                Tx("Documents are kept in this app's private storage on the phone and are not backed up. This version has no app lock and no extra encryption yet.", 13.sp, Sx.Dim, lineHeight = 19.sp)
            }
            Spacer(Modifier.height(12.dp))
            val version = remember { runCatching { app.appContext.packageManager.getPackageInfo(app.appContext.packageName, 0).versionName }.getOrNull() ?: "" }
            Tx("Stow $version", 12.sp, Sx.Dim)
            Spacer(Modifier.height(28.dp))
        }
    }
}

// ---------- Adding: check the details ----------

@Composable
private fun DocImage(path: String, modifier: Modifier = Modifier) {
    val bmp by produceState<ImageBitmap?>(null, path) {
        value = if (path.isBlank()) null else withContext(Dispatchers.IO) { loadUpright(path, 1600)?.asImageBitmap() }
    }
    var large by remember { mutableStateOf(false) }
    val img = bmp ?: return
    Image(
        img, "Document photo",
        modifier.fillMaxWidth().heightIn(max = if (large) 640.dp else 220.dp).clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0A0F18)).clickable { large = !large },
        contentScale = ContentScale.Fit,
    )
}

@Composable
private fun Legend(cloud: Boolean) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            VerifyMark(true, 14.dp)
            Spacer(Modifier.width(6.dp))
            Tx(if (cloud) "the phone read exactly the same" else "found in the text read from the photo", 11.sp, Sx.Dim)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            VerifyMark(false, 14.dp)
            Spacer(Modifier.width(6.dp))
            Tx(if (cloud) "only Gemini read this: compare with the photo" else "not found there: the model may have changed it", 11.sp, Sx.Dim)
        }
        Spacer(Modifier.height(6.dp))
        Tx("The phone can misread letters on shiny or patterned cards. Compare each value with the photo before saving.", 11.sp, Sx.Dim, lineHeight = 15.sp)
    }
}

/** Sends this one photo to the cloud, only after a second tap. */
@Composable
private fun CloudReadCard(online: Boolean, onSend: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    SxCard(Modifier.fillMaxWidth()) {
        Label("Letters misread?", color = Sx.MintHi)
        Spacer(Modifier.height(6.dp))
        Tx("Gemini in the cloud can read the photo itself. This sends the photo of this document to Google's Gemini service. Nothing is sent unless you tap twice.", 13.sp, Sx.Dim, lineHeight = 18.sp)
        Spacer(Modifier.height(10.dp))
        when {
            !online -> Tx("Needs a connection.", 13.sp, Sx.Warn)
            armed -> SxButton("Tap again to send the photo", Modifier.fillMaxWidth()) { armed = false; onSend() }
            else -> SxOutlineButton("Read with Gemini cloud", Modifier.fillMaxWidth()) { armed = true }
        }
    }
}

/** The raw material behind the proposal: the text the phone read, and the model's reply. */
@Composable
private fun WhatWasRead(text: String, reply: String) {
    var open by remember { mutableStateOf(false) }
    SxCard(Modifier.fillMaxWidth(), onClick = { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("What the phone read", Modifier.weight(1f))
            Tx(if (open) "Hide" else "Show", 12.sp, Sx.MintHi, FontWeight.SemiBold)
        }
        if (open) {
            Spacer(Modifier.height(8.dp))
            Tx(text.ifBlank { "(no text)" }, 12.sp, Sx.Dim, lineHeight = 17.sp)
            if (reply.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Label("Model reply")
                Spacer(Modifier.height(4.dp))
                Tx(reply, 12.sp, Sx.Dim, lineHeight = 17.sp)
            }
        }
    }
}

@Composable
fun ReviewScreen(app: AppState) {
    val d = app.draft
    val normText = remember(d.text) { norm(d.text) }
    val datesInText = remember(d.text) { findDates(d.text) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Check the details", { app.discardDraft() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            DocImage(d.photoPath)
            Spacer(Modifier.height(12.dp))
            if (d.working) {
                val inCloud = d.stage.contains("cloud")
                SxCard(Modifier.fillMaxWidth()) {
                    Label(if (inCloud) "Working in the cloud" else "Working on this phone", color = Sx.MintHi)
                    Spacer(Modifier.height(6.dp))
                    Tx(d.stage, 16.sp, lineHeight = 22.sp)
                    if (inCloud && d.startedAt > 0) {
                        val secs by produceState(0L, d.startedAt) { while (true) { value = (System.currentTimeMillis() - d.startedAt) / 1000; kotlinx.coroutines.delay(1000) } }
                        Spacer(Modifier.height(4.dp))
                        Tx("$secs s · stops by itself after 45 s", 12.sp, Sx.Dim)
                        Spacer(Modifier.height(10.dp))
                        SxOutlineButton("Stop", Modifier.fillMaxWidth(), color = Sx.Dim) { app.cancelCloudRead() }
                    }
                }
                return@Column
            }
            if (d.note.isNotBlank()) {
                Tx(d.note, 13.sp, Sx.Warn, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
            }
            Label("Name")
            Spacer(Modifier.height(6.dp))
            SxField(d.title, { d.title = it }, "e.g. Passport, hotel booking")
            Spacer(Modifier.height(12.dp))
            Label("Space")
            Spacer(Modifier.height(6.dp))
            SxDropdown(app.store.space(d.space), app.store.spaces.toList(), { "${it.name}   ${it.tag}" }) { d.space = it.id }
            Spacer(Modifier.height(12.dp))
            Label("Type")
            Spacer(Modifier.height(6.dp))
            SxDropdown(d.type, DocType.entries, { it.label }) { d.type = it }
            Spacer(Modifier.height(12.dp))
            Label("Valid until (optional)")
            Spacer(Modifier.height(6.dp))
            val proposed = findDates(d.expires)
            SxField(
                d.expires, { d.expires = it }, "e.g. 2031-06-01 or 1 Jun 2031",
                trailing = { if (d.expires.isNotBlank()) VerifyMark(proposed.any { it in datesInText }) },
            )
            if (d.expires.isNotBlank() && proposed.isEmpty()) Tx("That does not read as a date, so it will not be saved.", 12.sp, Sx.Warn)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Details", Modifier.weight(1f))
                if (d.engine.isNotBlank()) Chip(if (d.engine == "cloud") "Proposed by Gemini in the cloud" else "Proposed on this phone", color = Sx.Dim)
            }
            Spacer(Modifier.height(8.dp))
            d.facts.forEach { f ->
                FactEditor(f.label, { f.label = it }, f.value, { f.value = it }, appearsInNorm(f.value, normText)) { d.facts.remove(f) }
                Spacer(Modifier.height(10.dp))
            }
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).clickable { d.facts.add(FactDraft("", "")) }.heightIn(min = 44.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = Sx.MintHi, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Tx("Add a detail", 14.sp, Sx.MintHi, FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Legend(d.engine == "cloud")
            if (d.photoPath.isNotBlank() && d.engine != "cloud") {
                Spacer(Modifier.height(12.dp))
                CloudReadCard(app.network != Net.OFFLINE) { app.readWithCloud() }
            }
            Spacer(Modifier.height(12.dp))
            WhatWasRead(d.text, d.modelReply)
            Spacer(Modifier.height(16.dp))
        }
        if (!d.working) {
            SxButton(if (app.saving) "Saving…" else "Save to this phone", Modifier.padding(horizontal = 20.dp), enabled = !app.saving) { app.saveDraft() }
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ---------- One document ----------

@Composable
fun DetailScreen(app: AppState, d: Doc, page: Int = 0) {
    val clipboard = LocalClipboardManager.current
    val today = remember { LocalDate.now() }
    var copied by remember { mutableStateOf("") }
    var showText by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(d.title, { app.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Box {
                DocImage(d.photoPath)
                if (d.owner.isNotBlank()) OwnerStamp(d.owner, Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
            Spacer(Modifier.height(12.dp))
            if (d.isReceived || d.owner.isNotBlank()) {
                ProvenanceCard(d)
                Spacer(Modifier.height(12.dp))
            }
            val pages = remember(d.text) { pagesOf(d.text) }
            if (page in 1..pages.size) {
                SxCard(Modifier.fillMaxWidth()) {
                    Label("Page $page of ${pages.size}", color = Sx.MintHi)
                    Spacer(Modifier.height(6.dp))
                    Tx(pages[page - 1].ifBlank { "(no text on this page)" }, 14.sp, lineHeight = 21.sp)
                }
                Spacer(Modifier.height(12.dp))
            }
            Label("Space")
            Spacer(Modifier.height(6.dp))
            SxDropdown(app.store.space(d.spaceId()), app.store.spaces.toList(), { "${it.name}   ${it.tag}" }) { app.store.move(d.id, it.id) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(d.type.label, filled = true)
                if (pages.size > 1) Chip("${pages.size} pages", color = Sx.Dim)
                when (d.engine) {
                    "on-device" -> Chip("Organised on this phone", color = Sx.Dim)
                    "cloud" -> Chip("Organised by Gemini in the cloud", color = Sx.Dim)
                }
            }
            if (d.expires.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                SxCard(Modifier.fillMaxWidth()) {
                    Label("Valid until")
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tx(d.expires, 22.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        VerifyMark(d.expiresVerified)
                    }
                    val days = daysUntil(d.expires, today)
                    if (days != null) {
                        Tx(
                            when {
                                days < 0 -> "Expired ${-days} days ago"
                                days == 0L -> "Expires today"
                                else -> "$days days left"
                            },
                            13.sp, if (days <= EXPIRY_WINDOW_DAYS) Sx.Warn else Sx.Dim,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth()) {
                Label("Details · tap to copy")
                if (d.facts.isEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Tx("No details were saved for this document.", 14.sp, Sx.Dim)
                }
                d.facts.forEachIndexed { i, f ->
                    if (i > 0) Divider()
                    Row(
                        Modifier.fillMaxWidth().clickable { clipboard.setText(AnnotatedString(f.value)); copied = f.label }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Tx(if (copied == f.label) "${f.label} · copied" else f.label, 12.sp, if (copied == f.label) Sx.MintHi else Sx.Dim)
                            Tx(f.value, 17.sp, weight = FontWeight.Medium, lineHeight = 23.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        VerifyMark(f.verified)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Legend(d.engine == "cloud")
            }
            if (d.text.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                SxCard(Modifier.fillMaxWidth(), onClick = { showText = !showText }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("Text read from this document", Modifier.weight(1f))
                        Tx(if (showText) "Hide" else "Show", 12.sp, Sx.MintHi, FontWeight.SemiBold)
                    }
                    if (showText) {
                        Spacer(Modifier.height(8.dp))
                        Tx(
                            if (pages.size > 1) pages.mapIndexed { i, p -> "— Page ${i + 1} —\n$p" }.joinToString("\n\n") else d.text,
                            13.sp, Sx.Dim, lineHeight = 19.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            SxOutlineButton(if (confirmDelete) "Tap again to delete for good" else "Delete this document", Modifier.fillMaxWidth(), color = Sx.Bad) {
                if (confirmDelete) { app.back(); app.store.remove(d.id) } else confirmDelete = true
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}


// ---------- Photos and files read in the background ----------

private fun ago(ms: Long): String {
    if (ms <= 0) return "never"
    val min = (System.currentTimeMillis() - ms) / 60_000
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 48 * 60 -> "${min / 60} h ago"
        else -> "${min / 1440} days ago"
    }
}

/** Status of the photo and folder reading, with the buttons to start it. Short on Home, full in Settings. */
@Composable
fun LibraryCard(app: AppState, compact: Boolean) {
    val c = app.appContext
    var enabled by remember { mutableStateOf(Library.enabled(c)) }
    var photos by remember { mutableStateOf(Library.hasPhotoAccess(c)) }
    var folders by remember { mutableStateOf(Library.folders(c)) }
    var albums by remember { mutableStateOf(Library.albums(c)) }
    var picking by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        photos = Library.hasPhotoAccess(c)
        denied = !photos && r.isNotEmpty()
        if (photos) picking = true
    }
    val chooseAlbums = { if (Library.hasPhotoAccess(c)) picking = true else askPhotos.launch(Library.photoPermissions()) }
    var newFolder by remember { mutableStateOf<android.net.Uri?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> newFolder = uri }
    SxCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Photos and files", Modifier.weight(1f), color = if (enabled) Sx.Dim else Sx.MintHi)
            if (enabled && Library.running) Chip("Reading", color = Sx.MintHi)
        }
        Spacer(Modifier.height(6.dp))
        if (!enabled) {
            Tx("Let Stow read the text in the albums and folders you choose, so a question also finds receipts, tickets and screenshots you never added.", 14.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(4.dp))
            Tx("Read on this phone. Only the text and a link to each item are kept; nothing is copied or sent.", 12.sp, Sx.Dim, lineHeight = 17.sp)
            Spacer(Modifier.height(10.dp))
            SxButton("Choose albums") { chooseAlbums() }
            if (denied) {
                Spacer(Modifier.height(6.dp))
                Tx("Photo access was not given. You can allow it in the phone's Settings, Apps, Stow, Permissions.", 12.sp, Sx.Warn, lineHeight = 17.sp)
            }
            Spacer(Modifier.height(8.dp))
            SxOutlineButton("Choose a folder of documents", Modifier.fillMaxWidth()) { pickFolder.launch(null) }
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Tx("${Library.withText}", 30.sp, weight = FontWeight.SemiBold, lineHeight = 32.sp)
                Spacer(Modifier.width(8.dp))
                Tx("with text, of ${Library.total} read", 13.sp, Sx.Dim, modifier = Modifier.padding(bottom = 4.dp))
            }
            Tx(if (Library.running) "Reading… ${Library.left} left" else "Updated ${ago(Library.lastRun)}", 12.sp, if (Library.running) Sx.MintHi else Sx.Dim)
            if (Library.message.isNotBlank()) Tx(Library.message, 12.sp, Sx.Warn, lineHeight = 17.sp)
            Spacer(Modifier.height(10.dp))
            Label("Albums")
            Spacer(Modifier.height(2.dp))
            val albumNames = remember(albums, Library.version) { Library.listAlbums(c).filter { it.id in albums } }
            if (compact || albumNames.isEmpty()) {
                Tx(if (albumNames.isEmpty()) "None" else albumNames.joinToString(", ") { "${it.name} (${it.count})" }, 13.sp, lineHeight = 18.sp, maxLines = 1)
            } else albumNames.forEach { a ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tx("${a.name} (${a.count})", 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    SpaceLinkChip(app, a.id)
                }
            }
            if (!compact) {
                Spacer(Modifier.height(6.dp))
                SxOutlineButton("Change albums", Modifier.fillMaxWidth()) { chooseAlbums() }
                Spacer(Modifier.height(12.dp))
                Label("Folders")
                Spacer(Modifier.height(2.dp))
                if (folders.isEmpty()) Tx("None. PDF, Word and text files in a folder you choose are read too.", 12.sp, Sx.Dim, lineHeight = 17.sp)
                folders.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tx(folderName(f), 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        SpaceLinkChip(app, f)
                        Box(Modifier.size(40.dp).clip(CircleShape).clickable { Library.removeFolder(c, f); folders = Library.folders(c) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, "Stop reading this folder", tint = Sx.Dim, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                SxOutlineButton("Add a folder", Modifier.fillMaxWidth()) { pickFolder.launch(null) }
                Spacer(Modifier.height(8.dp))
                Tx("New items are read while the phone charges.", 12.sp, Sx.Dim, lineHeight = 17.sp)
                Spacer(Modifier.height(8.dp))
                SxOutlineButton(if (Library.running) "Reading now" else "Read new items now", Modifier.fillMaxWidth(), enabled = !Library.running) { Library.runNow(c) }
                Spacer(Modifier.height(8.dp))
                val hiddenCount = remember(Library.version) { Library.hidden(c).size }
                if (hiddenCount > 0) {
                    SxOutlineButton("Read the $hiddenCount removed item${if (hiddenCount == 1) "" else "s"} again", Modifier.fillMaxWidth()) { Library.showHidden(c) }
                    Spacer(Modifier.height(8.dp))
                }
                SxOutlineButton(if (confirmForget) "Tap again to stop and forget" else "Stop and forget what was read", Modifier.fillMaxWidth(), color = Sx.Bad) {
                    if (confirmForget) {
                        confirmForget = false
                        app.scope.launch { Library.forget(c); enabled = false; folders = emptyList(); albums = emptySet() }
                    } else confirmForget = true
                }
            }
        }
    }
    newFolder?.let { uri ->
        FolderSpaceDialog(app, folderName(uri.toString()), onDismiss = { newFolder = null }) { spaceId ->
            newFolder = null
            Library.addFolder(c, uri, spaceId)
            folders = Library.folders(c)
            enabled = true
        }
    }
    if (picking) AlbumPicker(c, albums, onDismiss = { picking = false }) { ids ->
        picking = false
        Library.setAlbums(c, ids)
        albums = ids
        enabled = Library.enabled(c)
    }
}

/** Ticks next to the gallery's albums; only ticked ones are read. */
@Composable
private fun AlbumPicker(c: android.content.Context, current: Set<String>, onDismiss: () -> Unit, onDone: (Set<String>) -> Unit) {
    val all by produceState<List<Library.Album>?>(null) { value = withContext(Dispatchers.IO) { Library.listAlbums(c) } }
    val ticked = remember { mutableStateListOf<String>().apply { addAll(current) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sx.Deep,
        title = { Tx("Which albums?", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column {
                Tx("Only the albums you tick are read. Screenshots and Download usually hold the useful ones.", 13.sp, Sx.Dim, lineHeight = 18.sp)
                Spacer(Modifier.height(8.dp))
                val list = all
                if (list == null) Tx("Loading albums…", 14.sp, Sx.Dim)
                else if (list.isEmpty()) Tx("No albums found.", 14.sp, Sx.Dim)
                else Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    list.forEach { a ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { if (a.id in ticked) ticked.remove(a.id) else ticked.add(a.id) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(a.id in ticked, { if (it) ticked.add(a.id) else ticked.remove(a.id) },
                                colors = CheckboxDefaults.colors(checkedColor = Sx.Mint, checkmarkColor = Sx.Ink, uncheckedColor = Sx.Dim))
                            Tx(a.name, 15.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Tx("${a.count}", 13.sp, Sx.Dim)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(ticked.toSet()) }) { Tx("Read ${ticked.size} albums", 15.sp, Sx.MintHi, FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    )
}

private fun folderName(tree: String): String =
    runCatching { android.net.Uri.decode(android.net.Uri.parse(tree).lastPathSegment ?: tree).substringAfterLast(':').ifBlank { "Storage" } }.getOrDefault(tree)

/** A photo or file read from a linked album or folder. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun LibRow(
    e: Indexed, space: Space? = null,
    selecting: Boolean = false, selected: Boolean = false, onLongClick: (() -> Unit)? = null, onDelete: (() -> Unit)? = null, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) Color(0x2234D1B0) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select").padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) { SelectDot(selected); Spacer(Modifier.width(12.dp)) }
        LibThumb(e, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Tx(libraryTitle(e), 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
            val pages = if (e.kind == Indexed.FILE) pagesOf(e.text).size else 0
            val sub = when {
                e.text.isBlank() -> "No text found"
                pages > 1 -> "$pages pages · " + e.text.trim().lineSequence().first().take(60)
                else -> e.text.trim().lineSequence().first().take(70)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (space != null) {
                    Tx(space.tag, 12.sp, spaceColor(space), FontWeight.SemiBold, maxLines = 1)
                    Tx(" · ", 12.sp, Sx.Dim)
                }
                Tx(sub, 12.sp, Sx.Dim, maxLines = 1)
            }
        }
        if (!selecting) { if (onDelete != null) TrashButton(onDelete) else Chevron() }
    }
}

@Composable
fun TrashButton(onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = "Delete", onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Delete, "Delete", tint = Sx.Dim, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun SelectDot(selected: Boolean) {
    Box(
        Modifier.size(24.dp).clip(CircleShape).background(if (selected) Sx.Mint else Color.Transparent).border(2.dp, if (selected) Sx.Mint else Sx.Dim, CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (selected) Tx("✓", 14.sp, Sx.Ink, FontWeight.Bold) }
}

@Composable
fun LibThumb(e: Indexed, size: Dp) {
    val c = LocalContext.current
    val shape = RoundedCornerShape(10.dp)
    val bmp by produceState<ImageBitmap?>(null, e.uri) {
        if (e.kind == Indexed.PHOTO) value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) c.contentResolver.loadThumbnail(android.net.Uri.parse(e.uri), android.util.Size(144, 144), null).asImageBitmap()
                else decodeUri(c, android.net.Uri.parse(e.uri), 160)?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(size).clip(shape).background(Color(0x24FFFFFF)), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else PageGlyph(size * 0.45f, Sx.Dim)
    }
}

/** A small chip showing which space an album or folder belongs to; tap to change. */
@Composable
private fun SpaceLinkChip(app: AppState, src: String) {
    val c = app.appContext
    var current by remember(src) { mutableStateOf(Library.linked(c, src)) }
    var open by remember { mutableStateOf(false) }
    Box {
        val sp = app.store.spaces.firstOrNull { it.id == current }
        Chip(sp?.tag ?: "No space", color = sp?.let { spaceColor(it) } ?: Sx.Dim) { open = true }
        DropdownMenu(open, { open = false }, containerColor = Sx.Deep) {
            (listOf<Space?>(null) + app.store.spaces).forEach { option ->
                DropdownMenuItem(
                    text = { Tx(option?.let { "${it.name}   ${it.tag}" } ?: "No space", 15.sp) },
                    onClick = {
                        open = false
                        current = option?.id ?: ""
                        app.scope.launch { Library.link(c, src, current) }
                    },
                )
            }
        }
    }
}

/** Asked after a folder is chosen: which space it belongs to. */
@Composable
private fun FolderSpaceDialog(app: AppState, folder: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var naming by remember { mutableStateOf(false) }
    val match = app.store.spaces.firstOrNull { tagOf(it.name) == tagOf(folder) }
    var picked by remember { mutableStateOf(match?.id ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sx.Deep,
        title = { Tx("Which space is \"$folder\" for?", 18.sp, weight = FontWeight.SemiBold, lineHeight = 24.sp) },
        text = {
            Column {
                Tx("Its files will show in that space and answer questions asked with its tag.", 13.sp, Sx.Dim, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("No space", color = Sx.Dim, filled = picked.isEmpty()) { picked = "" }
                    app.store.spaces.forEach { sp -> Chip(sp.name, color = spaceColor(sp), filled = picked == sp.id) { picked = sp.id } }
                    Chip("+ New", color = Sx.Dim) { naming = true }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(picked) }) { Tx("Read this folder", 15.sp, Sx.MintHi, FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    )
    if (naming) NewFolderDialog(onDismiss = { naming = false }) { k, d, w -> naming = false; picked = app.store.addFolder(k, d, w).id }
}

/** A photo or file found by a question: the picture, the text the phone read, and a way to keep it as a document. */
@Composable
fun LibraryItemScreen(app: AppState, e: Indexed, page: Int = 0) {
    val c = app.appContext
    var showText by remember { mutableStateOf(page == 0) }
    val pages = remember(e.text) { pagesOf(e.text) }
    val bmp by produceState<ImageBitmap?>(null, e.uri) {
        value = if (e.kind != Indexed.PHOTO) null else withContext(Dispatchers.IO) { decodeUri(c, android.net.Uri.parse(e.uri), 1600)?.asImageBitmap() }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar(libraryTitle(e), { app.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            bmp?.let {
                Image(it, "Photo", Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF0A0F18)), contentScale = ContentScale.Fit)
                Spacer(Modifier.height(12.dp))
            }
            if (page in 1..pages.size) {
                SxCard(Modifier.fillMaxWidth()) {
                    Label("Page $page of ${pages.size}", color = Sx.MintHi)
                    Spacer(Modifier.height(6.dp))
                    Tx(pages[page - 1].ifBlank { "(no text on this page)" }, 14.sp, lineHeight = 21.sp)
                }
                Spacer(Modifier.height(12.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(if (e.kind == Indexed.PHOTO) "From your photos" else "From a folder", filled = true)
                Chip("Not saved as a document", color = Sx.Dim)
            }
            Spacer(Modifier.height(12.dp))
            SxButton("Save as a document") { app.back(); app.importUri(android.net.Uri.parse(e.uri), "") }
            Spacer(Modifier.height(8.dp))
            SxOutlineButton("Open in another app", Modifier.fillMaxWidth()) {
                runCatching {
                    c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(e.uri))
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            Spacer(Modifier.height(12.dp))
            SxCard(Modifier.fillMaxWidth(), onClick = { showText = !showText }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Text read on this phone", Modifier.weight(1f))
                    Tx(if (showText) "Hide" else "Show", 12.sp, Sx.MintHi, FontWeight.SemiBold)
                }
                if (showText) {
                    Spacer(Modifier.height(8.dp))
                    Tx(
                        if (pages.size > 1) pages.mapIndexed { i, p -> "— Page ${i + 1} —\n$p" }.joinToString("\n\n") else e.text.ifBlank { "(no text)" },
                        13.sp, Sx.Dim, lineHeight = 19.sp,
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}


/** Spaces: add one, or remove one (its documents move to Personal). */
@Composable
private fun SpacesCard(app: AppState) {
    var naming by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    SxCard(Modifier.fillMaxWidth()) {
        Label("Folders")
        Spacer(Modifier.height(4.dp))
        Tx("Ask within one space by starting a question with its tag, or pick it on the Ask tab.", 12.sp, Sx.Dim, lineHeight = 17.sp)
        Spacer(Modifier.height(6.dp))
        val counts = spaceCounts(app)
        app.store.spaces.forEach { sp ->
            val n = counts[sp.id] ?: 0
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(spaceColor(sp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Tx(sp.name, 15.sp, weight = FontWeight.Medium)
                    Tx("${sp.tag} · $n", 12.sp, Sx.Dim)
                }
                if (sp.id != DEFAULT_SPACE) {
                    if (confirm == sp.id) Chip("Tap to remove", color = Sx.Bad) { app.store.removeSpace(sp.id); confirm = null }
                    else Box(Modifier.size(40.dp).clip(CircleShape).clickable { confirm = sp.id }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Remove space", tint = Sx.Dim, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SxOutlineButton("New space", Modifier.fillMaxWidth()) { naming = true }
        Tx("Removing a space keeps its documents; they move to Personal.", 11.sp, Sx.Dim, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
    }
    if (naming) NewFolderDialog(onDismiss = { naming = false }) { k, d, w -> naming = false; app.store.addFolder(k, d, w) }
}


/** Send a space or everything to another phone as one .stow file, or open one. */
/** A locked copy of everything, for a new phone; and opening a .stow file received some other way. */
@Composable
private fun BackupCard(app: AppState) {
    var asking by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.openPack(uri) }
    SxCard(Modifier.fillMaxWidth()) {
        Label("Backup")
        Spacer(Modifier.height(4.dp))
        Tx("Everything in one .stow file locked with a passphrase, to keep somewhere safe or move to a new phone. To send documents to someone, use Share on Documents or People.", 13.sp, Sx.Dim, lineHeight = 18.sp)
        Spacer(Modifier.height(10.dp))
        SxOutlineButton("Back up everything", Modifier.fillMaxWidth(), enabled = !app.transferBusy) { asking = true }
        Spacer(Modifier.height(8.dp))
        SxOutlineButton("Open a Stow file", Modifier.fillMaxWidth(), enabled = !app.transferBusy) { open.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) }
        if (app.transferNote.isNotBlank() && app.tab == Tab.SETTINGS) {
            Spacer(Modifier.height(8.dp))
            Tx(app.transferNote, 13.sp, if (app.transferNote.startsWith("Could")) Sx.Warn else Sx.MintHi, lineHeight = 18.sp)
        }
    }
    if (asking) SendDialog(app, backup = true, onDismiss = { asking = false }) { pass, _, _ -> asking = false; app.sendPack(null, pass) }
}

/**
 * Who a file is for and how it is locked, before it leaves the phone.
 * People who use Stow get it locked for their phone's key; anyone else needs the passphrase.
 */
@Composable
fun SendDialog(
    app: AppState, backup: Boolean, preset: List<People.Found> = emptyList(), onDismiss: () -> Unit,
    onSend: (CharArray?, List<People.Found>, Boolean) -> Unit,
) {
    val c = app.appContext
    var address by remember { mutableStateOf("") }
    val people = remember { mutableStateListOf<People.Found>().apply { addAll(preset) } }
    var looking by remember { mutableStateOf(false) }
    var withPass by remember { mutableStateOf(backup) }
    var pass by remember { mutableStateOf(Sealed.suggestPassphrase()) }
    val missing = people.any { it.keys.isEmpty() }
    // someone not on Stow yet can be let in later by this phone, if its owner is signed in
    val needPass = backup || people.isEmpty() || (missing && (People.email.isBlank() || !Me.canReceiveLocked))
    val passOn = withPass || needPass
    val passOk = !passOn || pass.trim().length >= 12
    val changed = people.any { it.trust == People.Trust.CHANGED }
    var acceptChanged by remember { mutableStateOf(false) }
    val ready = passOk && (!changed || acceptChanged)
    val add = {
        val a = address.trim()
        if (a.contains('@') && people.none { it.email == a.lowercase() }) {
            looking = true
            app.scope.launch { people.add(People.lookUp(c, a)); looking = false; address = "" }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sx.Deep,
        title = { Tx(if (backup) "Lock the backup" else "Who is it for?", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                if (!backup) {
                    val known = remember { People.knownPeople(c) }.filter { k -> people.none { it.email == k } }
                    if (known.isNotEmpty()) {
                        Label("Sent to before")
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            known.forEach { k -> Chip(k, color = Sx.Dim) { app.scope.launch { people.add(People.lookUp(c, k)) } } }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (People.email.isBlank()) {
                        Tx("Sign in with Google in Settings to lock files for new people by their e-mail. Until then, use a passphrase.", 12.sp, Sx.Warn, lineHeight = 17.sp)
                    }
                    run {
                        SxField(address, { address = it }, "friend@gmail.com", action = ImeAction.Done, onAction = add,
                            trailing = { Tx(if (looking) "…" else "Add", 14.sp, Sx.MintHi, FontWeight.SemiBold, modifier = Modifier.clickable { add() }.padding(8.dp)) })
                    }
                    people.forEach { f ->
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Tx(f.email, 14.sp, weight = FontWeight.SemiBold, maxLines = 1)
                                when {
                                    f.keys.isEmpty() && People.email.isNotBlank() && Me.canReceiveLocked && (f.error.isBlank() || f.error == "Not on Stow yet") ->
                                        Tx("Not on Stow yet. They can open it after they join Stow and you approve them here (no passphrase needed).", 12.sp, Sx.MintHi, lineHeight = 16.sp)
                                    f.keys.isEmpty() -> Tx("${f.error.ifBlank { "Not on Stow yet" }}: they will need the passphrase.", 12.sp, Sx.Warn, lineHeight = 16.sp)
                                    f.fromContacts -> Tx("Offline: using the key saved on this phone (${f.keys.joinToString { it.fingerprint }})", 12.sp, Sx.Good, lineHeight = 16.sp)
                                    f.trust == People.Trust.CHANGED -> Tx("Their key changed since last time (${f.keys.joinToString { it.fingerprint }}). Check with them before sending.", 12.sp, Sx.Bad, lineHeight = 16.sp)
                                    f.trust == People.Trust.NEW -> Tx("First time. Key ${f.keys.joinToString { it.fingerprint }}: compare it with them once.", 12.sp, Sx.MintHi, lineHeight = 16.sp)
                                    else -> Tx("Known key ${f.keys.joinToString { it.fingerprint }}", 12.sp, Sx.Good, lineHeight = 16.sp)
                                }
                            }
                            Box(Modifier.size(36.dp).clip(CircleShape).clickable { people.remove(f) }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Close, "Remove", tint = Sx.Dim, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    if (changed) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(acceptChanged, { acceptChanged = it }, colors = CheckboxDefaults.colors(checkedColor = Sx.Mint, checkmarkColor = Sx.Ink, uncheckedColor = Sx.Dim))
                            Tx("I checked the new key with them", 13.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(passOn, { withPass = it }, enabled = !needPass, colors = CheckboxDefaults.colors(checkedColor = Sx.Mint, checkmarkColor = Sx.Ink, uncheckedColor = Sx.Dim))
                        Tx(if (needPass) "Passphrase needed" else "Also lock with a passphrase", 13.sp)
                    }
                } else {
                    Tx("A backup must open on a new phone, so it is locked with a passphrase. Keep it somewhere safe.", 13.sp, Sx.Dim, lineHeight = 18.sp)
                    Spacer(Modifier.height(8.dp))
                }
                if (passOn) {
                    SxField(pass, { pass = it }, "At least 12 characters")
                    Tx("New suggestion", 13.sp, Sx.MintHi, FontWeight.SemiBold, modifier = Modifier.clickable { pass = Sealed.suggestPassphrase() }.padding(vertical = 6.dp))
                    Tx(if (passOk) "Tell it in person or by phone, not in the same chat as the file." else "Use at least 12 characters.", 12.sp, if (passOk) Sx.Dim else Sx.Warn, lineHeight = 17.sp)
                }
                Spacer(Modifier.height(12.dp))
                SxButton("WhatsApp & other apps", enabled = ready) { onSend(if (passOn) pass.trim().toCharArray() else null, people.toList(), false) }
                if (!backup) {
                    Spacer(Modifier.height(8.dp))
                    SxOutlineButton("E-mail", Modifier.fillMaxWidth(), enabled = ready) { onSend(if (passOn) pass.trim().toCharArray() else null, people.toList(), true) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    )
}

/** Ask for the passphrase of a received encrypted file. */
@Composable
fun OpenSealedDialog(error: String, busy: Boolean, onDismiss: () -> Unit, onOpen: (CharArray) -> Unit) {
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sx.Deep,
        title = { Tx("Encrypted Stow file", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column {
                Tx("Type the passphrase the sender gave you.", 13.sp, Sx.Dim, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                SxField(pass, { pass = it }, "Passphrase")
                if (busy) Tx("Decrypting…", 12.sp, Sx.MintHi, modifier = Modifier.padding(top = 6.dp))
                else if (error.isNotBlank()) Tx(error, 12.sp, Sx.Warn, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = { if (pass.isNotBlank()) onOpen(pass.trim().toCharArray()) }, enabled = pass.isNotBlank() && !busy) { Tx("Open", 15.sp, Sx.MintHi, FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    )
}


/** A stamp over the picture naming the document's first owner. Drawn by the app; the picture itself is not changed. */
@Composable
private fun OwnerStamp(owner: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier.clip(shape).background(Color(0xCC0B111C)).border(1.5.dp, Sx.Mint, shape).padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Tx("OWNER", 9.sp, Sx.Mint, FontWeight.Bold, 1.5.sp)
        Tx(owner, 13.sp, Sx.Paper, FontWeight.SemiBold, maxLines = 1)
    }
}

/** Who the document belongs to and who sent it here, with what the signature check found. */
@Composable
private fun ProvenanceCard(d: Doc) {
    val day = remember(d.received) {
        if (d.received <= 0) "" else java.time.Instant.ofEpochMilli(d.received).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))
    }
    SxCard(Modifier.fillMaxWidth()) {
        Label("Owner and sender")
        Spacer(Modifier.height(6.dp))
        if (d.owner.isNotBlank()) {
            Tx("Owner", 12.sp, Sx.Dim)
            Tx(d.owner, 16.sp, weight = FontWeight.SemiBold)
            if (d.ownerKey.isNotBlank()) Tx("key ${d.ownerKey}", 12.sp, Sx.Dim)
            Spacer(Modifier.height(8.dp))
        }
        if (d.isReceived) {
            Tx("Sent to this phone by", 12.sp, Sx.Dim)
            Tx(d.sender.ifBlank { "Unknown sender" } + if (day.isNotBlank()) " · $day" else "", 16.sp, weight = FontWeight.SemiBold)
            if (d.senderKey.isNotBlank()) Tx("key ${d.senderKey}", 12.sp, Sx.Dim)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                VerifyMark(d.signed, 16.dp)
                Spacer(Modifier.width(6.dp))
                Tx(
                    if (d.signed) "Signed by the sender and unchanged since it was sent." else "Not signed: the sender cannot be checked.",
                    12.sp, if (d.signed) Sx.Good else Sx.Warn, lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(6.dp))
            Tx("Names are typed by the people who send. To be sure who someone is, compare their key with them once.", 11.sp, Sx.Dim, lineHeight = 16.sp)
        }
    }
}


/** Sign in with Google, so others can lock files for this phone by your e-mail. */
@Composable
fun AccountCard(app: AppState) {
    val activity = LocalContext.current as? android.app.Activity
    LaunchedEffect(Unit) { People.refresh() }
    var notifyOk by remember { mutableStateOf(Checker.canNotify(app.appContext)) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifyOk = it || Checker.canNotify(app.appContext) }
    SxCard(Modifier.fillMaxWidth()) {
        Label("You")
        Spacer(Modifier.height(6.dp))
        SxField(app.ownerName, { app.changeOwnerName(it) }, "Your name on what you send, e.g. Rikh")
        Spacer(Modifier.height(10.dp))
        if (People.email.isBlank()) {
            Tx("Sign in with Google once. Your phone's public key is then listed under your e-mail, so others can send you files only this phone can open. No passphrase needed.", 13.sp, Sx.Dim, lineHeight = 18.sp)
            Spacer(Modifier.height(10.dp))
            SxButton("Sign in with Google", enabled = People.configured && activity != null) { activity?.let { a -> app.scope.launch { People.signIn(a) } } }
            if (!People.configured) Tx("Google sign-in is not set up for this build yet.", 12.sp, Sx.Warn, modifier = Modifier.padding(top = 6.dp))
            if (!Me.canReceiveLocked) Tx("This phone runs Android older than 12, so files cannot be locked for it; passphrases still work.", 12.sp, Sx.Warn, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp))
        } else {
            Tx(People.email, 16.sp, weight = FontWeight.SemiBold)
            val fp = remember { Me.agreeFingerprint() }
            if (fp.isNotBlank()) Tx("This phone's key: $fp", 13.sp, Sx.Dim)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SxOutlineButton("Publish key again", Modifier.weight(1f)) { app.scope.launch { People.publish() } }
                SxOutlineButton("Sign out", Modifier.weight(1f), color = Sx.Dim) { People.signOut(app.appContext) }
            }
            Spacer(Modifier.height(6.dp))
            Tx("Files are locked for this phone. On a new phone, sign in again; files sent before that need their passphrase.", 11.sp, Sx.Dim, lineHeight = 16.sp)
            if (!notifyOk) {
                Spacer(Modifier.height(8.dp))
                Tx("Allow notifications so Stow can tell you when someone asks to open a file you sent, or when a file sent to you opens. Stow checks about every 15 minutes while online.", 12.sp, Sx.Dim, lineHeight = 17.sp)
                Spacer(Modifier.height(6.dp))
                SxOutlineButton("Allow notifications", Modifier.fillMaxWidth()) { if (android.os.Build.VERSION.SDK_INT >= 33) askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
        if (People.status.isNotBlank()) Tx(People.status, 12.sp, if (People.status.startsWith("Could") || People.status.contains("failed")) Sx.Warn else Sx.MintHi, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

// ---------- A folder's working page ----------

@Composable
fun FolderScreen(app: AppState, id: String) {
    BackHandler { app.back() }
    if (app.store.spaces.none { it.id == id }) { app.back(); return }
    DocsTab(app, chooseFile = {}, folder = id)
}

/** Top of a folder's page: what and where, then the ways to put photos and files in it, and a question box. */
@Composable
private fun FolderHeader(app: AppState, sp: Space, canSelect: Boolean, onSelect: () -> Unit, onShare: () -> Unit) {
    val c = app.appContext
    val addMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> app.addFiles(uris, sp.id) }
    var linking by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    val ask = {
        if (q.isNotBlank()) {
            app.askAbout = null
            app.askSpaces.clear(); app.askSpaces.add(sp.id)
            val question = q; q = ""
            app.toTabs(Tab.ASK); app.ask(question)
        }
    }
    val tint = spaceColor(sp)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { app.back() }, contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Sx.Paper)
            }
            Spacer(Modifier.weight(1f))
            if (canSelect) {
                Tx("Select", 14.sp, Sx.MintHi, FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onSelect).padding(horizontal = 10.dp, vertical = 10.dp))
                Spacer(Modifier.width(4.dp))
            }
            ShareButton(onClick = onShare)
            if (sp.id != DEFAULT_SPACE) {
                Spacer(Modifier.width(4.dp))
                TrashButton { deleting = true }
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(categoryIcon(sp.category), null, tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Label(folderKind(sp).uppercase(), Modifier.weight(1f), color = tint)
                if (sp.isFolder) Tx(folderDate(sp.date), 13.sp, Sx.Dim)
            }
            Tx(folderTitle(sp), 28.sp, weight = FontWeight.Bold, maxLines = 1)
            if (sp.isFolder) {
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, tint.copy(alpha = 0.7f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                ) { Tx(sp.name, 12.sp, tint, FontWeight.SemiBold, maxLines = 1) }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SxButton("Take a photo", Modifier.weight(1f)) { app.chooseSpace(sp.id); app.go(Route.Capture) }
                SxOutlineButton("Add files", Modifier.weight(1f), enabled = app.adding.isBlank()) { addMany.launch(PICK_TYPES) }
            }
            Tx("Link an album or a phone folder", 13.sp, Sx.MintHi, FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).clickable { linking = true }.padding(vertical = 8.dp))
            val note = app.adding.ifBlank { app.addNote }
            if (note.isNotBlank()) Tx(note, 13.sp, Sx.MintHi, lineHeight = 18.sp)
            Spacer(Modifier.height(6.dp))
            SxField(q, { q = it }, "Ask this folder…", leading = Icons.Filled.Search, action = ImeAction.Search, onAction = ask, trailing = { SendButton(q.isNotBlank(), ask) })
            Spacer(Modifier.height(10.dp))
        }
    }
    if (linking) FolderLinkDialog(app, sp, onDismiss = { linking = false })
    if (deleting) {
        val n = app.store.docs.count { it.spaceId() == sp.id }
        AlertDialog(
            onDismissRequest = { deleting = false }, containerColor = Sx.Deep,
            title = { Tx("Delete ${sp.name}?", 18.sp, weight = FontWeight.SemiBold) },
            text = {
                Tx(
                    (if (n == 0) "The folder is empty." else "It has $n saved photo${if (n == 1) "" else "s"} or document${if (n == 1) "" else "s"}. Delete them with the folder, or keep them in Personal.") +
                        " Linked albums and phone folders are unlinked; their files stay on your phone.",
                    14.sp, Sx.Dim, lineHeight = 20.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { deleting = false; app.deleteFolder(sp.id, keepFiles = false) }) {
                    Tx(if (n == 0) "Delete" else "Delete all", 15.sp, Sx.Bad, FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row {
                    if (n > 0) TextButton(onClick = { deleting = false; app.deleteFolder(sp.id, keepFiles = true) }) { Tx("Keep files", 15.sp, Sx.MintHi, FontWeight.SemiBold) }
                    TextButton(onClick = { deleting = false }) { Tx("Cancel", 15.sp, Sx.Dim) }
                }
            },
        )
    }
}

/** Albums and phone folders read into this folder; the originals stay where they are. */
@Composable
private fun FolderLinkDialog(app: AppState, sp: Space, onDismiss: () -> Unit) {
    val c = app.appContext
    var picking by remember { mutableStateOf(false) }
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (Library.hasPhotoAccess(c)) picking = true }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { Library.addFolder(c, uri, sp.id); onDismiss() }
    }
    val mine = remember(Library.version) { Library.albums(c).filter { Library.linked(c, it) == sp.id }.toSet() }
    val myFolders = remember(Library.version) { Library.folders(c).filter { Library.linked(c, it) == sp.id } }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Sx.Deep,
        title = { Tx("Read into ${folderTitle(sp)}", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column {
                Tx("Stow reads the text on this phone and shows the items in this folder. Nothing is copied or sent; the originals stay in your gallery or files.", 13.sp, Sx.Dim, lineHeight = 18.sp)
                Spacer(Modifier.height(12.dp))
                SxButton("An album from the gallery") { if (Library.hasPhotoAccess(c)) picking = true else askPhotos.launch(Library.photoPermissions()) }
                Spacer(Modifier.height(8.dp))
                SxOutlineButton("A folder of documents", Modifier.fillMaxWidth()) { pickTree.launch(null) }
                if (mine.isNotEmpty() || myFolders.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Label("Linked now")
                    val names = remember(mine) { Library.listAlbums(c).filter { it.id in mine }.map { it.name } }
                    Tx((names + myFolders.map { folderName(it) }).joinToString(", "), 13.sp, lineHeight = 18.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Tx("Done", 15.sp, Sx.MintHi, FontWeight.SemiBold) } },
    )
    if (picking) AlbumPicker(c, mine, onDismiss = { picking = false }) { ids ->
        picking = false
        Library.setAlbums(c, (Library.albums(c) - mine) + ids)
        app.scope.launch {
            ids.forEach { Library.link(c, it, sp.id) }
            (mine - ids).forEach { Library.link(c, it, "") }
            Library.runNow(c)
        }
    }
}
