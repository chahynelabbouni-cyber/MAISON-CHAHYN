package com.maisonchahyn.pc

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.abs
import kotlin.math.roundToInt

private interface Pointer {
    fun tap(at: Offset)
    fun long(at: Offset)
    fun twoTap(at: Offset) = long(at)
    fun dragStart(at: Offset, afterTap: Boolean)
    fun drag(at: Offset, by: Offset)
    fun dragEnd()
    fun two(center: Offset, by: Offset, z: Float)
}

/** Un doigt : toucher, appui long, glisser. Deux doigts : défiler, zoomer ou clic droit. */
private fun Modifier.pointer(key: Any?, haptic: () -> Unit, p: Pointer) = pointerInput(key) {
    var lastTap = 0L
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val afterTap = down.uptimeMillis - lastTap < 280
        val slop = viewConfiguration.touchSlop
        val holdMs = 450L
        var total = Offset.Zero
        var dragging = false
        var long = false
        var two = false
        var twoMoved = 0f
        var last = down.position
        var now = down.uptimeMillis
        try {
            while (true) {
                val waiting = !dragging && !long && !two
                val left = holdMs - (now - down.uptimeMillis)
                val ev = if (waiting) (if (left <= 0) null else withTimeoutOrNull(left) { awaitPointerEvent() }) else awaitPointerEvent()
                if (ev == null) {
                    long = true
                    haptic()
                    p.long(last)
                    continue
                }
                now = ev.changes.first().uptimeMillis
                val pressed = ev.changes.filter { it.pressed }
                if (pressed.size >= 2 && !dragging && !long) {
                    two = true
                    val pan = ev.calculatePan()
                    val zoom = ev.calculateZoom()
                    twoMoved += pan.getDistance() + abs(zoom - 1) * 300
                    if (twoMoved > slop) p.two(ev.calculateCentroid(), pan, zoom)
                } else if (pressed.size == 1 && !two && !long) {
                    val c = pressed[0]
                    val by = c.positionChange()
                    total += by
                    last = c.position
                    if (!dragging && total.getDistance() > slop) {
                        dragging = true
                        p.dragStart(down.position, afterTap)
                    }
                    if (dragging && by != Offset.Zero) p.drag(c.position, by)
                }
                ev.changes.forEach { it.consume() }
                if (pressed.isEmpty()) break
            }
            if (two && twoMoved <= slop) p.twoTap(last)
            else if (!two && !dragging && !long) { p.tap(down.position); lastTap = now }
        } finally {
            if (dragging) p.dragEnd()
        }
    }
}

/** Transforme un glissement en crans de molette. */
private class Wheel {
    private var rest = Offset.Zero
    fun add(pan: Offset) {
        rest += pan * 1.6f
        val dx = rest.x.toInt()
        val dy = rest.y.toInt()
        if (abs(dy) >= 8 || abs(dx) >= 8) {
            Link.send("scroll", "dx" to -dx, "dy" to dy)
            rest -= Offset(dx.toFloat(), dy.toFloat())
        }
    }
}

private val qualities = listOf(Triple("Fluide", 1100, 45), Triple("Équilibré", 1600, 60), Triple("Net", 2560, 80))

@Composable
fun LiveScreen(full: Boolean, setFull: (Boolean) -> Unit) {
    var direct by remember { mutableStateOf(true) }
    var quality by remember { mutableIntStateOf(1) }
    var monitor by remember { mutableIntStateOf(0) }
    var keyboard by remember { mutableStateOf(false) }
    val activity = LocalContext.current as Activity
    val view = LocalView.current

    LaunchedEffect(quality, monitor) { qualities[quality].let { Link.watch(monitor, it.second, it.third) } }
    DisposableEffect(Unit) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            Link.unwatch()
        }
    }
    DisposableEffect(full) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        if (full) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    BackHandler(full) { setFull(false) }

    if (full) {
        Column(Modifier.fillMaxSize().background(Color.Black).imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Mirror(direct, monitor, Modifier.fillMaxSize())
                Row(Modifier.align(Alignment.TopEnd).padding(10.dp), Arrangement.spacedBy(8.dp)) {
                    Round(if (direct) Icons.Rounded.TouchApp else Icons.Rounded.Mouse, "Mode tactile ou souris") { direct = !direct }
                    Round(Icons.Rounded.Keyboard, "Clavier", keyboard) { keyboard = !keyboard }
                    Round(Icons.Rounded.CloseFullscreen, "Quitter le plein écran") { setFull(false) }
                }
            }
            if (keyboard) Keyboard(true)
        }
        return
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(horizontal = 16.dp)) {
        Title("Écran") {
            if (Link.live && Link.frame != null) T(if (Link.fps > 0) "● En direct · ${Link.fps} i/s" else "● En direct", 14, Red, FontWeight.SemiBold)
        }
        val ratio = Link.screenW.toFloat() / Link.screenH
        Box(Modifier.fillMaxWidth().weight(1f, false).aspectRatio(ratio.coerceIn(.6f, 3f)).clip(RoundedCornerShape(18.dp)).background(Color.Black)) {
            Mirror(direct, monitor, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action("Plein écran", Icons.Rounded.Fullscreen, Modifier.weight(1f)) { setFull(true) }
            Action("Clavier", Icons.Rounded.Keyboard, Modifier.weight(1f), keyboard) { keyboard = !keyboard }
            if (Link.monitors > 1) Action("Écran ${monitor + 1}/${Link.monitors}", Icons.Rounded.Monitor, Modifier.weight(1f)) { monitor = (monitor + 1) % Link.monitors }
        }
        if (keyboard) { Spacer(Modifier.height(10.dp)); Keyboard(true) }
        else {
            Spacer(Modifier.height(12.dp))
            Segments(listOf("Tactile", "Souris"), if (direct) 0 else 1) { direct = it == 0 }
            Spacer(Modifier.height(10.dp))
            Segments(qualities.map { it.first }, quality) { quality = it }
            Footer(if (direct) "Touche pour cliquer là où tu poses le doigt. Appui long : clic droit. Deux doigts : défiler, ou pincer pour zoomer."
            else "Glisse n'importe où pour déplacer la souris. Touche pour cliquer, appui long pour le clic droit.")
        }
        Spacer(Modifier.navigationBarsPadding().height(if (keyboard) 12.dp else TabSpace))
    }
}

@Composable
private fun Round(icon: ImageVector, name: String, on: Boolean = false, click: () -> Unit) = Box(
    Modifier.size(46.dp).clip(CircleShape).background(if (on) Blue else Color(0xB3303034)).clickable(onClick = click), Alignment.Center,
) { Icon(icon, name, tint = Color.White) }

@Composable
fun Action(name: String, icon: ImageVector, modifier: Modifier = Modifier, on: Boolean = false, click: () -> Unit) = Press(click, modifier) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (on) Blue else pal.card).padding(vertical = 11.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = if (on) Color.White else Blue)
        T(name, 13, if (on) Color.White else pal.text, FontWeight.Medium, Modifier.padding(top = 3.dp), lines = 1)
    }
}

/** L'écran du PC : zoom, déplacement et contrôle. */
@Composable
private fun Mirror(direct: Boolean, monitor: Int, modifier: Modifier) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) } // décalage du centre, en pixels
    val haptic = LocalHapticFeedback.current

    fun fitted(): Size {
        val w = Link.screenW.toFloat()
        val h = Link.screenH.toFloat()
        val s = minOf(box.width / w, box.height / h)
        return Size(w * s, h * s)
    }
    fun rect(): Pair<Offset, Size> {
        val f = fitted()
        val s = Size(f.width * zoom, f.height * zoom)
        return Offset((box.width - s.width) / 2 + pan.x, (box.height - s.height) / 2 + pan.y) to s
    }
    fun clamp(p: Offset): Offset {
        val f = fitted()
        val mx = maxOf(0f, (f.width * zoom - box.width) / 2)
        val my = maxOf(0f, (f.height * zoom - box.height) / 2)
        return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
    }
    LaunchedEffect(box) { pan = clamp(pan) }

    val handler = remember(direct, monitor) {
        object : Pointer {
            val wheel = Wheel()
            var tapAt: Offset? = null
            var tapTime = 0L
            var held = false

            fun place(at: Offset): Boolean {
                val (o, s) = rect()
                if (s.width <= 0) return false
                val x = (at.x - o.x) / s.width
                val y = (at.y - o.y) / s.height
                if (x !in 0f..1f || y !in 0f..1f) return false
                Link.send("pos", "x" to x.toDouble(), "y" to y.toDouble(), "mon" to monitor)
                return true
            }

            override fun tap(at: Offset) {
                val now = System.currentTimeMillis()
                val again = tapAt?.takeIf { now - tapTime < 400 && (it - at).getDistance() < 70 }
                if (!direct || again != null || place(at)) Link.send("btn", "b" to "left", "a" to "click")
                tapAt = again ?: at
                tapTime = now
            }
            override fun long(at: Offset) { if (!direct || place(at)) Link.send("btn", "b" to "right", "a" to "click") }
            override fun dragStart(at: Offset, afterTap: Boolean) {
                if (if (direct) place(at) else afterTap) { held = true; Link.send("btn", "b" to "left", "a" to "down") }
            }
            override fun drag(at: Offset, by: Offset) {
                if (direct) { if (held) place(at) } else {
                    val (_, s) = rect()
                    val k = Link.screenW / s.width.coerceAtLeast(1f)
                    Link.send("move", "dx" to (by.x * k).toDouble(), "dy" to (by.y * k).toDouble())
                }
            }
            override fun dragEnd() { if (held) { held = false; Link.send("btn", "b" to "left", "a" to "up") } }
            override fun two(center: Offset, by: Offset, z: Float) {
                if (zoom <= 1.01f && abs(z - 1) < .012f) { wheel.add(by); return } // pas de zoom : défilement
                val next = (zoom * z).coerceIn(1f, 6f)
                val c = center - Offset(box.width / 2f, box.height / 2f)
                val moved = c - (c - pan) * (next / zoom) + by
                zoom = next
                pan = clamp(moved)
            }
        }
    }
    Box(modifier.clipToBounds().onSizeChanged { box = it }.pointer(handler, { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }, handler), Alignment.Center) {
        val image = Link.frame
        if (image != null) Canvas(Modifier.fillMaxSize()) {
            val (o, s) = rect()
            drawImage(image, dstOffset = IntOffset(o.x.roundToInt(), o.y.roundToInt()), dstSize = IntSize(s.width.roundToInt(), s.height.roundToInt()), filterQuality = FilterQuality.Medium)
            Link.cursor?.let { c ->
                val x = o.x + c.x * s.width
                val y = o.y + c.y * s.height
                val u = 1.dp.toPx()
                val arrow = Path().apply {
                    moveTo(x, y); lineTo(x, y + 17 * u); lineTo(x + 4 * u, y + 13 * u); lineTo(x + 7 * u, y + 19 * u)
                    lineTo(x + 9.5f * u, y + 18 * u); lineTo(x + 6.7f * u, y + 12 * u); lineTo(x + 12 * u, y + 12 * u); close()
                }
                drawPath(arrow, Color.White)
                drawPath(arrow, Color.Black, style = Stroke(1.3f * u))
            }
        }
        else if (Link.blocked) T("La session du PC est verrouillée ou Windows affiche un écran protégé.\nDéverrouille-le sur le PC.", 15, Color.White, align = TextAlign.Center, modifier = Modifier.padding(24.dp))
        else CircularProgressIndicator(color = Color.White)
    }
}

/** Clavier du téléphone + touches spéciales du PC. */
@Composable
fun Keyboard(autoFocus: Boolean) {
    val mark = "\u200B"
    var field by remember { mutableStateOf(TextFieldValue(mark, TextRange(1))) }
    var mods by remember { mutableStateOf(setOf<String>()) }
    val focus = remember { FocusRequester() }
    val ime = LocalSoftwareKeyboardController.current

    fun key(k: String) { Link.send("keys", "k" to mods.toList() + k); mods = emptySet() }
    fun reset() { field = TextFieldValue(mark, TextRange(1)) }
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus(); ime?.show() }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
            listOf("ctrl" to "Ctrl", "alt" to "Alt", "shift" to "Maj", "win" to "⊞").forEach { (k, n) ->
                Key(n, k in mods) { mods = if (k in mods) mods - k else mods + k }
            }
            listOf("esc" to "Échap", "tab" to "Tab", "left" to "←", "up" to "↑", "down" to "↓", "right" to "→", "delete" to "Suppr", "enter" to "Entrée",
                "home" to "Début", "end" to "Fin", "pageup" to "Page ↑", "pagedown" to "Page ↓").forEach { (k, n) -> Key(n) { key(k) } }
            (1..12).forEach { n -> Key("F$n") { key("f$n") } }
        }
        BasicTextField(
            field,
            { new ->
                val a = field.text
                val b = new.text
                if (!b.startsWith(mark)) { // la marque a été effacée : retour arrière sur champ vide
                    Link.send("keys", "k" to listOf("back"))
                    reset()
                } else {
                    val same = a.commonPrefixWith(b).length
                    val removed = a.length - same
                    val added = b.substring(same)
                    repeat(a.substring(a.length - removed).codePointCount(0, removed)) { Link.send("keys", "k" to listOf("back")) }
                    if (mods.isNotEmpty() && added.length == 1) { key(added.lowercase()); reset() }
                    else {
                        if (added.isNotEmpty()) Link.send("text", "s" to added)
                        field = new
                    }
                }
            },
            Modifier.fillMaxWidth().height(1.dp).alpha(0f).focusRequester(focus),
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { key("enter"); reset() }),
        )
        if (!WindowInsetsImeVisible()) Press({ focus.requestFocus(); ime?.show() }, Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.card).padding(14.dp), Arrangement.Center, Alignment.CenterVertically) {
                Icon(Icons.Rounded.Keyboard, null, tint = Blue); T("  Écrire sur le PC", 16, Blue, FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun WindowInsetsImeVisible() = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0

@Composable
private fun Key(name: String, on: Boolean = false, click: () -> Unit) = Press(click) {
    Box(Modifier.clip(RoundedCornerShape(11.dp)).background(if (on) Blue else pal.card).widthIn(min = 46.dp).height(44.dp).padding(horizontal = 12.dp), Alignment.Center) {
        T(name, 15, if (on) Color.White else pal.text, FontWeight.Medium, lines = 1)
    }
}

@Composable
fun ControlScreen() {
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val handler = remember {
        object : Pointer {
            val wheel = Wheel()
            var held = false
            override fun tap(at: Offset) = Link.send("btn", "b" to "left", "a" to "click")
            override fun long(at: Offset) = Link.send("btn", "b" to "right", "a" to "click")
            override fun dragStart(at: Offset, afterTap: Boolean) { if (afterTap) { held = true; Link.send("btn", "b" to "left", "a" to "down") } }
            override fun drag(at: Offset, by: Offset) {
                val k = .8f + (by.getDistance() / 22f).coerceAtMost(1.8f) // accélération : précis lentement, rapide vite
                Link.send("move", "dx" to (by.x * k).toDouble(), "dy" to (by.y * k).toDouble())
            }
            override fun dragEnd() { if (held) { held = false; Link.send("btn", "b" to "left", "a" to "up") } }
            override fun two(center: Offset, by: Offset, z: Float) = wheel.add(by)
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(horizontal = 16.dp)) {
        Title("Contrôle") { T(if (Link.live) "Connecté" else "Connexion…", 14, if (Link.live) Green else Orange, FontWeight.SemiBold) }
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(26.dp)).background(pal.card)
            .pointer(Unit, { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }, handler), Alignment.Center) {
            T("Glisse pour bouger la souris\nTouche : clic · Appui long : clic droit\nDeux doigts : défiler\nTouche puis glisse : déplacer un objet", 14, pal.sub, align = TextAlign.Center)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun k(vararg n: String): () -> Unit = { Link.send("keys", "k" to n.toList()) }
            Mini(Icons.Rounded.SkipPrevious, "Piste précédente", Modifier.weight(1f), k("prev"))
            Mini(Icons.Rounded.PlayArrow, "Lecture ou pause", Modifier.weight(1f), k("play"))
            Mini(Icons.Rounded.SkipNext, "Piste suivante", Modifier.weight(1f), k("next"))
            Mini(Icons.Rounded.VolumeDown, "Baisser le son", Modifier.weight(1f), k("voldown"))
            Mini(Icons.Rounded.VolumeUp, "Monter le son", Modifier.weight(1f), k("volup"))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            listOf("Copier" to listOf("ctrl", "c"), "Coller" to listOf("ctrl", "v"), "Annuler" to listOf("ctrl", "z"), "Bureau" to listOf("win", "d"),
                "Changer d'appli" to listOf("alt", "tab"), "Vue des tâches" to listOf("win", "tab"), "Fermer" to listOf("alt", "f4"),
                "Gestionnaire" to listOf("ctrl", "shift", "esc")).forEach { (n, ks) -> Key(n) { Link.send("keys", "k" to ks) } }
            Key("Envoyer mon texte copié") { sendToPc(context) }
            Key("Récupérer celui du PC") { copyFromPc(context) }
        }
        Spacer(Modifier.height(4.dp))
        Keyboard(false)
        Spacer(if (WindowInsetsImeVisible()) Modifier.height(8.dp) else Modifier.navigationBarsPadding().height(TabSpace))
    }
}

@Composable
private fun Mini(icon: ImageVector, name: String, modifier: Modifier, click: () -> Unit) = Press(click, modifier) {
    Box(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp)).background(pal.card), Alignment.Center) { Icon(icon, name, tint = pal.text) }
}
