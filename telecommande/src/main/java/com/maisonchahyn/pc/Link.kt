package com.maisonchahyn.pc

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

const val PORT = 47810
const val UDP_PORT = 47811

class PcException(message: String) : IOException(message)

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

fun sign(code: String, text: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(code.toByteArray(), "HmacSHA256"))
    return mac.doFinal(text.toByteArray()).hex()
}

/** N'accepte qu'un seul certificat : celui du PC associé. Sans empreinte (code tapé à la main), la note pour l'appairage. */
@SuppressLint("CustomX509TrustManager")
class PinnedTrust(private val expected: String?) : X509TrustManager {
    @Volatile var seen: String? = null
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val fp = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded).hex()
        if (expected != null && fp != expected) throw CertificateException("Ce n'est pas ton PC")
        seen = fp
    }
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

fun client(trust: PinnedTrust): OkHttpClient {
    val ssl = SSLContext.getInstance("TLS")
    ssl.init(null, arrayOf(trust), SecureRandom())
    return OkHttpClient.Builder()
        .sslSocketFactory(ssl.socketFactory, trust)
        .hostnameVerifier { _, _ -> true } // l'identité est vérifiée par l'empreinte du certificat
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .build()
}

data class Pc(
    val id: String, val name: String, val token: String, val fingerprint: String,
    val port: Int, val hosts: List<String>, val mac: String,
)

data class Found(val id: String, val name: String, val host: String, val port: Int)

/** Toute la communication avec le PC. */
object Link {
    private lateinit var prefs: SharedPreferences
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = "application/json".toMediaType()
    private var http: OkHttpClient? = null
    @Volatile private var host: String? = null
    private val connecting = Mutex()

    var pc by mutableStateOf<Pc?>(null); private set
    var status by mutableStateOf<JSONObject?>(null); private set
    var online by mutableStateOf(false); private set
    var checked by mutableStateOf(false); private set
    var toast by mutableStateOf<String?>(null)
    var appLock by mutableStateOf(false); private set

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("pc", Context.MODE_PRIVATE)
        appLock = prefs.getBoolean("lock", false)
        prefs.getString("pc", null)?.let { load(JSONObject(it)) }
    }

    fun updateLock(on: Boolean) {
        appLock = on
        prefs.edit().putBoolean("lock", on).apply()
    }

    private fun load(o: JSONObject) {
        val h = o.getJSONArray("hosts")
        val p = Pc(o.getString("id"), o.getString("name"), o.getString("token"), o.getString("fp"),
            o.getInt("port"), List(h.length()) { h.getString(it) }, o.optString("mac"))
        if (p.fingerprint != pc?.fingerprint) http = client(PinnedTrust(p.fingerprint))
        pc = p
    }

    private fun save(p: Pc) {
        val o = JSONObject().put("id", p.id).put("name", p.name).put("token", p.token).put("fp", p.fingerprint)
            .put("port", p.port).put("hosts", JSONArray(p.hosts)).put("mac", p.mac)
        prefs.edit().putString("pc", o.toString()).apply()
        load(o)
    }

    fun forget() {
        closeLive()
        prefs.edit().remove("pc").apply()
        pc = null; status = null; online = false; checked = false; host = null; http = null
    }

    // ------------------------------------------------------------ appairage
    suspend fun pair(code: String, hosts: List<String>, port: Int, fingerprint: String?) {
        val clean = code.uppercase().filter { it.isLetterOrDigit() }
        if (clean.length != 10) throw PcException("Le code contient 10 caractères")
        val trust = PinnedTrust(fingerprint)
        val c = client(trust)
        val h = firstReachable(c, hosts, port)
            ?: throw PcException("PC introuvable. Vérifie que le téléphone est sur le même Wi-Fi et que Windows a autorisé Chahyn PC.")
        val fp = trust.seen ?: throw PcException("Connexion sécurisée impossible")
        val body = JSONObject().put("proof", sign(clean, "phone|$fp")).put("device", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
        val r = withContext(Dispatchers.IO) {
            c.newCall(Request.Builder().url(url(h, port, "/api/pair")).post(body.toString().toRequestBody(json)).build()).execute().use(::parse)
        }
        if (r.getString("proof") != sign(clean, "pc|$fp")) throw PcException("Ce PC n'a pas pu prouver son identité")
        val list = r.getJSONArray("hosts")
        host = h
        save(Pc(r.getString("id"), r.getString("name"), r.getString("token"), fp, port,
            (listOf(h) + List(list.length()) { list.getString(it) }).distinct(), r.optString("mac")))
    }

    suspend fun pairFromLink(link: String) {
        val u = Uri.parse(link.trim())
        val code = if (u.scheme == "chahynpc") u.getQueryParameter("c") else null
        val fp = if (code != null) u.getQueryParameter("f") else null
        if (code == null || fp == null) throw PcException("Ce QR code ne vient pas de Chahyn PC")
        pair(code, u.getQueryParameter("h").orEmpty().split(",").filter { it.isNotBlank() },
            u.getQueryParameter("p")?.toIntOrNull() ?: PORT, fp)
    }

    private fun url(h: String, port: Int, path: String) = "https://$h:$port$path"

    private suspend fun firstReachable(c: OkHttpClient, hosts: List<String>, port: Int): String? {
        if (hosts.isEmpty()) return null
        val results = Channel<String?>(Channel.UNLIMITED)
        val fast = c.newBuilder().callTimeout(4, TimeUnit.SECONDS).build()
        hosts.forEach { h ->
            scope.launch(Dispatchers.IO) {
                results.trySend(runCatching {
                    fast.newCall(Request.Builder().url(url(h, port, "/api/hello")).build()).execute().use {
                        if (parse(it).optString("app") == "chahyn-pc") h else null
                    }
                }.getOrNull())
            }
        }
        return withTimeoutOrNull(5000) {
            repeat(hosts.size) { results.receive()?.let { return@withTimeoutOrNull it } }
            null
        }
    }

    /** Demande sur le Wi-Fi quels PC font tourner Chahyn PC. */
    suspend fun discover(): List<Found> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, Found>()
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                s.soTimeout = 400
                val ask = "CHAHYN-PC?".toByteArray()
                repeat(3) {
                    broadcasts().forEach { a -> runCatching { s.send(DatagramPacket(ask, ask.size, a, UDP_PORT)) } }
                    val until = System.currentTimeMillis() + 400
                    while (System.currentTimeMillis() < until) {
                        val p = DatagramPacket(ByteArray(1024), 1024)
                        try { s.receive(p) } catch (_: SocketTimeoutException) { break }
                        runCatching {
                            val o = JSONObject(String(p.data, 0, p.length))
                            found[o.getString("id")] = Found(o.getString("id"), o.getString("name"), p.address.hostAddress!!, o.getInt("port"))
                        }
                    }
                }
            }
        }
        found.values.toList()
    }

    private fun broadcasts(): List<InetAddress> =
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast } + InetAddress.getByName("255.255.255.255")

    // ------------------------------------------------------------ requêtes
    private fun parse(r: Response): JSONObject {
        val text = r.body?.string().orEmpty()
        val o = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
        if (!r.isSuccessful) throw PcException(o.optString("error").ifEmpty { "Erreur ${r.code}" })
        return o
    }

    private suspend fun ensureHost(): String = host ?: connecting.withLock {
        host?.let { return it }
        val p = pc ?: throw PcException("Aucun PC associé")
        val c = http!!
        var h = firstReachable(c, p.hosts, p.port)
        if (h == null) { // l'adresse a pu changer : on redemande au Wi-Fi
            h = discover().firstOrNull { it.id == p.id }?.let { f ->
                firstReachable(c, listOf(f.host), p.port)?.also { save(p.copy(hosts = (listOf(it) + p.hosts).distinct().take(8))) }
            }
        }
        host = h
        h ?: throw PcException("PC injoignable : éteint, en veille ou hors réseau")
    }

    private fun request(h: String, path: String) = Request.Builder().url(url(h, pc!!.port, path))
        .header("Authorization", "Bearer ${pc!!.token}")

    suspend fun <T> raw(path: String, body: RequestBody? = null, long: Boolean = false, use: (Response) -> T): T {
        val h = ensureHost()
        val c = http ?: throw PcException("Aucun PC associé")
        val q = request(h, path).apply { if (body != null) post(body) }.build()
        return withContext(Dispatchers.IO) {
            try {
                (if (long) c.newBuilder().readTimeout(5, TimeUnit.MINUTES).build() else c).newCall(q).execute().use(use)
            } catch (e: PcException) {
                throw e
            } catch (e: IOException) {
                host = null
                throw PcException("Connexion au PC perdue")
            }
        }
    }

    suspend fun get(path: String) = raw(path) { parse(it) }
    suspend fun post(path: String, vararg v: Pair<String, Any?>): JSONObject {
        val o = JSONObject()
        v.forEach { (k, x) -> o.put(k, x) }
        return raw(path, o.toString().toRequestBody(json)) { parse(it) }
    }
    suspend fun upload(path: String, body: RequestBody) = raw(path, body, long = true) { parse(it) }

    /** Lance une action et affiche l'erreur éventuelle. */
    fun act(ok: String? = null, block: suspend () -> Unit) = scope.launch {
        try {
            block()
            if (ok != null) toast = ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast = e.message ?: "Une erreur est survenue"
        }
    }

    suspend fun refresh() {
        try {
            val s = get("/api/status")
            val p = pc ?: return
            status = s
            online = true
            val list = s.getJSONArray("hosts")
            val hosts = (listOfNotNull(host) + List(list.length()) { list.getString(it) }).distinct()
            // Garde aussi les anciennes adresses : utile en passant du Wi-Fi à Tailscale
            val merged = (hosts + p.hosts).distinct().take(8)
            if (merged.toSet() != p.hosts.toSet() || s.optString("mac") != p.mac) {
                save(p.copy(hosts = merged, mac = s.optString("mac").ifEmpty { p.mac }))
            }
        } catch (_: IOException) {
            online = false
        }
        checked = true
    }

    fun wake() = act("Signal de réveil envoyé") {
        val mac = pc?.mac.orEmpty().split(":").mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (mac.size != 6) throw PcException("Adresse réseau du PC inconnue")
        withContext(Dispatchers.IO) {
            val packet = ByteArray(6) { -1 } + ByteArray(96) { mac[it % 6] }
            var sent = false
            DatagramSocket().use { s ->
                s.broadcast = true
                broadcasts().forEach { a -> runCatching { s.send(DatagramPacket(packet, packet.size, a, 9)); sent = true } }
            }
            if (!sent) throw PcException("Pas de réseau Wi-Fi")
        }
    }

    // ------------------------------------------------------------ canal en direct
    var frame by mutableStateOf<ImageBitmap?>(null); private set
    var screenW by mutableIntStateOf(16); private set
    var screenH by mutableIntStateOf(9); private set
    var cursor by mutableStateOf<Offset?>(null)
    var blocked by mutableStateOf(false); private set
    var live by mutableStateOf(false); private set
    var monitors by mutableIntStateOf(1); private set
    var fps by mutableIntStateOf(0); private set
    private var wanted = false
    @Volatile private var socket: WebSocket? = null
    private var screen: JSONObject? = null

    fun openLive() {
        wanted = true
        if (socket == null) scope.launch { connectLive() }
    }

    fun closeLive() {
        wanted = false
        socket?.close(1000, null)
        socket = null
        live = false; frame = null; cursor = null; blocked = false; fps = 0
    }

    fun watch(monitor: Int, width: Int, quality: Int) {
        screen = JSONObject().put("t", "screen").put("on", true).put("mon", monitor).put("w", width).put("q", quality)
        socket?.send(screen.toString())
    }

    fun unwatch() {
        screen = null
        socket?.send("""{"t":"screen","on":false}""")
        frame = null
    }

    fun send(type: String, vararg v: Pair<String, Any?>) {
        val o = JSONObject().put("t", type)
        v.forEach { (k, x) -> o.put(k, if (x is List<*>) JSONArray(x) else x) }
        if (socket?.send(o.toString()) != true) toast = "Pas encore connecté au PC"
    }

    private suspend fun connectLive() {
        while (wanted && socket == null) {
            try {
                val h = ensureHost()
                if (!wanted || socket != null) return
                socket = http!!.newWebSocket(request(h, "/ws").build(), Live())
                return
            } catch (_: IOException) {
                delay(2000)
            }
        }
    }

    private class Live : WebSocketListener() {
        private var count = 0
        private var since = System.nanoTime()

        private fun ui(ws: WebSocket, block: () -> Unit) = scope.launch { if (socket === ws) block() }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            ui(webSocket) {
                live = true
                screen?.let { webSocket.send(it.toString()) }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val o = JSONObject(text)
            ui(webSocket) {
                when (o.getString("t")) {
                    "monitors" -> monitors = o.getInt("n").coerceAtLeast(1)
                    "blocked" -> { blocked = true; frame = null }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val b = bytes.toByteArray()
            fun u16(i: Int) = (b[i].toInt() and 255 shl 8) or (b[i + 1].toInt() and 255)
            val x = u16(4)
            val point = if (x == 65535) null else Offset(x / 65534f, u16(6) / 65534f)
            val image = if (b[8].toInt() == 1) BitmapFactory.decodeByteArray(b, 9, b.size - 9)?.asImageBitmap() else null
            webSocket.send("""{"t":"ack"}""")
            if (image != null) count++
            val now = System.nanoTime()
            val rate = if (now - since > 1_000_000_000L) (count * 1e9 / (now - since)).toInt().also { count = 0; since = now } else null
            ui(webSocket) {
                if (screen == null) return@ui
                blocked = false
                screenW = u16(0); screenH = u16(2)
                cursor = point
                if (image != null) frame = image
                if (rate != null) fps = rate
            }
        }

        private fun lost(ws: WebSocket) {
            scope.launch {
                if (socket !== ws) return@launch
                socket = null; live = false; host = null
                delay(1000)
                if (wanted) connectLive()
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)
    }
}
