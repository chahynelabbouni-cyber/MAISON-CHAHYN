package com.maisonchahyn.pc

import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var unlocked by mutableStateOf(false)
    private var pendingLink by mutableStateOf<String?>(null)
    private var asking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Link.init(this)
        enableEdgeToEdge()
        pendingLink = intent?.dataString
        setContent {
            PcTheme {
                val dark = pal.dark
                LaunchedEffect(dark) { enableEdgeToEdge() } // barres système accordées au thème, même s'il change en cours de route
                val toast = Link.toast
                LaunchedEffect(toast) {
                    if (toast != null) {
                        Toast.makeText(this@MainActivity, toast, Toast.LENGTH_LONG).show()
                        Link.toast = null
                    }
                }
                Box(Modifier.fillMaxSize().background(pal.bg)) {
                    val locked = Link.appLock && !unlocked
                    var opened by remember { mutableStateOf(!locked) }
                    if (!locked) LaunchedEffect(Unit) { opened = true }
                    // Une fois ouverte, l'appli reste en place sous le verrou : un envoi de fichier en cours n'est pas perdu
                    if (opened) {
                        if (Link.pc == null) PairScreen(pendingLink) { pendingLink = null } else Shell()
                    }
                    if (locked) Locked(::unlock)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val link = intent.dataString ?: return
        if (Link.pc == null) pendingLink = link else Link.toast = "Un PC est déjà associé : oublie-le d'abord dans Réglages"
    }

    override fun onStart() {
        super.onStart()
        if (Link.appLock && !unlocked) unlock()
    }

    override fun onStop() {
        super.onStop()
        if (!asking) unlocked = false
    }

    private fun unlock() {
        if (asking) return
        asking = true
        BiometricPrompt.Builder(this).setTitle("Chahyn PC").setSubtitle("Déverrouille pour contrôler ton PC")
            .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL).build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { asking = false; unlocked = true }
                override fun onAuthenticationError(code: Int, message: CharSequence) { asking = false }
            })
    }
}

@Composable
private fun Locked(unlock: () -> Unit) = Column(
    Modifier.fillMaxSize().background(pal.bg).pointerInput(Unit) { detectTapGestures {} }.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Badge(Icons.Rounded.Lock, Blue, 84.dp)
    Spacer(Modifier.height(20.dp))
    T("Chahyn PC est verrouillé", 22, weight = FontWeight.Bold)
    Spacer(Modifier.height(28.dp))
    BigButton("Déverrouiller", onClick = unlock)
}

private val tabs = listOf(
    "Mon PC" to Icons.Rounded.Computer, "Écran" to Icons.Rounded.ScreenShare, "Contrôle" to Icons.Rounded.TouchApp,
    "Applis" to Icons.Rounded.Apps, "Fichiers" to Icons.Rounded.Folder,
)

@Composable
private fun Shell() {
    var tab by remember { mutableIntStateOf(0) }
    var settings by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current

    LaunchedEffect(Link.pc?.id) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                Link.refresh()
                delay(3000)
            }
        }
    }
    val live = !settings && (tab == 1 || tab == 2)
    LaunchedEffect(live) {
        if (live) owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try { Link.openLive(); awaitCancellation() } finally { Link.closeLive() }
        }
    }
    if (settings) {
        SettingsScreen { settings = false }
        return
    }
    Box(Modifier.fillMaxSize()) {
        when (tab) {
            0 -> HomeScreen { settings = true }
            1 -> LiveScreen(full) { full = it }
            2 -> ControlScreen()
            3 -> AppsScreen()
            4 -> FilesScreen()
        }
        val typing = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        if (!full && !typing) TabBar(tab, Modifier.align(Alignment.BottomCenter)) { tab = it }
    }
}

/** Hauteur à laisser libre sous le contenu pour la barre flottante. */
val TabSpace = 96.dp

@Composable
private fun TabBar(tab: Int, modifier: Modifier, select: (Int) -> Unit) = Row(
    modifier.navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth()
        .shadow(18.dp, CircleShape, ambientColor = Color(0x33000000), spotColor = Color(0x33000000))
        .clip(CircleShape).background(if (pal.dark) Color(0xF2262629) else Color(0xF7FFFFFF))
        .border(0.7.dp, if (pal.dark) Color(0x30FFFFFF) else Color(0x14000000), CircleShape).padding(5.dp),
) {
    tabs.forEachIndexed { i, (name, icon) ->
        val on = i == tab
        Column(
            Modifier.weight(1f).clip(CircleShape).background(if (on) pal.fill else Color.Transparent)
                .clickable(remember { MutableInteractionSource() }, null) { select(i) }.padding(vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, null, Modifier.size(25.dp), if (on) Blue else pal.text)
            T(name, 11, if (on) Blue else pal.text, FontWeight.Medium, lines = 1)
        }
    }
}
