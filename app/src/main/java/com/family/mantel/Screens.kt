package com.family.mantel

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val Ink = Color(0xFF0E1719)
private val Panel = Color(0xFF17262A)
private val Text1 = Color(0xFFEEF2EC)
private val Text2 = Color(0xFFA9BAB8)
private val Brass = Color(0xFFF0B94D)

@Composable
fun MantelTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Brass, onPrimary = Color(0xFF1B1405), background = Ink, onBackground = Text1,
        surface = Ink, onSurface = Text1, onSurfaceVariant = Text2, outline = Color(0xFF5B7074),
        surfaceContainer = Panel, surfaceContainerHigh = Color(0xFF1E3035), surfaceContainerHighest = Color(0xFF24373B),
        secondaryContainer = Color(0xFF3A3520), onSecondaryContainer = Brass, error = Color(0xFFFFB4A3),
    ),
    content = { Surface(color = Ink, contentColor = Text1, content = content) },
)

// ---- Settings ----

@Composable
fun SettingsScreen(library: PhotoLibrary, openNas: (Int) -> Unit, go: (Screen) -> Unit) {
    val prefs = library.prefs
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Mantel", Modifier.weight(1f), fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
            Button({ go(Screen.Frame) }) { Text("Start the slideshow", fontSize = 16.sp, modifier = Modifier.padding(6.dp)) }
        }
        Spacer(Modifier.height(24.dp))
        BoxWithConstraints {
            if (maxWidth >= 720.dp) Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                Column(Modifier.weight(1f)) { Sources(library, openNas, go); Spacer(Modifier.height(32.dp)); About() }
                Column(Modifier.weight(1f)) { Display(prefs) }
            } else Column { Sources(library, openNas, go); Spacer(Modifier.height(32.dp)); Display(prefs); Spacer(Modifier.height(32.dp)); About() }
        }
    }
}

@Composable
private fun Sources(library: PhotoLibrary, openNas: (Int) -> Unit, go: (Screen) -> Unit) {
    val prefs = library.prefs
    val context = LocalContext.current
    var tabletOn by remember { mutableStateOf(prefs.tabletOn) }
    var picked by remember { mutableStateOf(prefs.albums) }
    var denied by remember { mutableStateOf(false) }
    val phoneCount by produceState<Int?>(null) { value = withContext(Dispatchers.IO) { library.phonePhotos().size } }
    val nasCounts by produceState<List<Int>?>(null) { value = withContext(Dispatchers.IO) { library.nas.map { it.files().size } } }
    val albums by produceState(emptyList<Album>(), tabletOn) {
        value = if (tabletOn) withContext(Dispatchers.IO) { library.albums() } else emptyList()
    }
    fun setTablet(on: Boolean) { tabletOn = on; prefs.tabletOn = on }

    val wanted = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT == 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val ok = r.values.any { it }
        denied = !ok; setTablet(ok)
    }

    Heading("Photos")
    Group {
        library.nas.forEachIndexed { i, place ->
            if (place.address.isNotEmpty()) LinkRow(place.address, "NAS" + (nasCounts?.let { ", " + photos(it[i]) } ?: ""), "Change") { openNas(i) }
        }
        val free = library.nas.indexOfFirst { it.address.isEmpty() }
        if (free >= 0) LinkRow("Add a NAS folder", "Show shared folders from your home network, up to ${NasLocation.MAX}", "Add") { openNas(free) }
        LinkRow("From a phone", phoneCount.let { if (it == null || it == 0) "Send photos to the tablet over Wi-Fi" else photos(it) }, "Add") { go(Screen.Phone) }
        SwitchRow("On this tablet", if (denied) "Allow photo access for Mantel in Android settings first" else "Show photos saved on this tablet", tabletOn) { on ->
            val has = wanted.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
            if (on && !has) ask.launch(wanted) else setTablet(on)
        }
    }
    if (tabletOn && albums.size > 1) {
        Text("Albums on this tablet", Modifier.padding(top = 20.dp, bottom = 4.dp), color = Text2)
        Text(if (picked.isEmpty()) "Showing all of them. Tick some to show only those." else "Showing only the ticked ones.", color = Text2, fontSize = 14.sp)
        albums.forEach { a ->
            fun flip() { picked = if (a.id in picked) picked - a.id else picked + a.id; prefs.albums = picked }
            Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { flip() }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(a.id in picked, null, Modifier.padding(end = 12.dp))
                Text(a.name, Modifier.weight(1f)); Text(a.count.toString(), color = Text2)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Display(prefs: Prefs) {
    val context = LocalContext.current
    var interval by remember { mutableIntStateOf(prefs.intervalSec) }
    var night by remember { mutableStateOf(prefs.night) }
    var from by remember { mutableIntStateOf(prefs.nightStart) }
    var to by remember { mutableIntStateOf(prefs.nightEnd) }

    Heading("Slideshow")
    Group {
        Column(Modifier.padding(20.dp, 16.dp)) {
            Text("Change photo every", fontSize = 17.sp)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5 to "5 sec", 10 to "10 sec", 15 to "15 sec", 30 to "30 sec", 60 to "1 min", 300 to "5 min", 1800 to "30 min").forEach { (s, label) ->
                    FilterChip(interval == s, { interval = s; prefs.intervalSec = s }, { Text(label) })
                }
            }
        }
        Toggle("Shuffle", "Off plays each folder in order", prefs.shuffle) { prefs.shuffle = it }
        Toggle("Fill the screen", "Crops photos that don't match the tablet's shape", prefs.fill) { prefs.fill = it }
        Toggle("Slow zoom", "Photos drift gently while they show", prefs.zoom) { prefs.zoom = it }
        Toggle("Clock and date", null, prefs.clock) { prefs.clock = it }
        Toggle("File name", "Shows faintly in the top left corner. Tap it to copy.", prefs.fileName) { prefs.fileName = it }
    }
    Spacer(Modifier.height(16.dp))
    Group {
        SwitchRow("Go dark at night", "Tap the screen to wake it for five minutes", night) { night = it; prefs.night = it }
        if (night) Row(Modifier.padding(20.dp, 0.dp, 20.dp, 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("From", color = Text2); HourPicker(from) { from = it; prefs.nightStart = it }
            Text("until", color = Text2); HourPicker(to) { to = it; prefs.nightEnd = it }
        }
        LinkRow("Screensaver", "Start the slideshow by itself while charging", "Set up") {
            runCatching { context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) }
        }
    }
}

@Composable
private fun HourPicker(hour: Int, set: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val as24 = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    fun name(h: Int) = if (as24) "%02d:00".format(h) else "${(h + 11) % 12 + 1} ${if (h < 12) "AM" else "PM"}"
    Box {
        OutlinedButton({ open = true }) { Text(name(hour)) }
        DropdownMenu(open, { open = false }) {
            (0..23).forEach { h -> DropdownMenuItem({ Text(name(h)) }, { set(h); open = false }) }
        }
    }
}

@Composable
private fun About() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Update?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    suspend fun check() {
        busy = true; status = "Checking for updates"
        runCatching { withContext(Dispatchers.IO) { Updates.check() } }
            .onSuccess { update = it; status = it?.notes ?: "Up to date" }
            .onFailure { status = "Couldn't check for updates" }
        busy = false
    }
    LaunchedEffect(Unit) { check() }

    Heading("About")
    Group {
        val ready = update
        LinkRow(if (ready == null) "Mantel ${BuildConfig.VERSION_NAME}" else "Mantel ${ready.version} is available", status,
            if (busy) "" else if (ready == null) "Check" else "Update") {
            if (!busy) scope.launch {
                if (ready == null) check() else {
                    busy = true; status = "Downloading. Mantel closes when it's done, so open it again after."
                    status = Updates.install(context); busy = false
                }
            }
        }
    }
}

// ---- NAS ----

@Composable
fun NasScreen(library: PhotoLibrary, place: Int, back: () -> Unit) {
    val location = library.nas[place]
    val login = remember { location.login }
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(login.address) }
    var user by remember { mutableStateOf(login.user) }
    var password by remember { mutableStateOf(login.password) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(login.address.isNotEmpty()) }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    Page("NAS folder", back) {
        Column(Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            Text("Type the address, then the shared folder, then any folder inside it. Mantel only reads from the NAS and never changes it.", color = Text2)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Address and folder") },
                placeholder = { Text("192.168.1.20/photos/Family") }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Uri))
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("User name") }, singleLine = true,
                supportingText = { Text("Leave empty if the folder is open to guests") },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !busy, onClick = {
                    val typed = NasLogin(address.trim(), user.trim(), password)
                    val config = typed.config()
                    val twin = config?.let { c -> library.nas.firstOrNull { o -> o !== location && parseNasAddress(o.address)?.let { overlaps(it, c) } == true } }
                    if (config == null) {
                        failed = true; result = "Add the shared folder after the address, like 192.168.1.20/photos."
                    } else if (twin != null) {
                        failed = true; result = "This overlaps with ${twin.address}, so its photos would show twice."
                    } else {
                        busy = true; result = null
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { location.connect(typed) } }
                            busy = false; failed = r.isFailure || r.getOrNull() == 0
                            if (r.isSuccess) saved = true
                            result = r.fold({ if (it == 0) "Connected, but there are no photos in that folder." else "Connected. Found ${photos(it)}." }, Nas::explain)
                        }
                    }
                }) { Text("Connect") }
                if (saved) TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { location.forget() }
                        back()
                    }
                }) { Text("Remove") }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            }
            result?.let { Text(it, Modifier.padding(top = 16.dp), color = if (failed) MaterialTheme.colorScheme.error else Text1) }
        }
    }
}

// ---- Phone ----

@Composable
fun PhoneScreen(library: PhotoLibrary, back: () -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    val main = LocalContext.current.mainExecutor()
    val server = remember {
        runCatching {
            UploadServer(library.fromPhone, { f -> decodePhoto(64) { f.inputStream() } != null }) { main.execute { version++ } }
        }.getOrNull()
    }
    DisposableEffect(server) { onDispose { server?.close() } }
    val address = remember { UploadServer.wifiAddress() }
    val files by produceState(emptyList<File>(), version) { value = withContext(Dispatchers.IO) { library.phonePhotos() } }
    PhoneContent(if (server == null || address == null) null else "http://$address:${server.port}/?t=${server.code}", files, back) { f ->
        f.delete(); version++
    }
}

private fun android.content.Context.mainExecutor() = ContextCompat.getMainExecutor(this)

@Composable
fun PhoneContent(link: String?, files: List<File>, back: () -> Unit, delete: (File) -> Unit) {
    var removing by remember { mutableStateOf<File?>(null) }
    Page("Add from a phone", back) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 720.dp
            val invite: @Composable () -> Unit = {
                if (link == null) Text("Connect the tablet to Wi-Fi, then open this screen again.")
                else Column(Modifier.width(280.dp)) {
                    val qr = remember(link) { qrCode(link) }
                    Image(qr.asImageBitmap(), "QR code for sending photos", Modifier.size(if (wide) 280.dp else 200.dp).clip(RoundedCornerShape(16.dp)), filterQuality = FilterQuality.None)
                    Spacer(Modifier.height(16.dp))
                    Text("Scan this with the phone's camera", fontSize = 19.sp, fontWeight = FontWeight.Medium)
                    Text("The phone must be on the same Wi-Fi. Keep this screen open until the photos have arrived.", Modifier.padding(top = 6.dp), color = Text2)
                }
            }
            val grid: @Composable () -> Unit = {
                if (files.isEmpty()) Text("Photos you send will appear here.", color = Text2)
                else Column {
                    Text("${photos(files.size)}. Tap one to remove it.", Modifier.padding(bottom = 12.dp), color = Text2)
                    LazyVerticalGrid(GridCells.Adaptive(132.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(files, key = { it.name }) { f -> Thumb(f) { removing = f } }
                    }
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) { invite(); Box(Modifier.weight(1f)) { grid() } }
            else Column(verticalArrangement = Arrangement.spacedBy(24.dp)) { invite(); Box(Modifier.weight(1f)) { grid() } }
        }
    }
    removing?.let { f ->
        AlertDialog({ removing = null }, title = { Text("Remove this photo?") },
            text = { Text("It will be deleted from the tablet. The copy on the phone stays.") },
            confirmButton = { TextButton({ delete(f); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Keep") } })
    }
}

@Composable
private fun Thumb(file: File, tap: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { runCatching { decodePhoto(320) { file.inputStream() } }.getOrNull() } }
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Panel).clickable(onClickLabel = "Remove", onClick = tap)) {
        bmp?.let { Image(it.asImageBitmap(), "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

fun qrCode(text: String): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 3))
    val k = 8
    val w = m.width * k
    return Bitmap.createBitmap(IntArray(w * w) { if (m[it % w / k, it / w / k]) 0xFF0E1719.toInt() else -1 }, w, w, Bitmap.Config.ARGB_8888)
}

// ---- Pieces ----

private fun photos(n: Int) = if (n == 1) "1 photo" else "%,d photos".format(n)

@Composable
private fun Page(title: String, back: () -> Unit, content: @Composable () -> Unit) =
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 32.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(back, Modifier.offset(x = (-12).dp)) { Icon(painterResource(R.drawable.ic_back), "Back") }
            Text(title, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(20.dp))
        content()
    }

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(bottom = 12.dp), fontSize = 20.sp, fontWeight = FontWeight.Medium)

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel), content = content)

@Composable
private fun Toggle(title: String, detail: String?, initial: Boolean, set: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    SwitchRow(title, detail, on) { on = it; set(it) }
}

@Composable
private fun SwitchRow(title: String, detail: String?, on: Boolean, set: (Boolean) -> Unit) =
    BaseRow(title, detail, Role.Switch, { set(!on) }) { Switch(on, null) }

@Composable
private fun LinkRow(title: String, detail: String?, action: String, tap: () -> Unit) =
    BaseRow(title, detail, Role.Button, tap) { Text(action, color = Brass, fontWeight = FontWeight.Medium) }

@Composable
private fun BaseRow(title: String, detail: String?, role: Role, tap: () -> Unit, end: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = role, onClick = tap).padding(20.dp, 14.dp).heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, fontSize = 17.sp)
            if (detail != null) Text(detail, color = Text2, fontSize = 14.sp)
        }
        end()
    }
