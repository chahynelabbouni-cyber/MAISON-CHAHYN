package com.chahyn.espace

import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** État gardé en mémoire tant que l'appli tourne (pas besoin de relancer l'analyse en changeant d'onglet). */
private object EspaceState {
    val apps = mutableStateOf<List<AppInfo>?>(null)
    val cats = mutableStateOf<List<Category>?>(null)
    val selected = mutableStateMapOf<String, Boolean>()
}

private fun Context.size(b: Long): String = Formatter.formatShortFileSize(this, b)

@Composable
fun EspaceScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = AppState.resumeTick.intValue
    val hasUsage = remember(tick) { StorageTools.hasUsageAccess(ctx) }
    val hasFiles = remember(tick) { StorageTools.hasAllFiles(ctx) }
    val (total, free) = remember(tick) { StorageTools.overview() }

    var apps by EspaceState.apps
    var cats by EspaceState.cats
    val selected = EspaceState.selected
    var busy by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var openCat by remember { mutableStateOf<String?>(null) }

    fun loadApps() = scope.launch {
        busy = "Analyse des applications…"
        apps = withContext(Dispatchers.IO) { StorageTools.loadApps(ctx) }
        busy = null
    }

    fun scanFiles() = scope.launch {
        busy = "Analyse des fichiers…"
        val res = withContext(Dispatchers.IO) {
            StorageTools.scan { p -> scope.launch(Dispatchers.Main) { busy = "Analyse : $p" } }
        }
        selected.clear()
        res.forEach { c -> c.items.forEach { selected[it.path] = c.safe } }
        cats = res
        busy = null
    }

    // Recharge les applis au retour (après une désinstallation, un vidage de cache…)
    LaunchedEffect(tick, hasUsage) { if (apps != null) apps = withContext(Dispatchers.IO) { StorageTools.loadApps(ctx) } }

    val clearCache = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        ctx.toast(if (it.resultCode == android.app.Activity.RESULT_OK) "Cache de toutes les applis vidé ✅" else "Vidage annulé")
        loadApps()
    }

    ScreenColumn("Chahyn Espace", "Libère de la place sans perdre tes comptes ni tes données.") {

        // ---------- Vue d'ensemble ----------
        GlassCard(title = "Stockage", icon = Icons.Rounded.Storage, iconColor = IosTeal) {
            val used = total - free
            val frac = if (total > 0) used.toFloat() / total else 0f
            Text("${ctx.size(used)} utilisés sur ${ctx.size(total)}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(if (frac > 0.9f) IosPink else Accent))
            }
            BodyText("${ctx.size(free)} libres")
            val apps0 = apps
            val cats0 = cats
            if (apps0 != null || cats0 != null) {
                val cache = apps0?.sumOf { it.cacheBytes } ?: 0L
                val junk = cats0?.filter { it.safe }?.sumOf { it.total } ?: 0L
                val idle = apps0?.filter { !it.system && it.idleDays() >= 30 }?.sumOf { it.total } ?: 0L
                BodyText("Récupérable : cache ${ctx.size(cache)} · fichiers inutiles ${ctx.size(junk)} · applis inutilisées ${ctx.size(idle)}")
            }
            busy?.let { Text(it, color = IosOrange, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            PrimaryButton("🔍 Analyse complète", enabled = busy == null) {
                loadApps()
                if (hasFiles) scanFiles() else ctx.toast("Autorise « Accès à tous les fichiers » pour analyser les fichiers")
            }
        }

        // ---------- Autorisations ----------
        if (!hasUsage) {
            GlassCard(title = "Débloquer l'accès à l'utilisation", icon = Icons.Rounded.Lock, iconColor = IosOrange) {
                BodyText("Android bloque cette autorisation pour les applis installées hors Play Store (« paramètres restreints »). Pour la débloquer (une seule fois) :")
                Text(
                    "1. Touche le bouton ci-dessous (fiche de Chahyn Espace)\n" +
                        "2. En haut à droite, touche ⋮\n" +
                        "3. Choisis « Autoriser les paramètres restreints » et confirme avec ton code/empreinte\n" +
                        "4. Reviens ici et touche « Accès à l'utilisation »",
                    color = Color.White, fontSize = 14.sp, lineHeight = 21.sp
                )
                BodyText("Si tu ne vois pas ⋮ : essaie d'abord d'activer l'accès une fois (le message « accès refusé » doit apparaître), puis reviens sur la fiche.")
                PrimaryButton("1 · Ouvrir la fiche de l'appli") { StorageTools.openAppSettings(ctx, ctx.packageName) }
                SecondaryButton("2 · Accès à l'utilisation", Modifier.fillMaxWidth()) {
                    StorageTools.open(ctx, StorageTools.usageAccessIntent(ctx), android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
                BodyText("Sans cette autorisation, la liste des applis fonctionne quand même (désinstaller, archiver, vider le cache) mais sans les tailles ni la date d'utilisation.")
            }
        }
        if (!hasFiles) {
            GlassCard(title = "Accès aux fichiers", icon = Icons.Rounded.FolderOff, iconColor = IosPink) {
                ActionRow(Icons.Rounded.FolderOff, IosPink, "Accès à tous les fichiers",
                    "Pour trouver les fichiers cachés et vider le cache de toutes les applis", false) {
                    StorageTools.open(ctx, StorageTools.allFilesIntent(ctx),
                        android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        }

        // ---------- Cache global ----------
        GlassCard(title = "Vider le cache de toutes les applis", icon = Icons.Rounded.CleaningServices, iconColor = IosGreen) {
            val cache = apps?.sumOf { it.cacheBytes }
            BodyText(
                "Supprime uniquement les fichiers temporaires des applis. Tes comptes, connexions, messages et réglages restent intacts." +
                    (cache?.let { "\nCache actuel : ${ctx.size(it)}" } ?: "")
            )
            val intent = StorageTools.clearAllCacheIntent()
            PrimaryButton("🧹 Tout vider en 1 clic", enabled = intent != null) {
                if (!hasFiles) { ctx.toast("Autorise « Accès à tous les fichiers » d'abord"); StorageTools.open(ctx, StorageTools.allFilesIntent(ctx)) }
                else runCatching { clearCache.launch(intent!!) }.onFailure { ctx.toast("Non disponible sur cet appareil") }
            }
        }

        // ---------- Fichiers cachés ----------
        GlassCard(title = "Fichiers cachés & inutiles", icon = Icons.Rounded.Inventory2, iconColor = IosPink) {
            val list = cats
            when {
                !hasFiles -> BodyText("Autorise « Accès à tous les fichiers » pour lancer l'analyse.")
                list == null -> SecondaryButton("Analyser les fichiers", Modifier.fillMaxWidth(), enabled = busy == null) { scanFiles() }
                list.isEmpty() -> BodyText("Rien à nettoyer, ton stockage est propre ✨")
                else -> {
                    val bd = StorageTools.lastBreakdown
                    if (bd.isNotEmpty()) BodyText("Répartition : " + bd.entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.key} ${ctx.size(it.value)}" })
                    list.forEach { c ->
                        CategoryRow(ctx, c, selected, expanded = openCat == c.id) { openCat = if (openCat == c.id) null else c.id }
                    }
                    val sel = list.flatMap { it.items }.filter { selected[it.path] == true }
                    PrimaryButton("Supprimer la sélection (${ctx.size(sel.sumOf { it.size })})", enabled = sel.isNotEmpty() && busy == null) {
                        confirmDelete = true
                    }
                    SecondaryButton("Relancer l'analyse", Modifier.fillMaxWidth(), enabled = busy == null) { scanFiles() }
                    if (confirmDelete) AlertDialog(
                        onDismissRequest = { confirmDelete = false },
                        title = { Text("Supprimer ${sel.size} élément(s) ?") },
                        text = { Text("${ctx.size(sel.sumOf { it.size })} vont être libérés. Cette suppression est définitive.") },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmDelete = false
                                scope.launch {
                                    busy = "Suppression…"
                                    val (freed, n) = withContext(Dispatchers.IO) { StorageTools.delete(ctx, sel) }
                                    ctx.toast("$n élément(s) supprimé(s) · ${ctx.size(freed)} libérés ✅")
                                    busy = null
                                    scanFiles()
                                }
                            }) { Text("Supprimer", color = IosPink) }
                        },
                        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annuler") } }
                    )
                }
            }
        }

        // ---------- Applications ----------
        AppsCard(ctx, hasUsage, apps, busy == null) { loadApps() }
    }
}

@Composable
private fun CategoryRow(ctx: Context, c: Category, selected: MutableMap<String, Boolean>, expanded: Boolean, onToggle: () -> Unit) {
    val all = c.items.all { selected[it.path] == true }
    val some = c.items.any { selected[it.path] == true }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.06f)).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = all, onCheckedChange = { v -> c.items.forEach { selected[it.path] = v } },
                colors = CheckboxDefaults.colors(checkedColor = Accent, uncheckedColor = if (some) Accent else Color.White.copy(alpha = 0.6f))
            )
            Column(Modifier.weight(1f).clickable(onClick = onToggle)) {
                Text(c.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("${c.items.size} élément(s) · ${ctx.size(c.total)}" + if (!c.safe) " · à vérifier" else "", color = TextDim, fontSize = 12.sp)
            }
            Text(if (expanded) "▲" else "▼", color = TextDim, modifier = Modifier.clickable(onClick = onToggle).padding(8.dp))
        }
        if (expanded) {
            Text(c.description, color = TextDim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp))
            c.items.take(150).forEach { f -> FileRow(ctx, f, selected) }
            if (c.items.size > 150) Text("… et ${c.items.size - 150} autres", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun FileRow(ctx: Context, f: FileItem, selected: MutableMap<String, Boolean>) {
    val root = android.os.Environment.getExternalStorageDirectory().absolutePath
    Row(Modifier.fillMaxWidth().clickable { selected[f.path] = selected[f.path] != true }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = selected[f.path] == true, onCheckedChange = { selected[f.path] = it },
            colors = CheckboxDefaults.colors(checkedColor = Accent, uncheckedColor = Color.White.copy(alpha = 0.5f)))
        Column(Modifier.weight(1f)) {
            Text(File(f.path).name + if (f.isDir) "/" else "", color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.path.removePrefix(root).substringBeforeLast('/').ifEmpty { "/" }, color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(ctx.size(f.size), color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
    }
}

// ================= Applications =================

private val iconCache = HashMap<String, ImageBitmap?>()

private fun appIcon(ctx: Context, pkg: String): ImageBitmap? = iconCache.getOrPut(pkg) {
    runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
}

private fun idleLabel(a: AppInfo): String {
    val d = a.idleDays()
    return when {
        a.lastUsed == 0L -> "jamais ouverte récemment"
        d == 0L -> "utilisée aujourd'hui"
        d == 1L -> "utilisée hier"
        else -> "pas ouverte depuis $d j"
    }
}

@Composable
private fun AppsCard(ctx: Context, hasUsage: Boolean, apps: List<AppInfo>?, enabled: Boolean, reload: () -> Unit) {
    var sort by remember { mutableStateOf("idle") }
    var showSystem by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<AppInfo?>(null) }
    val checked = remember { mutableStateMapOf<String, Boolean>() }
    val queue = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()

    // Désinstallation en série : chaque confirmation Android s'enchaîne automatiquement.
    var waiting by remember { mutableStateOf(false) }
    val uninstall = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { waiting = false }
    LaunchedEffect(queue.size, waiting) {
        if (waiting) return@LaunchedEffect
        val next = queue.firstOrNull() ?: return@LaunchedEffect
        queue.removeAt(0)
        if (StorageTools.isInstalled(ctx, next)) {
            waiting = true
            runCatching { uninstall.launch(StorageTools.uninstallIntent(next)) }.onFailure { waiting = false }
        }
    }

    GlassCard(title = "Applications", icon = Icons.Rounded.Apps, iconColor = IosIndigo) {
        if (!hasUsage) BodyText("⚠️ Sans « Accès à l'utilisation » : tailles et dates inconnues (voir la carte de déblocage plus haut). Tu peux quand même agir sur chaque appli.")
        if (apps == null) { SecondaryButton("Analyser les applis", Modifier.fillMaxWidth(), enabled = enabled) { reload() }; return@GlassCard }

        val unused = if (hasUsage) apps.filter { !it.system && it.idleDays() >= 30 } else emptyList()
        BodyText("${unused.size} appli(s) pas ouvertes depuis plus de 30 jours (${ctx.size(unused.sumOf { it.total })}).")
        Chips(listOf("idle" to "Peu utilisées", "size" to "Plus lourdes", "cache" to "Plus de cache"), sort) { sort = it }
        SettingSwitch("Afficher les applis système", "Elles ne peuvent pas être désinstallées, mais leur cache peut être vidé", showSystem) { showSystem = it }

        val list = apps.filter { showSystem || !it.system }.let { l ->
            if (!hasUsage) l.sortedBy { it.label.lowercase() } else when (sort) {
                "size" -> l.sortedByDescending { it.total }
                "cache" -> l.sortedByDescending { it.cacheBytes }
                else -> l.sortedWith(compareByDescending<AppInfo> { it.idleDays() }.thenByDescending { it.total })
            }
        }

        val sel = list.filter { checked[it.pkg] == true }
        if (sel.isNotEmpty()) {
            Text("${sel.size} sélectionnée(s) · ${ctx.size(sel.sumOf { it.total })}", color = Color.White, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (StorageTools.canArchive()) SecondaryButton("Archiver", Modifier.weight(1f)) {
                    scope.launch { sel.forEach { StorageTools.requestArchive(ctx, it.pkg); kotlinx.coroutines.delay(400) } }
                    checked.clear()
                }
                SecondaryButton("Désinstaller", Modifier.weight(1f)) { queue.addAll(sel.map { it.pkg }); checked.clear() }
            }
        } else if (unused.isNotEmpty()) {
            SecondaryButton("Sélectionner les applis inutilisées", Modifier.fillMaxWidth()) { unused.forEach { checked[it.pkg] = true } }
        }

        list.take(200).forEach { a ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { menuFor = a }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!a.system) Checkbox(checked = checked[a.pkg] == true, onCheckedChange = { checked[a.pkg] = it },
                    colors = CheckboxDefaults.colors(checkedColor = Accent, uncheckedColor = Color.White.copy(alpha = 0.5f)))
                else Spacer(Modifier.width(48.dp))
                appIcon(ctx, a.pkg)?.let { Image(it, null, Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (hasUsage) "${idleLabel(a)} · cache ${ctx.size(a.cacheBytes)}" else "Touche pour les options",
                        color = if (hasUsage && a.idleDays() >= 30 && !a.system) IosOrange else TextDim, fontSize = 12.sp)
                }
                if (hasUsage) Text(ctx.size(a.total), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }

    menuFor?.let { a ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(a.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (hasUsage) Text("Appli : ${ctx.size(a.appBytes)}\nDonnées : ${ctx.size(a.dataBytes)}\nCache : ${ctx.size(a.cacheBytes)}\n${idleLabel(a).replaceFirstChar { it.uppercase() }}" +
                        if (a.fgLast30d > 0) " · ${a.fgLast30d / 60000} min sur 30 j" else "")
                    Text("• Vider le cache : ouvre la fiche → Stockage → « Vider le cache ». Ne touche PAS « Effacer les données » si tu veux rester connecté.", fontSize = 13.sp)
                    if (StorageTools.canArchive() && !a.system) Text("• Archiver : retire l'appli mais garde ton compte et tes données. Elle se réinstalle d'un appui sur son icône.", fontSize = 13.sp)
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { menuFor = null; StorageTools.openAppSettings(ctx, a.pkg) }) { Text("Vider le cache") }
                    if (StorageTools.canArchive() && !a.system)
                        TextButton(onClick = { menuFor = null; StorageTools.requestArchive(ctx, a.pkg) }) { Text("Archiver (garde le compte)") }
                    if (!a.system)
                        TextButton(onClick = { menuFor = null; queue.add(a.pkg) }) { Text("Désinstaller", color = IosPink) }
                }
            },
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text("Fermer") } }
        )
    }
}
