package com.maisonchahyn.pc

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject
import java.io.IOException
import kotlin.math.roundToInt

const val RELEASE = "https://github.com/chahynelabbouni-cyber/MAISON-CHAHYN/releases/tag/chahyn-pc"

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp), content = content,
)

@Composable
fun PairScreen(link: String?, consumed: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    val context = LocalContext.current

    fun go(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        Link.act {
            try { block() } catch (e: IOException) { error = e.message } finally { busy = false }
        }
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { go { Link.pairFromLink(it) } } }
    var asked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(link) { if (link != null) { asked = link; consumed() } }
    asked?.let { l ->
        Confirm("Associer ce PC ?", "Le téléphone va se connecter à « ${Uri.parse(l).getQueryParameter("n") ?: "PC"} ».", "Associer", false, { asked = null }) {
            go { Link.pairFromLink(l) }
        }
    }

    Page {
        Spacer(Modifier.height(36.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Badge(Icons.Rounded.Computer, Blue, 92.dp)
            Spacer(Modifier.height(20.dp))
            T("Associe ton PC", 32, weight = FontWeight.Bold)
            T("Ton téléphone devient la télécommande de ton ordinateur.", 16, pal.sub, modifier = Modifier.padding(top = 6.dp), align = TextAlign.Center)
        }
        Spacer(Modifier.height(28.dp))
        Group {
            Step(1, "Sur le PC, télécharge ChahynPC-Windows.exe et ouvre-le")
            Line(58.dp)
            Step(2, "Si Windows le demande, autorise l'accès au réseau privé")
            Line(58.dp)
            Step(3, "Scanne le QR code affiché sur l'écran du PC")
        }
        Spacer(Modifier.height(20.dp))
        error?.let {
            T(it, 15, Red, modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp), align = TextAlign.Center)
        }
        BigButton(if (busy) "Connexion…" else "Scanner le QR code", enabled = !busy) {
            scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Vise le QR code sur l'écran du PC").setBeepEnabled(false))
        }
        Spacer(Modifier.height(10.dp))
        BigButton("Envoyer le lien du programme PC", pal.card, Blue) {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, RELEASE), null))
        }
        TextButton({ manual = !manual }, Modifier.align(Alignment.CenterHorizontally)) { T("Taper le code à la main", 16, Blue) }
        if (manual) {
            Field(code, "Code affiché sur le PC", true) { code = it }
            Spacer(Modifier.height(10.dp))
            Field(ip, "Adresse du PC (vide = recherche automatique)", false) { ip = it }
            Spacer(Modifier.height(12.dp))
            BigButton("Associer", enabled = !busy && code.isNotBlank()) {
                go {
                    if (ip.isNotBlank()) Link.pair(code, listOf(ip.trim()), PORT, null)
                    else {
                        val found = Link.discover()
                        if (found.isEmpty()) throw PcException("Aucun PC trouvé sur ce Wi-Fi. Tape son adresse.")
                        if (found.size > 1) throw PcException("Plusieurs PC trouvés : ${found.joinToString { "${it.name} (${it.host})" }}. Tape l'adresse voulue.")
                        Link.pair(code, listOf(found[0].host), found[0].port, null)
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().imePadding().height(30.dp))
    }
}

@Composable
private fun Step(n: Int, text: String) = Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(30.dp).clip(CircleShape).background(Blue.copy(alpha = .15f)), Alignment.Center) { T("$n", 15, Blue, FontWeight.Bold) }
    T(text, 16, modifier = Modifier.padding(start = 14.dp))
}

@Composable
fun Field(value: String, hint: String, caps: Boolean, change: (String) -> Unit) = TextField(
    value, change, Modifier.fillMaxWidth(), placeholder = { T(hint, 16, pal.sub) }, singleLine = true,
    keyboardOptions = KeyboardOptions(capitalization = if (caps) KeyboardCapitalization.Characters else KeyboardCapitalization.None, autoCorrectEnabled = false),
    shape = RoundedCornerShape(16.dp),
    colors = TextFieldDefaults.colors(focusedContainerColor = pal.card, unfocusedContainerColor = pal.card,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))

private class Ask(val title: String, val text: String, val button: String, val go: () -> Unit)

fun power(action: String, delay: Int = 0, ok: String) = Link.act(ok) { Link.post("/api/power", "action" to action, "delay" to delay) }

@Composable
fun HomeScreen(openSettings: () -> Unit) {
    val s = Link.status
    val on = Link.online
    var ask by remember { mutableStateOf<Ask?>(null) }
    var timer by remember { mutableStateOf(false) }

    Page {
        Title(Link.pc?.name ?: "Mon PC") {
            IconButton(openSettings) { Icon(Icons.Rounded.Settings, "Réglages", tint = Blue) }
        }
        Row(Modifier.padding(start = 4.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (on) Green else if (Link.checked) Red else Orange))
            T(when {
                on && s?.optBoolean("locked") == true -> "Connecté · session verrouillée"
                on -> "Connecté · allumé depuis ${duration(s?.optLong("uptime") ?: 0)}"
                Link.checked -> "Injoignable"
                else -> "Connexion…"
            }, 15, pal.sub, modifier = Modifier.padding(start = 8.dp))
        }
        if (!on && Link.checked) {
            Group {
                Column(Modifier.padding(18.dp)) {
                    T("Ton PC ne répond pas", 19, weight = FontWeight.SemiBold)
                    T("Il est éteint, en veille, ou ton téléphone n'est pas sur le même réseau (Wi-Fi de la maison ou Tailscale).", 15, pal.sub, modifier = Modifier.padding(top = 5.dp, bottom = 14.dp))
                    BigButton("Réveiller le PC") { Link.wake() }
                    T("Le réveil marche depuis le même réseau, si « Wake-on-LAN » est activé sur le PC.", 13, pal.sub, modifier = Modifier.padding(top = 10.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        if (on && s != null) Gauges(s)

        Header("Alimentation")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PowerTile("Éteindre", Icons.Rounded.PowerSettingsNew, Red, Modifier.weight(1f)) {
                ask = Ask("Éteindre le PC ?", "Le PC s'éteint dans 15 secondes. Le travail non enregistré sera perdu.", "Éteindre") { power("shutdown", 15, "Extinction dans 15 secondes") }
            }
            PowerTile("Redémarrer", Icons.Rounded.RestartAlt, Orange, Modifier.weight(1f)) {
                ask = Ask("Redémarrer le PC ?", "Redémarrage dans 15 secondes. Le travail non enregistré sera perdu.", "Redémarrer") { power("restart", 15, "Redémarrage dans 15 secondes") }
            }
            PowerTile("Veille", Icons.Rounded.Bedtime, Indigo, Modifier.weight(1f)) {
                ask = Ask("Mettre en veille ?", "Le PC ne répondra plus tant qu'il n'est pas réveillé.", "Mettre en veille") { power("sleep", ok = "Mise en veille") }
            }
        }
        Spacer(Modifier.height(10.dp))
        Group {
            Row_("Verrouiller", Icons.Rounded.Lock, Gray, onClick = {
                ask = Ask("Verrouiller la session ?", "L'écran ne sera plus visible ni contrôlable à distance avant que tu déverrouilles sur le PC.", "Verrouiller") { power("lock", ok = "Session verrouillée") }
            })
            Line()
            Row_("Éteindre l'écran seulement", Icons.Rounded.DesktopAccessDisabled, Teal, onClick = { power("screen_off", ok = "Écran éteint") })
            Line()
            Row_("Programmer l'extinction", Icons.Rounded.Timer, Purple, chevron = true, onClick = { timer = true })
            Line()
            Row_("Annuler l'extinction prévue", Icons.Rounded.Cancel, Green, onClick = { power("cancel", ok = "Extinction annulée") })
            Line()
            Row_("Fermer la session", Icons.Rounded.Logout, Orange, onClick = {
                ask = Ask("Fermer la session Windows ?", "Toutes les applis se ferment et le contrôle à distance s'arrête jusqu'à la prochaine ouverture de session.", "Fermer la session") { power("logoff", ok = "Fermeture de la session") }
            })
        }
        if (on && s != null) Details(s)
        Spacer(Modifier.navigationBarsPadding().height(TabSpace))
    }
    ask?.let { a -> Confirm(a.title, a.text, a.button, true, { ask = null }, a.go) }
    if (timer) AlertDialog({ timer = false }, confirmButton = { TextButton({ timer = false }) { T("Annuler", 17, Blue) } },
        shape = RoundedCornerShape(26.dp), containerColor = if (pal.dark) pal.fill else pal.card,
        title = { T("Éteindre dans…", 20, weight = FontWeight.SemiBold) },
        text = {
            Column {
                listOf(15, 30, 60, 120, 180).forEach { m ->
                    val label = if (m < 60) "$m minutes" else "${m / 60} heure${if (m > 60) "s" else ""}"
                    TextButton({ timer = false; power("shutdown", m * 60, "Extinction dans $label") }, Modifier.fillMaxWidth()) { T(label, 18, Blue) }
                }
            }
        })
}

@Composable
private fun PowerTile(name: String, icon: ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) = Press(onClick, modifier) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(pal.card).padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(color), Alignment.Center) { Icon(icon, null, Modifier.size(26.dp), Color.White) }
        T(name, 14, weight = FontWeight.Medium, modifier = Modifier.padding(top = 9.dp), lines = 1)
    }
}

private fun load(v: Double) = if (v > .9) Red else if (v > .75) Orange else Green

@Composable
private fun Gauges(s: JSONObject) {
    val ram = s.getJSONObject("ram")
    val cpu = s.getDouble("cpu") / 100
    val mem = ram.getDouble("used") / ram.getDouble("total")
    val battery = s.optJSONObject("battery")
    Group {
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 8.dp), Arrangement.SpaceEvenly) {
            if (battery != null) {
                val p = battery.getInt("percent")
                val plugged = battery.getBoolean("plugged")
                Gauge(p / 100.0, if (p <= 20 && !plugged) Red else Green, "$p %", "Batterie",
                    if (plugged) "Sur secteur" else battery.optLong("left").takeIf { it > 0 }?.let { "Reste ${duration(it)}" } ?: "Sur batterie")
            }
            Gauge(cpu, load(cpu), "${(cpu * 100).roundToInt()} %", "Processeur", "${s.getInt("cores")} cœurs")
            Gauge(mem, load(mem), "${(mem * 100).roundToInt()} %", "Mémoire", "sur ${size(ram.getLong("total"))}")
        }
        if (battery == null) T("Ce PC n'a pas de batterie.", 13, pal.sub, modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp), align = TextAlign.Center)
    }
}

@Composable
private fun Details(s: JSONObject) {
    Header("Son et écran")
    Group {
        val vol = s.optJSONObject("volume")
        if (vol != null) {
            val mute = vol.getBoolean("mute")
            Level(if (mute) Icons.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, "Volume", vol.getInt("level")) { v ->
                Link.act { Link.post("/api/set", "volume" to v, "mute" to false); Link.refresh() }
            }
            Line()
            Row_("Couper le son", trailing = { Toggle(mute) { m -> Link.act { Link.post("/api/set", "mute" to m); Link.refresh() } } })
        } else Row_("Aucune sortie audio détectée")
        if (!s.isNull("brightness")) {
            Line()
            Level(Icons.Rounded.LightMode, "Luminosité", s.getInt("brightness")) { v ->
                Link.act { Link.post("/api/set", "brightness" to v); Link.refresh() }
            }
        }
    }
    Header("Stockage et réseau")
    Group {
        val disks = s.getJSONArray("disks")
        for (i in 0 until disks.length()) {
            val d = disks.getJSONObject(i)
            val used = d.getDouble("used") / d.getDouble("total").coerceAtLeast(1.0)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.padding(bottom = 8.dp)) {
                    T("Disque ${d.getString("name")}", 16, modifier = Modifier.weight(1f), lines = 1)
                    T("${size(d.getLong("total") - d.getLong("used"))} libres", 15, pal.sub)
                }
                Bar(used.toFloat(), if (used > .9) Red else Blue)
            }
            Line(16.dp)
        }
        val net = s.getJSONObject("net")
        Row_("Réseau", Icons.Rounded.Wifi, Blue, value = "↓ ${size(net.getLong("down"))}/s  ↑ ${size(net.getLong("up"))}/s")
        Line()
        Row_("Système", Icons.Rounded.Info, Gray, value = s.getString("os"))
    }
}

@Composable
private fun Gauge(v: Double, color: Color, text: String, label: String, sub: String) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Ring(v.toFloat(), color, 88.dp) { T(text, 19, weight = FontWeight.Bold) }
    T(label, 14, weight = FontWeight.SemiBold, modifier = Modifier.padding(top = 9.dp))
    T(sub, 12, pal.sub)
}

@Composable
private fun Level(icon: ImageVector, name: String, value: Int, set: (Int) -> Unit) {
    var local by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(value) { local = null }
    val v = local ?: value.toFloat()
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, name, tint = pal.sub)
        Slider(v, { local = it }, Modifier.weight(1f).padding(horizontal = 12.dp), valueRange = 0f..100f,
            onValueChangeFinished = { local?.let { set(it.roundToInt()) } },
            colors = SliderDefaults.colors(thumbColor = Blue, activeTrackColor = Blue, inactiveTrackColor = pal.fill))
        T("${v.roundToInt()} %", 15, pal.sub, modifier = Modifier.width(50.dp), align = TextAlign.End)
    }
}

@Composable
fun SettingsScreen(back: () -> Unit) {
    BackHandler(onBack = back)
    val context = LocalContext.current
    val s = Link.status
    var forget by remember { mutableStateOf(false) }
    Page {
        TextButton(back, contentPadding = PaddingValues(0.dp)) {
            Icon(Icons.Rounded.ArrowBackIosNew, null, Modifier.size(18.dp), Blue); T("Mon PC", 17, Blue)
        }
        Title("Réglages")
        Header("Sécurité")
        Group {
            Row_("Verrouiller l'appli", Icons.Rounded.Fingerprint, Green, "Empreinte ou code du téléphone à l'ouverture", trailing = {
                Toggle(Link.appLock) { on ->
                    val km = context.getSystemService(android.app.KeyguardManager::class.java)
                    if (on && !km.isDeviceSecure) Link.toast = "Active d'abord un verrouillage sur ton téléphone" else Link.updateLock(on)
                }
            })
        }
        Header("PC")
        Group {
            Row_("Garder le PC éveillé", Icons.Rounded.Coffee, Orange, "Empêche la veille automatique, pour rester joignable", trailing = {
                Toggle(s?.optBoolean("keep_awake") == true) { on -> Link.act { Link.post("/api/set", "keep_awake" to on); Link.refresh() } }
            })
        }
        Header("Second écran branché au PC")
        Group {
            listOf(Triple("clone", "Dupliquer", Icons.Rounded.ContentCopy), Triple("extend", "Étendre", Icons.Rounded.OpenInFull),
                Triple("internal", "Écran du PC seulement", Icons.Rounded.Laptop), Triple("external", "Second écran seulement", Icons.Rounded.Tv),
            ).forEachIndexed { i, (mode, name, icon) ->
                if (i > 0) Line()
                Row_(name, icon, Indigo, onClick = { Link.act(name) { Link.post("/api/set", "display" to mode) } })
            }
        }
        Footer("Pour une télé ou un moniteur relié au PC. Pour voir le PC sur ton téléphone, utilise l'onglet Écran.")
        Header("Hors de la maison")
        Group {
            Row_("Installer Tailscale", Icons.Rounded.Public, Blue, "Gratuit : relie ton téléphone et ton PC partout, même en 4G/5G", chevron = true, onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.tailscale.ipn")))
            })
        }
        Footer("Installe Tailscale sur le téléphone et sur le PC avec le même compte, puis ouvre une fois cette appli à la maison : elle retient l'adresse toute seule.")
        Header("Association")
        Group {
            Row_("Adresses connues", sub = Link.pc?.hosts?.joinToString())
            Line(16.dp)
            Row_("Oublier ce PC", titleColor = Red, onClick = { forget = true })
        }
        Spacer(Modifier.navigationBarsPadding().height(40.dp))
    }
    if (forget) Confirm("Oublier ce PC ?", "Il faudra scanner un nouveau QR code. Pense aussi à retirer ce téléphone dans Chahyn PC, sur l'ordinateur.", "Oublier", true, { forget = false }) { back(); Link.forget() }
}

fun copyFromPc(context: android.content.Context) = Link.act("Texte du PC copié sur le téléphone") {
    val text = Link.get("/api/clipboard").getString("text")
    if (text.isEmpty()) throw PcException("Le presse-papiers du PC ne contient pas de texte")
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PC", text))
}

fun sendToPc(context: android.content.Context) {
    val text = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
    if (text.isNullOrEmpty()) { Link.toast = "Rien à coller sur le téléphone"; return }
    Link.act("Texte envoyé : fais Ctrl+V sur le PC") { Link.post("/api/clipboard", "text" to text) }
}
