package com.chahyn.espace

import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.core.content.IntentCompat
import com.chahyn.espace.toast
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Une application installée avec son poids et son utilisation. */
data class AppInfo(
    val pkg: String,
    val label: String,
    val system: Boolean,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val lastUsed: Long,      // 0 = jamais vue dans l'historique
    val installed: Long,
    val fgLast30d: Long,     // temps passé dans l'appli sur 30 jours (ms)
) {
    val total get() = appBytes + dataBytes
    /** Jours depuis la dernière ouverture (ou depuis l'installation si jamais ouverte). */
    fun idleDays(now: Long = System.currentTimeMillis()): Long =
        TimeUnit.MILLISECONDS.toDays(now - (if (lastUsed > 0) lastUsed else installed))
}

data class FileItem(val path: String, val size: Long, val isDir: Boolean, val modified: Long)

data class Category(
    val id: String,
    val title: String,
    val description: String,
    /** true = sans risque : coché par défaut. */
    val safe: Boolean,
    val items: List<FileItem>,
) {
    val total get() = items.sumOf { it.size }
}

object StorageTools {

    // ---------- Permissions ----------

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun usageAccessIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.parse("package:${ctx.packageName}")
        }

    fun hasAllFiles(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun allFilesIntent(ctx: Context): Intent =
        if (Build.VERSION.SDK_INT >= 30)
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
        else appDetailsIntent(ctx.packageName)

    // ---------- Vue d'ensemble ----------

    /** (total, libre) en octets pour la mémoire interne. */
    fun overview(): Pair<Long, Long> {
        val st = StatFs(Environment.getDataDirectory().path)
        return st.totalBytes to st.availableBytes
    }

    // ---------- Applications ----------

    fun loadApps(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val ssm = ctx.getSystemService(StorageStatsManager::class.java)
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()

        val lastUsed = HashMap<String, Long>()
        val fg30 = HashMap<String, Long>()
        runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - TimeUnit.DAYS.toMillis(730), now)
                .forEach { s -> if (s.lastTimeUsed > (lastUsed[s.packageName] ?: 0L)) lastUsed[s.packageName] = s.lastTimeUsed }
            usm.queryAndAggregateUsageStats(now - TimeUnit.DAYS.toMillis(30), now)
                .forEach { (p, s) -> fg30[p] = s.totalTimeInForeground }
        }

        val user = Process.myUserHandle()
        return pm.getInstalledApplications(0).mapNotNull { ai ->
            if (ai.packageName == ctx.packageName) return@mapNotNull null
            val system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val stats = runCatching { ssm.queryStatsForPackage(ai.storageUuid ?: StorageManager.UUID_DEFAULT, ai.packageName, user) }.getOrNull()
            val installed = runCatching { pm.getPackageInfo(ai.packageName, 0).firstInstallTime }.getOrDefault(0L)
            AppInfo(
                pkg = ai.packageName,
                label = ai.loadLabel(pm).toString(),
                system = system,
                appBytes = stats?.appBytes ?: 0L,
                dataBytes = stats?.dataBytes ?: 0L,
                cacheBytes = stats?.cacheBytes ?: 0L,
                lastUsed = lastUsed[ai.packageName] ?: 0L,
                installed = installed,
                fgLast30d = fg30[ai.packageName] ?: 0L,
            )
        }
    }

    fun appDetailsIntent(pkg: String) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Ouvre un écran de réglages, avec des solutions de repli si Samsung refuse le premier. */
    fun open(ctx: Context, vararg intents: Intent) {
        for (i in intents) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(i) }.isSuccess) return
        }
        runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openAppSettings(ctx: Context, pkg: String) = open(
        ctx, appDetailsIntent(pkg), Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
    )

    @Suppress("DEPRECATION")
    fun uninstallIntent(pkg: String) =
        Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:$pkg"))
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)

    fun isInstalled(ctx: Context, pkg: String) =
        runCatching { ctx.packageManager.getApplicationInfo(pkg, 0); true }.getOrDefault(false)

    /** Vider le cache de TOUTES les applis (Android 11+, nécessite l'accès à tous les fichiers). */
    fun clearAllCacheIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= 30) Intent(StorageManager.ACTION_CLEAR_APP_CACHE) else null

    /** Archivage Android 15+ : l'appli est retirée mais ses données et ton compte sont gardés. */
    fun canArchive() = Build.VERSION.SDK_INT >= 35

    fun requestArchive(ctx: Context, pkg: String) {
        if (Build.VERSION.SDK_INT < 35) return
        val pi = PendingIntent.getBroadcast(
            ctx, pkg.hashCode(),
            Intent(ctx, ArchiveReceiver::class.java).putExtra("pkg", pkg),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        runCatching { ctx.packageManager.packageInstaller.requestArchive(pkg, pi.intentSender) }
            .onFailure { ctx.toast("Archivage impossible pour cette appli") }
    }

    // ---------- Fichiers cachés / inutiles ----------

    private val thumbDirs = setOf(".thumbnails", ".thumbnail", ".thumbcache", ".thumbs")
    private val trashDirs = setOf(".trash", ".trashes", ".recycle", ".recyclebin", ".deleted")
    private val junkExt = setOf("tmp", "temp", "log", "dmp", "crash", "part", "crdownload", "partial")
    private val junkNames = setOf(".ds_store", "thumbs.db", "desktop.ini")
    private val apkExt = setOf("apk", "apks", "xapk", "apkm")
    private const val BIG = 100L * 1024 * 1024
    private const val DUP_MIN = 1L * 1024 * 1024

    /** Répartition par type de fichier de la dernière analyse. */
    @Volatile var lastBreakdown: Map<String, Long> = emptyMap()

    private fun typeOf(ext: String) = when (ext) {
        "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "dng", "raw", "bmp" -> "Photos"
        "mp4", "mkv", "mov", "3gp", "webm", "avi" -> "Vidéos"
        "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr" -> "Audio"
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "odt", "csv", "epub" -> "Documents"
        "zip", "rar", "7z", "tar", "gz", "apk", "apks", "xapk" -> "Archives"
        else -> "Autres"
    }

    fun dirSize(f: File): Long {
        var sum = 0L
        val stack = ArrayDeque<File>().apply { add(f) }
        while (stack.isNotEmpty()) {
            val d = stack.removeLast()
            d.listFiles()?.forEach { c -> if (c.isDirectory) stack.add(c) else sum += c.length() }
        }
        return sum
    }

    fun scan(onProgress: (String) -> Unit): List<Category> {
        val root = Environment.getExternalStorageDirectory()
        val download = File(root, Environment.DIRECTORY_DOWNLOADS).absolutePath
        val now = System.currentTimeMillis()
        val thumbs = ArrayList<FileItem>(); val trash = ArrayList<FileItem>()
        val junk = ArrayList<FileItem>(); val apks = ArrayList<FileItem>()
        val empty = ArrayList<FileItem>(); val hidden = ArrayList<FileItem>()
        val big = ArrayList<FileItem>(); val oldDl = ArrayList<FileItem>()
        val dupCandidates = ArrayList<File>()
        val sent = ArrayList<FileItem>()
        val types = linkedMapOf("Photos" to 0L, "Vidéos" to 0L, "Audio" to 0L, "Documents" to 0L, "Archives" to 0L, "Autres" to 0L)

        val skip = setOf(File(root, "Android/data").absolutePath, File(root, "Android/obb").absolutePath)
        val stack = ArrayDeque<Pair<File, Int>>().apply { add(root to 0) }
        var n = 0
        while (stack.isNotEmpty()) {
            val (dir, depth) = stack.removeLast()
            if (dir.absolutePath in skip || depth > 14) continue
            val children = dir.listFiles() ?: continue
            if (++n % 200 == 0) onProgress(dir.absolutePath.removePrefix(root.absolutePath).ifEmpty { "/" })
            if (children.isEmpty() && depth > 0) {
                empty += FileItem(dir.absolutePath, 0, true, dir.lastModified()); continue
            }
            for (c in children) {
                val name = c.name.lowercase()
                if (c.isDirectory) {
                    when {
                        name in thumbDirs -> thumbs += FileItem(c.absolutePath, dirSize(c), true, c.lastModified())
                        name in trashDirs || name.startsWith(".trash-") ->
                            trash += FileItem(c.absolutePath, dirSize(c), true, c.lastModified())
                        name.startsWith(".") && depth <= 2 -> {
                            val s = dirSize(c)
                            if (s >= 1024 * 1024) hidden += FileItem(c.absolutePath, s, true, c.lastModified())
                        }
                        else -> stack.add(c to depth + 1)
                    }
                } else {
                    val ext = name.substringAfterLast('.', "")
                    val item = FileItem(c.absolutePath, c.length(), false, c.lastModified())
                    val t = typeOf(ext); types[t] = (types[t] ?: 0L) + item.size
                    val lp = c.absolutePath.lowercase()
                    when {
                        (lp.contains("/whatsapp/media/") || lp.contains("/telegram/")) && (lp.contains("/sent/") || lp.contains("/telegram/")) -> sent += item
                        name.startsWith(".trashed-") || name.startsWith(".pending-") -> trash += item
                        ext in junkExt || name in junkNames || (item.size == 0L && !name.startsWith(".nomedia")) -> {
                            if (name != ".nomedia") junk += item
                        }
                        ext in apkExt -> apks += item
                        item.size >= BIG -> big += item
                        c.parent == download && now - item.modified > TimeUnit.DAYS.toMillis(90) -> oldDl += item
                        else -> {}
                    }
                    if (item.size >= DUP_MIN && ext !in apkExt) dupCandidates += c
                }
            }
        }

        lastBreakdown = types.filterValues { it > 0 }
        onProgress("Recherche des doublons…")
        val dups = findDuplicates(dupCandidates)

        return listOf(
            Category("thumbs", "Miniatures cachées", "Aperçus d'images (.thumbnails) recréés automatiquement par la Galerie. Sans risque.", true, thumbs),
            Category("trash", "Corbeilles cachées", "Fichiers déjà supprimés qui traînent encore (.trashed, .Trash…). Suppression définitive.", true, trash),
            Category("junk", "Fichiers temporaires & journaux", "Fichiers .tmp, .log, téléchargements interrompus, fichiers vides.", true, junk),
            Category("apks", "Fichiers d'installation (APK)", "Installateurs d'applis déjà téléchargés : inutiles une fois l'appli installée.", true, apks),
            Category("empty", "Dossiers vides", "Dossiers qui ne contiennent plus rien.", true, empty),
            Category("dups", "Doublons", "Copies identiques d'un même fichier. L'original (le plus ancien) est toujours gardé.", false, dups),
            Category("sent", "Médias envoyés (WhatsApp, Telegram)", "Copies des photos/vidéos que TU as envoyées (dossiers Sent) et fichiers Telegram mis en cache. Les originaux restent dans ta galerie.", false, sent),
            Category("olddl", "Vieux téléchargements", "Fichiers du dossier Download non modifiés depuis plus de 90 jours.", false, oldDl),
            Category("big", "Gros fichiers (> 100 Mo)", "Vidéos, archives… vérifie avant de supprimer.", false, big),
            Category("hidden", "Autres dossiers cachés", "Dossiers cachés créés par des applis. Peut contenir des réglages : à supprimer seulement si tu sais ce que c'est.", false, hidden),
        ).filter { it.items.isNotEmpty() }.map { it.copy(items = it.items.sortedByDescending { f -> f.size }) }
    }

    private fun findDuplicates(files: List<File>): List<FileItem> {
        val out = ArrayList<FileItem>()
        files.groupBy { it.length() }.values.filter { it.size > 1 }.forEach { sameSize ->
            sameSize.groupBy { hash(it) }.forEach { (h, group) ->
                if (h == null || group.size < 2) return@forEach
                group.sortedBy { it.lastModified() }.drop(1).forEach {
                    out += FileItem(it.absolutePath, it.length(), false, it.lastModified())
                }
            }
        }
        return out
    }

    private fun hash(f: File): String? = runCatching {
        val md = MessageDigest.getInstance("MD5")
        val buf = ByteArray(64 * 1024)
        f.inputStream().use { ins -> while (true) { val r = ins.read(buf); if (r < 0) break; md.update(buf, 0, r) } }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Supprime les éléments ; renvoie (octets libérés, nombre supprimé). */
    fun delete(ctx: Context, items: List<FileItem>): Pair<Long, Int> {
        var freed = 0L; var count = 0
        val paths = ArrayList<String>()
        items.forEach { item ->
            val f = File(item.path)
            val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
            if (ok || !f.exists()) { freed += item.size; count++; paths += item.path }
        }
        if (paths.isNotEmpty()) runCatching { MediaScannerConnection.scanFile(ctx, paths.toTypedArray(), null, null) }
        return freed to count
    }
}

/** Reçoit le résultat d'une demande d'archivage. */
class ArchiveReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { ctx.startActivity(it) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> ctx.toast("Appli archivée : données et compte conservés ✅")
            else -> ctx.toast("Archivage refusé : ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "erreur"}")
        }
    }
}
