package com.maisonchahyn.app.ui.screens

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maisonchahyn.app.AppState
import com.maisonchahyn.app.system.SystemTools
import com.maisonchahyn.app.toast
import com.maisonchahyn.app.ui.BodyText
import com.maisonchahyn.app.ui.GlassCard
import com.maisonchahyn.app.ui.IosGreen
import com.maisonchahyn.app.ui.IosOrange
import com.maisonchahyn.app.ui.PrimaryButton
import com.maisonchahyn.app.ui.ScreenColumn
import com.maisonchahyn.app.ui.SecondaryButton
import com.maisonchahyn.app.ui.TextDim

/** Un réglage : ce qu'il faut mettre, pourquoi, et l'écran exact à ouvrir. */
private class Boost(
    val id: String,
    val titre: String,
    val quoi: String,
    val pourquoi: String,
    val ouvrir: (Context) -> Unit
)

private fun act(a: String) = Intent(a)
private fun cmp(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

/** Essaie chaque écran du plus précis au plus général, puis les Paramètres. */
private fun go(ctx: Context, vararg i: Intent) {
    if (!SystemTools.safeStart(ctx, *i, Intent(Settings.ACTION_SETTINGS))) ctx.toast("Écran introuvable")
}

private fun app(ctx: Context, pkg: String, vararg fallback: Intent) {
    if (!SystemTools.openApp(ctx, pkg)) {
        if (fallback.isEmpty() || !SystemTools.safeStart(ctx, *fallback)) SystemTools.openStore(ctx, pkg)
    }
}

private const val S = "com.android.settings"
private fun samsung(cls: String) = cmp(S, "com.android.settings.Settings\$$cls")

private val categories: List<Pair<String, List<Boost>>> = listOf(
    "📱 Écran" to listOf(
        Boost("res", "Résolution maximale", "Mets « QHD+ »", "D'usine l'écran est en FHD+ : c'est le principal bridage.") {
            go(it, samsung("ScreenResolutionActivity"), act(Settings.ACTION_DISPLAY_SETTINGS))
        },
        Boost("hz", "120 Hz", "Fluidité des mouvements › « Adaptatif »", "Défilement 2x plus fluide.") {
            go(it, samsung("HighRefreshRateActivity"), act(Settings.ACTION_DISPLAY_SETTINGS))
        },
        Boost("mode", "Couleurs", "Mode d'écran › « Intense »", "Couleurs plus éclatantes.") {
            go(it, samsung("ScreenModeActivity"), act(Settings.ACTION_DISPLAY_SETTINGS))
        },
    ),
    "📸 Photo & vidéo" to listOf(
        Boost("cam", "Appareil photo", "⚙️ › Options vidéo avancées : HEVC + HDR10+ ; Options de format : RAW", "Ouvre la caméra : touche la roue ⚙️ en haut à gauche.") {
            go(it, act(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        },
        Boost("vid", "Vidéo 4K 60 i/s", "En haut de l'écran vidéo : touche « FHD » › choisis « UHD 60 »", "La caméra filme en 1080p par défaut.") {
            go(it, act(MediaStore.INTENT_ACTION_VIDEO_CAMERA))
        },
        Boost("raw", "Expert RAW", "Installe-la (gratuite, Samsung)", "Photos pro : RAW, multi-expositions, astrophoto.") {
            app(it, "com.samsung.android.app.galaxyraw")
        },
        Boost("camass", "Camera Assistant (caché)", "Active : « Qualité d'image » = Qualité, « Adoucissement » = Désactivé, « Obturateur rapide »", "Le meilleur réglage caché de la caméra Samsung.") {
            SystemTools.openGoodLockModule(it, "com.samsung.android.app.cameraassistant", "Camera Assistant")
        },
    ),
    "🔊 Audio" to listOf(
        Boost("rec", "Enregistreur vocal", "⋮ › Paramètres › Qualité d'enregistrement › « Élevée »", "Par défaut l'audio est compressé : c'est pour ça que ça sonne mal.") {
            app(it, "com.sec.android.app.voicenote")
        },
        Boost("dolby", "Dolby Atmos + égaliseur", "Qualité et effets sonores : Dolby Atmos ON, Adapt Sound, UHQ upscaler", "Haut-parleurs plus larges, son adapté à ton audition.") {
            go(it, samsung("SoundEffectsActivity"), samsung("SoundQualityAndEffectsActivity"), act(Settings.ACTION_SOUND_SETTINGS))
        },
        Boost("sa", "Sound Assistant (caché)", "Active « Volume par appli » et « Pas de volume » = 1", "Volume séparé par appli, 150 paliers de volume au lieu de 15.") {
            SystemTools.openGoodLockModule(it, "com.samsung.android.soundassistant", "Sound Assistant")
        },
        Boost("amp", "Amplificateur de son", "Accessibilité › Amélioration de l'audition › Amplificateur", "Rend les voix plus claires dans les écouteurs.") {
            go(it, act(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        Boost("bt", "Bluetooth haute qualité", "Options de développement › Codec audio Bluetooth › « LDAC » ou « SSC », qualité : « Optimisée pour l'audio »", "Pour les Galaxy Buds et casques compatibles.") {
            go(it, act(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), act(Settings.ACTION_DEVICE_INFO_SETTINGS))
        },
    ),
    "🤖 Galaxy AI" to listOf(
        Boost("ai", "Toutes les fonctions IA", "Active tout : Assistant d'écriture, Interprète, Assistant photo, Transcription", "Certaines sont désactivées à l'achat.") {
            go(it, act("com.samsung.android.settings.intelligence.GALAXY_AI_SETTINGS"), samsung("GalaxyAiSettingsActivity"), samsung("AdvancedFeaturesSettingsActivity"))
        },
        Boost("side", "Gemini sur le bouton latéral", "Bouton latéral › Appui prolongé › « Gemini »", "Gemini Live en un appui, avec la caméra.") {
            go(it, samsung("SideKeySettingsActivity"), samsung("AdvancedFeaturesSettingsActivity"))
        },
        Boost("gem", "Ouvrir Gemini", "Active « Gemini Live » et les extensions Samsung", "L'assistant IA le plus puissant du téléphone.") {
            app(it, "com.google.android.apps.bard")
        },
    ),
    "⚡ Performance & batterie" to listOf(
        Boost("perf", "Profil de performances", "Entretien de l'appareil › Profil de performances › « Standard » (pas Léger)", "Le mode Léger bride le processeur.") {
            app(it, "com.samsung.android.lool", act("android.intent.action.POWER_USAGE_SUMMARY"))
        },
        Boost("prot", "Protection de la batterie", "Batterie › Protection › « Adaptative »", "« Maximum 80 % » te fait perdre 20 % d'autonomie.") {
            go(it, act("android.intent.action.POWER_USAGE_SUMMARY"), act(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        },
        Boost("dev", "Activer les options de développement", "Touche 7 fois « Numéro de version »", "Débloque les réglages cachés ci-dessous.") {
            go(it, samsung("SoftwareInfoSettingsActivity"), act(Settings.ACTION_DEVICE_INFO_SETTINGS))
        },
        Boost("anim", "Animations 0,5x", "Les 3 « Échelle d'animation » › 0,5x", "Le téléphone paraît 2x plus rapide (ou automatique avec le mode ADB).") {
            go(it, act(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), act(Settings.ACTION_DEVICE_INFO_SETTINGS))
        },
    ),
    "🕵️ Trucs cachés" to listOf(
        Boost("dns", "Bloquer les pubs partout", "DNS privé › nom d'hôte : dns.adguard-dns.com", "Supprime la plupart des pubs dans les applis et le navigateur, sans appli.") {
            go(it, act("android.settings.WIRELESS_SETTINGS"), act(Settings.ACTION_WIRELESS_SETTINGS))
        },
        Boost("labs", "Labs : multifenêtre partout", "Active « Multifenêtre pour toutes les applis »", "Écran partagé même dans les applis qui le refusent.") {
            go(it, samsung("LabsSettingsActivity"), samsung("AdvancedFeaturesSettingsActivity"))
        },
        Boost("routines", "Modes et routines", "Crée un mode « Création » : luminosité max, Ne pas déranger, son fort", "Le vrai « un bouton » d'One UI : plusieurs réglages d'un coup.") {
            app(it, "com.samsung.android.app.routines", samsung("ModesAndRoutinesActivity"))
        },
        Boost("gl", "Good Lock", "Installe aussi : One Hand Operation +, Nice Catch, Home Up", "La boîte à outils cachée officielle de Samsung.") {
            SystemTools.openAppOrStore(it, SystemTools.GOOD_LOCK)
        },
        Boost("secure", "Dossier sécurisé", "Active-le", "Coffre-fort chiffré pour photos et applis privées.") {
            app(it, "com.samsung.knox.securefolder", act(Settings.ACTION_SECURITY_SETTINGS))
        },
    ),
)

private val all = categories.flatMap { it.second }

@Composable
fun BoostScreen() {
    val ctx = LocalContext.current
    val tick = AppState.resumeTick.intValue
    val prefs = remember { ctx.getSharedPreferences("boost", Context.MODE_PRIVATE) }
    val done = remember { mutableStateOf(prefs.getStringSet("done", emptySet())!!.toSet()) }
    val hasSecure = remember(tick) { SystemTools.hasSecureSettings(ctx) }
    val clipboard = LocalClipboardManager.current

    fun setDone(id: String, v: Boolean) {
        done.value = if (v) done.value + id else done.value - id
        prefs.edit().putStringSet("done", done.value).apply()
    }
    fun openItem(b: Boost) { setDone(b.id, true); b.ouvrir(ctx) }
    fun next() {
        val b = all.firstOrNull { it.id !in done.value }
        if (b == null) ctx.toast("Tout est fait ✓") else { ctx.toast(b.quoi); openItem(b) }
    }
    fun applyAuto(): Int {
        var n = 0
        for (k in listOf(Settings.Global.WINDOW_ANIMATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE))
            if (SystemTools.putGlobalFloat(ctx, k, 0.5f)) n++
        try { if (Settings.Secure.putInt(ctx.contentResolver, "refresh_rate_mode", 2)) n++ } catch (_: Throwable) {}
        if (SystemTools.putSystemInt(ctx, "display_battery_percentage", 1)) n++
        if (n > 0) setDone("anim", true)
        return n
    }

    ScreenColumn("Débrider", "Chaque ligne t'emmène directement au bon réglage.") {
        GlassCard(title = "Mode turbo", icon = Icons.Rounded.Bolt, iconColor = IosOrange) {
            Text("${done.value.count { id -> all.any { it.id == id } }} / ${all.size} réglages faits", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            BodyText("Appuie, fais le réglage indiqué en bas de l'écran, reviens avec le bouton retour, puis rappuie.")
            PrimaryButton("⚡ Réglage suivant") {
                if (hasSecure && "anim" !in done.value) ctx.toast("${applyAuto()} réglages appliqués automatiquement")
                next()
            }
            SecondaryButton("Tout recommencer", Modifier.fillMaxWidth()) { done.value = emptySet(); prefs.edit().remove("done").apply() }
        }

        categories.forEach { (titre, items) ->
            GlassCard(title = titre) {
                items.forEach { b -> BoostRow(b, b.id in done.value, onOpen = { openItem(b) }, onToggle = { setDone(b.id, b.id !in done.value) }) }
            }
        }

        GlassCard(title = "Mode automatique (ADB)", icon = Icons.Rounded.Bolt, iconColor = IosGreen) {
            if (hasSecure) {
                BodyText("✅ Débloqué. Applique d'un coup : animations 0,5x, 120 Hz adaptatif, % de batterie.")
                PrimaryButton("Appliquer automatiquement") { ctx.toast("${applyAuto()} réglages appliqués") }
            } else {
                BodyText("Pour que l'appli change elle-même certains réglages, une seule fois depuis un PC (débogage USB activé) :")
                val cmd = "adb shell pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS"
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.35f)).padding(12.dp)) {
                    Text(cmd, color = Color(0xFF64D2FF), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                SecondaryButton("📋 Copier la commande", Modifier.fillMaxWidth()) {
                    clipboard.setText(AnnotatedString(cmd)); ctx.toast("Commande copiée")
                }
            }
        }
    }
}

@Composable
private fun BoostRow(b: Boost, done: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpen).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(b.titre, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("→ " + b.quoi, color = Color(0xFF64D2FF), fontSize = 13.sp, lineHeight = 17.sp)
            Text(b.pourquoi, color = TextDim, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
            tint = if (done) IosGreen else Color.White.copy(alpha = 0.4f),
            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onToggle)
        )
    }
}
