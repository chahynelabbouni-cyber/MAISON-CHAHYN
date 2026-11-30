package com.turbos26.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF0B0F1A)
private val Card = Color(0xFF151B2C)
private val Line = Color(0xFF263049)
private val Orange = Color(0xFFFFB020)
private val Blue = Color(0xFF5AA9FF)
private val Green = Color(0xFF2FD48A)
private val Dim = Color(0xFF9AA4BD)

class MainActivity : ComponentActivity() {
    val resumeTick = mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App(this) }
    }
    override fun onResume() { super.onResume(); resumeTick.intValue++ }
}

// ---------- Ouverture des écrans ----------

private fun Context.toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

private fun start(ctx: Context, vararg intents: Intent): Boolean {
    for (i in intents) {
        try { ctx.startActivity(i); return true } catch (_: Exception) {}
    }
    return false
}

private fun act(a: String) = Intent(a)
private fun sam(cls: String) = Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$$cls"))
private fun go(ctx: Context, vararg i: Intent) { if (!start(ctx, *i, Intent(Settings.ACTION_SETTINGS))) ctx.toast("Écran introuvable") }

private fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

private fun store(ctx: Context, pkg: String) {
    start(ctx,
        Intent(Intent.ACTION_VIEW, Uri.parse("samsungapps://ProductDetail/$pkg")),
        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://galaxystore.samsung.com/detail/$pkg")))
}

private fun app(ctx: Context, pkg: String, vararg fallback: Intent) {
    val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
    if (i != null && start(ctx, i)) return
    if (fallback.isNotEmpty() && start(ctx, *fallback)) return
    ctx.toast("Pas installée : je t'ouvre la boutique"); store(ctx, pkg)
}

private const val GOOD_LOCK = "com.samsung.android.goodlock"
private fun goodLock(ctx: Context, pkg: String, name: String) {
    val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
    if (i != null && start(ctx, i)) return
    if (installed(ctx, GOOD_LOCK)) {
        ctx.packageManager.getLaunchIntentForPackage(GOOD_LOCK)?.let { start(ctx, it) }
        ctx.toast("Dans Good Lock, installe/ouvre « $name »")
    } else { ctx.toast("Installe d'abord Good Lock (gratuit, Samsung)"); store(ctx, GOOD_LOCK) }
}

// ---------- Les réglages ----------

private class Reglage(val id: String, val titre: String, val quoi: String, val pourquoi: String, val open: (Context) -> Unit)

private val sections: List<Pair<String, List<Reglage>>> = listOf(
    "📱 Écran" to listOf(
        Reglage("res", "Résolution maximale", "Mets « QHD+ »", "D'usine l'écran est en FHD+ : c'est le gros bridage.") { go(it, sam("ScreenResolutionActivity"), act(Settings.ACTION_DISPLAY_SETTINGS)) },
        Reglage("hz", "120 Hz", "Fluidité des mouvements › « Adaptatif »", "Défilement 2x plus fluide.") { go(it, sam("HighRefreshRateActivity"), act(Settings.ACTION_DISPLAY_SETTINGS)) },
        Reglage("col", "Couleurs", "Mode d'écran › « Intense »", "Couleurs plus éclatantes.") { go(it, sam("ScreenModeActivity"), act(Settings.ACTION_DISPLAY_SETTINGS)) },
    ),
    "📸 Photo & vidéo" to listOf(
        Reglage("cam", "Réglages caméra", "Roue ⚙️ en haut › Options vidéo avancées : HEVC + HDR10+ ; Options de format : RAW + JPEG", "Ouvre la caméra, touche la roue ⚙️.") { go(it, act(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) },
        Reglage("vid", "Vidéo 4K 60", "En haut de l'écran vidéo : « FHD » › « UHD 60 »", "La caméra filme en 1080p par défaut.") { go(it, act(MediaStore.INTENT_ACTION_VIDEO_CAMERA)) },
        Reglage("raw", "Expert RAW", "Installe-la (gratuite, Samsung)", "Photos pro, astrophoto, multi-expositions.") { app(it, "com.samsung.android.app.galaxyraw") },
        Reglage("ca", "Camera Assistant (caché)", "« Qualité d'image » = Qualité, « Adoucissement » = Off, « Obturateur rapide » = On", "Le meilleur réglage caché de la caméra Samsung.") { goodLock(it, "com.samsung.android.app.cameraassistant", "Camera Assistant") },
    ),
    "🔊 Audio" to listOf(
        Reglage("rec", "Enregistreur vocal", "⋮ › Paramètres › Qualité d'enregistrement › « Élevée »", "Par défaut l'audio est compressé : c'est pour ça que ça sonne mal.") { app(it, "com.sec.android.app.voicenote") },
        Reglage("dol", "Dolby Atmos + égaliseur", "Qualité et effets sonores : Dolby Atmos ON, Adapt Sound, UHQ upscaler", "Son plus large, adapté à ton audition.") { go(it, sam("SoundEffectsActivity"), sam("SoundQualityAndEffectsActivity"), act(Settings.ACTION_SOUND_SETTINGS)) },
        Reglage("sa", "Sound Assistant (caché)", "Active « Volume par appli », « Pas de volume » = 1", "Volume séparé par appli, 150 paliers au lieu de 15.") { goodLock(it, "com.samsung.android.soundassistant", "Sound Assistant") },
        Reglage("amp", "Amplificateur de son", "Amélioration de l'audition › Amplificateur", "Voix plus claires dans les écouteurs.") { go(it, act(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        Reglage("bt", "Bluetooth haute qualité", "Codec audio Bluetooth › « LDAC » ou « SSC », qualité « Optimisée pour l'audio »", "Pour Galaxy Buds et casques compatibles (options de développement).") { go(it, act(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), act(Settings.ACTION_DEVICE_INFO_SETTINGS)) },
    ),
    "🤖 Galaxy AI" to listOf(
        Reglage("ai", "Toutes les fonctions IA", "Active tout : Assistant d'écriture, Interprète, Assistant photo, Transcription", "Certaines sont coupées à l'achat.") { go(it, act("com.samsung.android.settings.intelligence.GALAXY_AI_SETTINGS"), sam("GalaxyAiSettingsActivity"), sam("AdvancedFeaturesSettingsActivity")) },
        Reglage("side", "Gemini sur le bouton latéral", "Bouton latéral › Appui prolongé › « Gemini »", "Gemini Live en un appui.") { go(it, sam("SideKeySettingsActivity"), sam("AdvancedFeaturesSettingsActivity")) },
        Reglage("gem", "Gemini", "Active Gemini Live et les extensions Samsung", "L'assistant IA le plus puissant du téléphone.") { app(it, "com.google.android.apps.bard") },
    ),
    "⚡ Performance & batterie" to listOf(
        Reglage("perf", "Profil de performances", "Entretien de l'appareil › Profil de performances › « Standard »", "Le mode Léger bride le processeur.") { app(it, "com.samsung.android.lool", act("android.intent.action.POWER_USAGE_SUMMARY")) },
        Reglage("prot", "Protection de la batterie", "Protection › « Adaptative »", "« Max 80 % » te fait perdre 20 % d'autonomie.") { go(it, act("android.intent.action.POWER_USAGE_SUMMARY"), act(Settings.ACTION_BATTERY_SAVER_SETTINGS)) },
        Reglage("dev", "Débloquer les options cachées", "Touche 7 fois « Numéro de version »", "Débloque les options de développement.") { go(it, sam("SoftwareInfoSettingsActivity"), act(Settings.ACTION_DEVICE_INFO_SETTINGS)) },
        Reglage("anim", "Animations 0,5x", "Les 3 « Échelle d'animation » › 0,5x", "Le téléphone paraît 2x plus rapide.") { go(it, act(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), act(Settings.ACTION_DEVICE_INFO_SETTINGS)) },
    ),
    "🕵️ Trucs cachés" to listOf(
        Reglage("dns", "Bloquer les pubs partout", "DNS privé › nom d'hôte : dns.adguard-dns.com", "Enlève la plupart des pubs, sans appli.") { go(it, act(Settings.ACTION_WIRELESS_SETTINGS)) },
        Reglage("labs", "Multifenêtre partout", "Labs › « Multifenêtre pour toutes les applis »", "Écran partagé même dans les applis qui le refusent.") { go(it, sam("LabsSettingsActivity"), sam("AdvancedFeaturesSettingsActivity")) },
        Reglage("rout", "Modes et routines", "Crée un mode : luminosité max, Ne pas déranger, son fort", "Plusieurs réglages en un seul bouton, intégré à One UI.") { app(it, "com.samsung.android.app.routines", sam("ModesAndRoutinesActivity")) },
        Reglage("gl", "Good Lock", "Installe aussi One Hand Operation +, Nice Catch", "La boîte à outils cachée officielle de Samsung.") { app(it, GOOD_LOCK) },
        Reglage("sf", "Dossier sécurisé", "Active-le", "Coffre-fort chiffré pour photos et applis privées.") { app(it, "com.samsung.knox.securefolder", act(Settings.ACTION_SECURITY_SETTINGS)) },
    ),
)
private val all = sections.flatMap { it.second }

private fun hasSecure(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

private fun applyAuto(ctx: Context): Int {
    var n = 0
    val cr = ctx.contentResolver
    for (k in listOf(Settings.Global.WINDOW_ANIMATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE))
        try { if (Settings.Global.putFloat(cr, k, 0.5f)) n++ } catch (_: Throwable) {}
    try { if (Settings.Secure.putInt(cr, "refresh_rate_mode", 2)) n++ } catch (_: Throwable) {}
    try { if (Settings.System.putInt(cr, "display_battery_percentage", 1)) n++ } catch (_: Throwable) {}
    return n
}

// ---------- Interface ----------

@Composable
private fun App(act: MainActivity) {
    val ctx = act
    val tick = act.resumeTick.intValue
    val prefs = remember { ctx.getSharedPreferences("turbo", Context.MODE_PRIVATE) }
    var done by remember { mutableStateOf(prefs.getStringSet("done", emptySet())!!.toSet()) }
    val secure = remember(tick) { hasSecure(ctx) }

    fun mark(id: String, v: Boolean) {
        done = if (v) done + id else done - id
        prefs.edit().putStringSet("done", done).apply()
    }
    fun open(r: Reglage) { mark(r.id, true); ctx.toast("→ " + r.quoi); r.open(ctx) }
    val count = all.count { it.id in done }

    Column(
        Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState())
            .statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Turbo S26", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text("Chaque bouton t'emmène directement au bon réglage.", color = Dim, fontSize = 15.sp)

        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).border(1.dp, Line, RoundedCornerShape(24.dp)).padding(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("$count / ${all.size} réglages faits", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Line)) {
                    Box(Modifier.fillMaxWidth(count / all.size.toFloat()).fillMaxHeight().clip(CircleShape).background(Green))
                }
                Text("Appuie, fais ce qui est écrit, reviens avec le bouton retour, rappuie.", color = Dim, fontSize = 14.sp)
                BigButton("⚡  RÉGLAGE SUIVANT") {
                    if (secure && "anim" !in done) { val n = applyAuto(ctx); if (n > 0) { mark("anim", true); ctx.toast("$n réglages appliqués automatiquement") } }
                    val r = all.firstOrNull { it.id !in done }
                    if (r == null) ctx.toast("Tout est fait ✓") else open(r)
                }
                SmallButton("Tout recommencer") { done = emptySet(); prefs.edit().remove("done").apply() }
            }
        }

        sections.forEach { (titre, items) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).border(1.dp, Line, RoundedCornerShape(20.dp)).padding(14.dp)) {
                Text(titre, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                items.forEach { r -> Row(r, r.id in done, { open(r) }, { mark(r.id, r.id !in done) }) }
            }
        }

        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).border(1.dp, Line, RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("🤖 Mode automatique", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            if (secure) {
                Text("✅ Débloqué : animations 0,5x, 120 Hz, % batterie en un appui.", color = Dim, fontSize = 14.sp)
                BigButton("Appliquer automatiquement") { ctx.toast("${applyAuto(ctx)} réglages appliqués") }
            } else {
                Text("Optionnel. Pour que l'appli change elle-même certains réglages, lance une seule fois depuis un PC (débogage USB activé) :", color = Dim, fontSize = 14.sp)
                val cmd = "adb shell pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS"
                Text(cmd, color = Blue, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black).padding(10.dp))
                SmallButton("📋 Copier la commande") {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("adb", cmd))
                    ctx.toast("Copié")
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Row(r: Reglage, done: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpen).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.titre, color = if (done) Dim else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("→ " + r.quoi, color = Blue, fontSize = 13.sp, lineHeight = 17.sp)
            Text(r.pourquoi, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(if (done) Green else Color.Transparent)
                .border(2.dp, if (done) Green else Line, CircleShape).clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) { if (done) Text("✓", color = Bg, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun BigButton(t: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(28.dp)).background(Orange).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(t, color = Bg, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SmallButton(t: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp)).background(Line).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(t, color = Color.White, fontSize = 15.sp)
    }
}
