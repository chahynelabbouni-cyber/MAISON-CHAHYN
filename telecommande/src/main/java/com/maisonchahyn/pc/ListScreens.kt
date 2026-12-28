package com.maisonchahyn.pc

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import java.io.IOException

private fun JSONObject.items(): List<JSONObject> = getJSONArray("items").let { a -> List(a.length()) { a.getJSONObject(it) } }

/** Coins arrondis en haut du premier et en bas du dernier : une liste iOS, mais paresseuse. */
@Composable
private fun Cell(i: Int, n: Int, start: androidx.compose.ui.unit.Dp = 60.dp, content: @Composable () -> Unit) {
    val top = if (i == 0) 22.dp else 0.dp
    val bottom = if (i == n - 1) 22.dp else 0.dp
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(pal.card)) {
        content()
        if (i < n - 1) Line(start)
    }
}

@Composable
private fun Loading() = Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { CircularProgressIndicator(color = Blue) }

@Composable
fun AppsScreen() {
    var mode by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<JSONObject>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    var stop by remember { mutableStateOf<JSONObject?>(null) }

    LaunchedEffect(mode, version) {
        error = null
        try { items = Link.get(listOf("/api/apps", "/api/windows", "/api/processes")[mode]).items() } catch (e: IOException) { error = e.message }
    }
    fun later() = Link.act { kotlinx.coroutines.delay(700); version++ }
    val shown = items?.filter { search.isBlank() || (it.optString("name") + it.optString("title")).contains(search, true) }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        Title("Applis") { IconButton({ version++ }) { Icon(Icons.Rounded.Refresh, "Actualiser", tint = Blue) } }
        Segments(listOf("Lancer", "Fenêtres", "Processus"), mode) { if (it != mode) { items = null; search = ""; mode = it } }
        Spacer(Modifier.height(10.dp))
        Field(search, if (mode == 0) "Rechercher, ou coller un lien à ouvrir" else "Rechercher", false) { search = it }
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f), contentPadding = WindowInsets.navigationBars.asPaddingValues().let { PaddingValues(bottom = it.calculateBottomPadding() + TabSpace) }) {
            val url = search.trim()
            if (mode == 0 && (url.startsWith("https://") || url.startsWith("http://"))) item {
                Group { Row_("Ouvrir ce lien sur le PC", Icons.Rounded.Language, Blue, url, onClick = { Link.act("Lien ouvert sur le PC") { Link.post("/api/open", "url" to url) } }) }
            }
            else if (error != null) item { Empty(error!!) }
            else if (shown == null) item { Loading() }
            else if (shown.isEmpty()) item { Empty("Rien à afficher") }
            else itemsIndexed(shown) { i, it ->
                Cell(i, shown.size) {
                    when (mode) {
                        0 -> Row_(it.getString("name"), Icons.Rounded.Apps, colorFor(it.getString("name")), chevron = true, onClick = {
                            Link.act("${it.getString("name")} s'ouvre sur le PC") { Link.post("/api/open", "path" to it.getString("path")) }
                        })
                        1 -> Row_(it.getString("title"), Icons.Rounded.WebAsset, colorFor(it.getString("app")), it.getString("app").removeSuffix(".exe"),
                            onClick = { Link.act("Fenêtre mise au premier plan") { Link.post("/api/window", "id" to it.getLong("id"), "action" to "focus") } },
                            trailing = {
                                IconButton({ Link.act { Link.post("/api/window", "id" to it.getLong("id"), "action" to "close") }; later() }) { Icon(Icons.Rounded.Close, "Fermer", tint = pal.sub) }
                            })
                        else -> Row_(it.getString("name"), Icons.Rounded.Memory, Gray, size(it.getLong("mem")), trailing = {
                            TextButton({ stop = it }) { T("Arrêter", 15, Red) }
                        })
                    }
                }
            }
        }
    }
    stop?.let { p ->
        Confirm("Arrêter ${p.getString("name")} ?", "Le travail non enregistré dans cette appli sera perdu.", "Arrêter", true, { stop = null }) {
            Link.act("${p.getString("name")} arrêté") { Link.post("/api/kill", "pid" to p.getInt("pid")) }; later()
        }
    }
}

private fun colorFor(s: String) = listOf(Blue, Green, Orange, Red, Purple, Indigo, Teal)[(s.hashCode() and 0x7fffffff) % 7]

private fun iconFor(name: String): Pair<ImageVector, Color> = when (name.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic" -> Icons.Rounded.Image to Green
    "mp4", "mkv", "avi", "mov", "webm" -> Icons.Rounded.Movie to Purple
    "mp3", "wav", "flac", "m4a", "ogg" -> Icons.Rounded.MusicNote to Red
    "pdf" -> Icons.Rounded.PictureAsPdf to Red
    "zip", "rar", "7z" -> Icons.Rounded.FolderZip to Orange
    "xls", "xlsx", "csv" -> Icons.Rounded.TableChart to Green
    else -> Icons.Rounded.Description to Gray
}

@Composable
fun FilesScreen() {
    val context = LocalContext.current
    var path by remember { mutableStateOf("") }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(path, version) {
        data = null; error = null
        try { data = Link.get("/api/files?path=" + Uri.encode(path)) } catch (e: IOException) { error = e.message }
    }
    fun up() { path = data?.optString("parent") ?: "" }
    BackHandler(path.isNotEmpty()) { up() }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) Link.act(if (uris.size == 1) "Fichier envoyé" else "${uris.size} fichiers envoyés") {
            try {
                uris.forEachIndexed { i, u -> busy = "Envoi ${i + 1}/${uris.size}…"; send(context, u, path) }
            } finally { busy = null; version++ }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        Title(if (path.isEmpty()) "Fichiers" else path.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/')) {
            if (path.isNotEmpty()) IconButton(::up) { Icon(Icons.Rounded.ArrowUpward, "Dossier parent", tint = Blue) }
        }
        Press({ if (busy == null) pick.launch("*/*") }, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Blue).padding(14.dp), Arrangement.Center, Alignment.CenterVertically) {
                Icon(Icons.Rounded.UploadFile, null, tint = Color.White)
                T("  " + (busy ?: if (path.isEmpty()) "Envoyer dans Téléchargements" else "Envoyer dans ce dossier"), 16, Color.White, FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(12.dp))
        val items = data?.items()
        LazyColumn(Modifier.weight(1f), contentPadding = WindowInsets.navigationBars.asPaddingValues().let { PaddingValues(bottom = it.calculateBottomPadding() + TabSpace) }) {
            if (error != null) item { Empty(error!!) }
            else if (items == null) item { Loading() }
            else if (items.isEmpty()) item { Empty("Dossier vide") }
            else itemsIndexed(items) { i, f ->
                Cell(i, items.size) {
                    val name = f.getString("name")
                    if (f.getBoolean("dir")) Row_(name, if (name.startsWith("Disque ")) Icons.Rounded.Storage else Icons.Rounded.Folder, Blue, chevron = true, onClick = { path = f.getString("path") })
                    else iconFor(name).let { (ic, c) -> Row_(name, ic, c, size(f.getLong("size")), onClick = { chosen = f }) }
                }
            }
        }
    }
    chosen?.let { f ->
        val name = f.getString("name")
        AlertDialog({ chosen = null }, shape = RoundedCornerShape(26.dp), containerColor = if (pal.dark) pal.fill else pal.card,
            title = { T(name, 18, weight = FontWeight.SemiBold, lines = 2) },
            text = {
                Column {
                    TextButton({
                        chosen = null
                        Link.act("Enregistré dans Téléchargements") { busy = "Réception…"; try { receive(context, f.getString("path"), name) } finally { busy = null } }
                    }, Modifier.fillMaxWidth(), enabled = busy == null) { T("Télécharger sur le téléphone", 17, Blue) }
                    TextButton({
                        chosen = null
                        Link.act("Ouvert sur le PC") { Link.post("/api/open", "path" to f.getString("path")) }
                    }, Modifier.fillMaxWidth()) { T("Ouvrir sur le PC", 17, Blue) }
                }
            },
            confirmButton = { TextButton({ chosen = null }) { T("Annuler", 17, Blue) } })
    }
}

private suspend fun send(context: Context, uri: Uri, dir: String) {
    var name = "fichier"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
    val body = object : RequestBody() {
        override fun contentType(): MediaType = "application/octet-stream".toMediaType()
        override fun writeTo(sink: BufferedSink) {
            (context.contentResolver.openInputStream(uri) ?: throw IOException("Fichier illisible")).source().use { sink.writeAll(it) }
        }
    }
    Link.upload("/api/upload?dir=${Uri.encode(dir)}&name=${Uri.encode(name)}", body)
}

private suspend fun receive(context: Context, path: String, name: String) {
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    val r = context.contentResolver
    Link.raw("/api/file?path=" + Uri.encode(path), long = true) { response ->
        if (!response.isSuccessful) throw PcException("Le PC refuse d'envoyer ce fichier")
        val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }) ?: throw PcException("Impossible d'écrire sur le téléphone")
        try {
            r.openOutputStream(uri)!!.use { out -> response.body!!.byteStream().copyTo(out, 1 shl 16) }
            r.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            r.delete(uri, null, null)
            throw e
        }
    }
}
