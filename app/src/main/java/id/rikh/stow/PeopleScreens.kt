package id.rikh.stow

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val AVATAR = listOf(Color(0xFF2BB39A), Color(0xFFE08A3C), Color(0xFF5A8DEE), Color(0xFFE0607E), Color(0xFF9A7AE0), Color(0xFFC9A227))

@Composable
fun Avatar(name: String, email: String, size: Dp) {
    val c = AVATAR[Math.floorMod(email.hashCode(), AVATAR.size)]
    Box(Modifier.size(size).clip(CircleShape).background(c), contentAlignment = Alignment.Center) {
        Tx(name.trim().firstOrNull()?.uppercase() ?: "?", (size.value * 0.42f).sp, Sx.Ink, FontWeight.Bold)
    }
}

/** "20:31" today, "Yesterday", or "25 Nov". */
fun whenText(ms: Long): String {
    if (ms <= 0) return ""
    val z = ZoneId.systemDefault()
    val t = Instant.ofEpochMilli(ms).atZone(z)
    val today = LocalDate.now(z)
    return when (t.toLocalDate()) {
        today -> t.format(DateTimeFormatter.ofPattern("HH:mm"))
        today.minusDays(1) -> "Yesterday"
        else -> t.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
    }
}

private fun summary(e: Event): String = when {
    e.outgoing && e.status == Status.WAITING -> "You sent ${e.tags.ifBlank { "a file" }} · waiting for them to join"
    e.outgoing && e.status == Status.APPROVED -> "You let them open ${e.tags.ifBlank { "a file" }}"
    e.outgoing -> "You sent ${e.tags.ifBlank { "a file" }}" + if (e.note.isNotBlank()) ": ${e.note}" else ""
    e.status == Status.ASKED -> "Sent you a file · waiting for their approval"
    else -> "Sent ${e.count} document${if (e.count == 1) "" else "s"}" + (if (e.tags.isNotBlank()) " to ${e.tags}" else "") + if (e.note.isNotBlank()) ": ${e.note}" else ""
}

/** The People tab: you, requests waiting for you, and everyone you have exchanged files with. */
@Composable
fun PeopleTab(app: AppState) {
    val c = app.appContext
    var adding by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var showMe by remember { mutableStateOf(People.email.isBlank()) }
    LaunchedEffect(Unit) { History.load(c); People.refresh() }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.openPack(uri) }
    val asks = People.asks.groupingBy { it.from }.eachCount()
    val contacts = remember(History.events.toList(), People.asks.toList(), People.email) {
        contactsFrom(History.events.toList(), People.knownPeople(c) + People.pendingEmails(c), asks)
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("People", null, trailing = {
            ShareButton { sharing = true }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = "You") { showMe = !showMe }, contentAlignment = Alignment.Center) {
                Avatar(app.ownerName.ifBlank { People.email.ifBlank { "You" } }, People.email.ifBlank { "me" }, 34.dp)
            }
            GearButton(app)
        })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            if (showMe) item { AccountCard(app); Spacer(Modifier.height(12.dp)) }
            if (People.email.isNotBlank() && !showMe) item {
                Tx("Signed in as ${People.email} · key ${remember { Me.agreeFingerprint() }}", 12.sp, Sx.Dim, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
            }
            if (app.transferNote.isNotBlank() && app.tab == Tab.PEOPLE) item {
                Tx(app.transferNote, 13.sp, if (app.transferNote.startsWith("Could")) Sx.Warn else Sx.MintHi, lineHeight = 18.sp, modifier = Modifier.padding(4.dp))
            }
            if (People.syncNote.isNotBlank()) item { Tx(People.syncNote, 12.sp, Sx.MintHi, lineHeight = 17.sp, modifier = Modifier.padding(4.dp)) }
            if (People.waiting > 0) item {
                Tx("${People.waiting} received file${if (People.waiting == 1) " is" else "s are"} waiting for the sender to let this phone in.", 13.sp, Sx.MintHi, lineHeight = 18.sp, modifier = Modifier.padding(4.dp))
            }
            if (contacts.isEmpty()) item {
                Spacer(Modifier.height(24.dp))
                Tx("No one yet.", 18.sp, weight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Tx("Send a space to someone by e-mail address. If they use Stow, only their phone can open it; if not, they can join and you let them in.", 14.sp, Sx.Dim, lineHeight = 20.sp)
                Spacer(Modifier.height(16.dp))
            }
            items(contacts, key = { it.email }) { p ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { app.go(Route.Person(p.email)) }.padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p.name, p.email, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Tx(p.name, 16.sp, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
                            Tx(whenText(p.last?.time ?: 0), 12.sp, if (p.waitingApproval > 0) Sx.Mint else Sx.Dim)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Tx(
                                if (p.waitingApproval > 0) "Joined Stow · wants to open your file" else p.last?.let(::summary) ?: p.email,
                                13.sp, if (p.waitingApproval > 0) Sx.MintHi else Sx.Dim, maxLines = 1, modifier = Modifier.weight(1f),
                            )
                            if (p.waitingApproval > 0) {
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.size(22.dp).clip(CircleShape).background(Sx.Mint), contentAlignment = Alignment.Center) {
                                    Tx("${p.waitingApproval}", 11.sp, Sx.Ink, FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                SxButton("Send to someone new") { adding = true }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SxOutlineButton("Open a received file", Modifier.weight(1f), enabled = !app.transferBusy) { open.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) }
                    SxOutlineButton("Check now", Modifier.weight(1f)) {
                        app.scope.launch { People.syncNote = "Checking…"; app.syncPeople(); if (People.syncNote == "Checking…") People.syncNote = "Nothing new." }
                    }
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
    if (sharing) ShareSpacesDialog(app, emptySet()) { sharing = false }
    if (adding) NewPersonDialog(onDismiss = { adding = false }) { e -> adding = false; app.go(Route.Person(e)) }
}

@Composable
private fun NewPersonDialog(onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    var e by remember { mutableStateOf("") }
    val ok = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(e.trim())
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Sx.Deep,
        title = { Tx("Send to", 18.sp, weight = FontWeight.SemiBold) },
        text = { SxField(e, { e = it }, "friend@gmail.com") },
        confirmButton = { TextButton(onClick = { if (ok) onOpen(e.trim().lowercase()) }, enabled = ok) { Tx("Open", 15.sp, if (ok) Sx.MintHi else Sx.Dim, FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    )
}

/** One person: what you sent each other, like a chat, and a composer to send a space with a short note. */
@Composable
fun PersonScreen(app: AppState, email: String) {
    val c = app.appContext
    BackHandler { app.back() }
    val thread = remember(History.events.toList(), email) { History.thread(email) }
    val asks = People.asks.filter { it.from == email }
    var found by remember { mutableStateOf<People.Found?>(null) }
    LaunchedEffect(email) { found = People.lookUp(c, email) }
    val name = thread.lastOrNull { !it.outgoing && it.name.isNotBlank() }?.name ?: email.substringBefore('@')
    var space by remember { mutableStateOf(app.currentSpace) }
    var note by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var pickSpace by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(thread.size, asks.size) { if (thread.isNotEmpty()) list.scrollToItem(thread.size + asks.size) }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { app.back() }, contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Sx.Paper)
            }
            Avatar(name, email, 38.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Tx(name, 17.sp, weight = FontWeight.SemiBold, maxLines = 1)
                val f = found
                Tx(
                    when {
                        f == null -> email
                        f.keys.isEmpty() -> "$email · not on Stow yet"
                        f.trust == People.Trust.CHANGED -> "$email · key changed"
                        else -> "$email · key ${f.keys.first().fingerprint}"
                    },
                    12.sp, if (f?.trust == People.Trust.CHANGED) Sx.Bad else Sx.Dim, maxLines = 1,
                )
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), state = list) {
            item {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Sx.CardTop).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Tx("Files here are locked so only this person's phone, or yours, can open them. Notes travel inside the locked file.", 12.sp, Sx.Dim, lineHeight = 17.sp)
                    }
                }
            }
            items(thread, key = { it.id }) { e -> Bubble(e, onAsk = if (!e.outgoing && e.docs.isNotEmpty() && e.status == Status.OPENED) ({ app.askAboutFile(e) }) else null) }
            items(asks, key = { it.docId }) { a ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Sx.CardTop).border(1.dp, Sx.Mint, RoundedCornerShape(14.dp)).padding(12.dp)) {
                    if (a.canApprove) {
                        Tx("$name joined Stow and wants to open ${a.title}.", 14.sp, lineHeight = 19.sp)
                        Tx("Their key: ${a.fingerprint}. If it matters, compare it with them first.", 12.sp, Sx.Dim, lineHeight = 16.sp)
                    } else {
                        Tx("$name joined Stow and is waiting for a file you sent before. This phone has no key for it (it was sent from another phone or an older Stow).", 14.sp, lineHeight = 19.sp)
                        Tx("Send it to them again below; it will be locked for their key ${a.fingerprint}.", 12.sp, Sx.Dim, lineHeight = 16.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (a.canApprove) SxButton("Allow", Modifier.weight(1f)) { app.scope.launch { People.syncNote = People.approve(c, a) } }
                        SxOutlineButton(if (a.canApprove) "Decline" else "Dismiss", Modifier.weight(1f), color = Sx.Dim) { app.scope.launch { People.syncNote = People.decline(c, a) } }
                    }
                }
            }
        }
        if (app.transferNote.isNotBlank() && app.transferBusy) Tx(app.transferNote, 12.sp, Sx.MintHi, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        // composer: which space, a note, send
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Sx.CardTop).padding(horizontal = 14.dp, vertical = 8.dp)) {
                Box {
                    val sp = app.store.space(space)
                    Tx("${sp.tag} ▾", 13.sp, spaceColor(sp), FontWeight.SemiBold, modifier = Modifier.clickable { pickSpace = true }.padding(vertical = 4.dp))
                    DropdownMenu(pickSpace, { pickSpace = false }, containerColor = Sx.Deep) {
                        app.store.spaces.forEach { s ->
                            DropdownMenuItem(text = { Tx("${s.name}   ${s.tag}", 15.sp) }, onClick = { space = s.id; pickSpace = false })
                        }
                    }
                }
                Box {
                    if (note.isEmpty()) Tx("Add a note (optional)", 15.sp, Sx.Dim)
                    BasicTextField(note, { note = it.take(NOTE_MAX) }, Modifier.fillMaxWidth(), textStyle = TextStyle(color = Sx.Paper, fontSize = 15.sp, fontFamily = Jakarta), cursorBrush = SolidColor(Sx.Mint), maxLines = 4)
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(if (app.transferBusy) Sx.Dim else Sx.Mint).clickable(enabled = !app.transferBusy && found != null, onClickLabel = "Send") { sending = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = Sx.Ink) }
        }
    }
    if (sending) found?.let { f ->
        SendDialog(app, backup = false, preset = listOf(f), onDismiss = { sending = false }) { pass, people, byEmail ->
            sending = false
            app.sendPack(setOf(space), pass, people, byEmail, note)
            note = ""
        }
    }
}

@Composable
private fun Bubble(e: Event, onAsk: (() -> Unit)? = null) {
    val mine = e.outgoing
    val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = if (mine) 16.dp else 4.dp, bottomEnd = if (mine) 4.dp else 16.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 290.dp).clip(shape).background(if (mine) Color(0xFF0F5A4A) else Sx.CardTop).padding(horizontal = 12.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PageGlyph(18.dp, if (mine) Sx.MintHi else Sx.Mint)
                Spacer(Modifier.width(6.dp))
                Tx(
                    if (mine) "${e.tags.ifBlank { "Documents" }} · ${e.count} document${if (e.count == 1) "" else "s"}"
                    else if (e.status == Status.ASKED) "A file sent before you joined" else "${e.count} document${if (e.count == 1) "" else "s"}" + if (e.tags.isNotBlank()) " · ${e.tags}" else "",
                    14.sp, Sx.Paper, FontWeight.SemiBold, maxLines = 2,
                )
            }
            if (e.note.isNotBlank()) { Spacer(Modifier.height(4.dp)); Tx(e.note, 15.sp, Sx.Paper, lineHeight = 21.sp) }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Tx(
                    when (e.status) {
                        Status.WAITING -> "waiting for them to join"
                        Status.APPROVED -> "you let them in"
                        Status.ASKED -> "waiting for their approval"
                        Status.OPENED -> "added here"
                        else -> "locked for their phone"
                    } + " · " + whenText(e.time),
                    11.sp, Color(0xB3E8EDF6),
                )
            }
            if (onAsk != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(Sx.Mint).clickable(onClick = onAsk).padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(androidx.compose.material.icons.Icons.Filled.Search, null, tint = Sx.Ink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Tx("Ask about this file", 13.sp, Sx.Ink, FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Share one or more spaces: pick them (and an optional note), then choose who it is for and how it leaves:
 * WhatsApp or any app, e-mail, locked for a person, or a passphrase.
 */
@Composable
fun ShareSpacesDialog(app: AppState, initial: Set<String>, onDismiss: () -> Unit) {
    val picked = remember { androidx.compose.runtime.mutableStateListOf<String>().apply { addAll(initial.ifEmpty { setOf(app.currentSpace) }) } }
    var note by remember { mutableStateOf("") }
    var next by remember { mutableStateOf(false) }
    if (!next) AlertDialog(
        onDismissRequest = onDismiss, containerColor = Sx.Deep,
        title = { Tx("Share", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Tx("Which spaces? Photos and files in them go into one locked .stow file.", 13.sp, Sx.Dim, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                SpaceChips(app, selected = picked.toSet(), counts = spaceCounts(app)) { id -> if (id in picked) picked.remove(id) else picked.add(id) }
                Spacer(Modifier.height(12.dp))
                SxField(note, { note = it.take(NOTE_MAX) }, "Note (optional, locked inside)", singleLine = false, minHeight = 72.dp)
            }
        },
        confirmButton = { TextButton(onClick = { next = true }, enabled = picked.isNotEmpty()) { Tx("Next", 15.sp, if (picked.isNotEmpty()) Sx.MintHi else Sx.Dim, FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Tx("Cancel", 15.sp, Sx.Dim) } },
    ) else SendDialog(app, backup = false, onDismiss = onDismiss) { pass, people, byEmail ->
        onDismiss()
        app.sendPack(picked.toSet(), pass, people, byEmail, note)
    }
}

/** The share button used in page headers. */
@Composable
fun ShareButton(label: String = "Share", onClick: () -> Unit) {
    Row(
        Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).border(1.5.dp, Sx.MintHi, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(androidx.compose.material.icons.Icons.Filled.Share, null, tint = Sx.MintHi, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Tx(label, 14.sp, Sx.MintHi, FontWeight.SemiBold)
    }
}
