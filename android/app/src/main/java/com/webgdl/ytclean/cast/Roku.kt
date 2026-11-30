package com.webgdl.ytclean.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder

/** Una Roku de la red local. */
data class RokuDevice(val ip: String, val name: String)

/**
 * Error de la Roku con su código HTTP (403 = control por apps móviles desactivado) o, si no se
 * pudo ni conectar, [UNREACHABLE] (no contesta: apagada, otra red u otra IP) o [REFUSED]
 * (contesta pero rechaza la conexión en ese puerto).
 */
class RokuException(message: String, val code: Int = 0) : IOException(message) {
    companion object {
        const val UNREACHABLE = -1
        const val REFUSED = -2
    }
}

/** YT Clean para Roku abierta en una tele, con su servidor propio en la red local. */
data class YtCleanTv(val ip: String, val port: Int)

/**
 * Envío de vídeos a una Roku con su protocolo de control local (ECP, puerto 8060), como el
 * proyecto Roku Control: descubrimiento SSDP y peticiones HTTP solo a IPv4 privadas.
 * Se usan sockets directos (no HttpURLConnection) para no tener que permitir HTTP sin cifrar
 * al resto de la app.
 */
object Roku {
    private const val PORT = 8060
    /** ID de la app de YouTube en la tienda de Roku. */
    private const val YOUTUBE_APP = "837"
    /** Canal integrado «Play on Roku»: reproduce una URL de vídeo con el reproductor de la Roku. */
    private const val PLAY_ON_ROKU = "15985"
    /** ID que la Roku da al canal instalado en modo desarrollador (YT Clean para Roku). */
    private const val DEV_APP = "dev"

    /** Servicio DIAL que anuncia YT Clean para Roku (el mismo que usan las teles con YouTube). */
    private const val DIAL_ST = "urn:dial-multiscreen-org:service:dial:1"
    /** Puertos del servidor propio de YT Clean para Roku (el primero libre). */
    private val YTCLEAN_PORTS = 9087..9092

    private fun mSearch(st: String) = "M-SEARCH * HTTP/1.1\r\nHost: 239.255.255.250:1900\r\nMan: \"ssdp:discover\"\r\nST: $st\r\nMX: 2\r\n\r\n"

    /** Envía búsquedas SSDP durante [durationMs] y devuelve las respuestas (texto). Bloqueante. */
    private fun ssdp(context: Context, st: String, durationMs: Long): List<String> {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wifi?.createMulticastLock("ytclean-roku")?.apply { setReferenceCounted(false); acquire() }
        val answers = ArrayList<String>()
        try {
            DatagramSocket().use { socket ->
                lan(context)?.bindSocket(socket)
                socket.soTimeout = 400
                val msg = mSearch(st).toByteArray(Charsets.US_ASCII)
                val group = InetAddress.getByName("239.255.255.250")
                val end = System.currentTimeMillis() + durationMs
                var nextSend = 0L
                val buf = ByteArray(1500)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        socket.send(DatagramPacket(msg, msg.size, group, 1900))
                        nextSend = System.currentTimeMillis() + 1200
                    }
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(p)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    answers += String(p.data, 0, p.length, Charsets.US_ASCII)
                }
            }
        } finally {
            runCatching { lock?.release() }
        }
        return answers
    }

    /** Busca Roku durante [durationMs] (bloqueante; llamar en un hilo de fondo). */
    fun discover(context: Context, durationMs: Long = 3000): List<RokuDevice> {
        val ips = LinkedHashSet<String>()
        ssdp(context, "roku:ecp", durationMs).forEach { answer -> parseSsdp(answer)?.let { ips += it } }
        return ips.map { ip -> RokuDevice(ip, runCatching { name(context, ip) }.getOrDefault("Roku ($ip)")) }
    }

    /**
     * Busca teles con YT Clean para Roku abierta (responden a la búsqueda DIAL con «YTClean» en
     * la cabecera SERVER). Sirve aunque la Roku haya cambiado de IP o tenga desactivado el
     * control por apps móviles. Bloqueante.
     */
    fun discoverYtClean(context: Context, durationMs: Long = 2500): List<YtCleanTv> =
        ssdp(context, DIAL_ST, durationMs).mapNotNull { parseYtCleanSsdp(it) }.distinct()

    /** Tele y puerto de una respuesta SSDP de YT Clean para Roku (o null si es de otro equipo). */
    fun parseYtCleanSsdp(text: String): YtCleanTv? {
        val lines = text.split(Regex("\r?\n"))
        if (lines.firstOrNull()?.startsWith("HTTP/1.1 200") != true) return null
        var server = ""
        var location: String? = null
        for (line in lines) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            val k = line.substring(0, i).trim().lowercase()
            val v = line.substring(i + 1).trim()
            if (k == "server") server = v
            if (k == "location") location = v
        }
        if (!server.contains("YTClean") || location == null) return null
        val uri = runCatching { URI(location) }.getOrNull() ?: return null
        val host = uri.host?.takeIf { isLocalIpv4(it) } ?: return null
        return YtCleanTv(host, if (uri.port in YTCLEAN_PORTS) uri.port else YTCLEAN_PORTS.first)
    }

    /**
     * Puerto en el que YT Clean para Roku está abierta en [ip], o null si no lo está (o la tele no
     * contesta). Rápido: si la tele no responde en el primer puerto, no prueba los demás.
     */
    fun ytCleanPort(context: Context, ip: String): Int? {
        for (port in YTCLEAN_PORTS) {
            try {
                val body = request(context, ip, "GET", "/ytclean", port = port, connectTimeout = 1500)
                if (body.contains("\"YT Clean\"")) return port
            } catch (e: RokuException) {
                if (e.code == RokuException.UNREACHABLE) return null
            } catch (_: IOException) {
            }
        }
        return null
    }

    /**
     * Reproduce el vídeo en YT Clean para Roku hablando directamente con su servidor (la app debe
     * estar abierta). No usa el puerto 8060, así que funciona aunque la Roku tenga desactivado el
     * control por apps móviles.
     */
    fun playOnYtClean(context: Context, tv: YtCleanTv, videoId: String, startSeconds: Long = 0) {
        val body = "v=${enc(videoId)}" + if (startSeconds > 0) "&t=$startSeconds" else ""
        request(context, tv.ip, "POST", "/ytclean/play", port = tv.port, body = body)
    }

    /** IP de la cabecera LOCATION de una respuesta SSDP de Roku (o null). */
    fun parseSsdp(text: String): String? {
        val lines = text.split(Regex("\r?\n"))
        if (lines.firstOrNull()?.startsWith("HTTP/1.1 200") != true) return null
        var roku = false
        var location: String? = null
        for (line in lines) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            val k = line.substring(0, i).trim().lowercase()
            val v = line.substring(i + 1).trim()
            if (k == "st" && v == "roku:ecp") roku = true
            if (k == "location") location = v
        }
        if (!roku || location == null) return null
        val host = runCatching { URI(location).host }.getOrNull() ?: return null
        return host.takeIf { isLocalIpv4(it) }
    }

    /** Nombre visible de la Roku (el que le puso el usuario o el modelo). */
    fun name(context: Context, ip: String): String {
        val xml = request(context, ip, "GET", "/query/device-info")
        fun tag(t: String) = Regex("<$t>([^<]*)</$t>").find(xml)?.groupValues?.get(1)?.trim()?.ifBlank { null }
        return tag("user-device-name") ?: tag("friendly-device-name") ?: tag("model-name")?.let { "$it ($ip)" } ?: "Roku ($ip)"
    }

    /**
     * Abre el vídeo en la app de YouTube de la Roku. Si esa app estaba cerrada, al arrancar se
     * queda en «Agregar una cuenta» / «Mirar como invitado» y descarta el vídeo: entonces entra
     * como invitado con las teclas del control (Abajo → OK) y vuelve a enviar el vídeo, ya con
     * la app abierta. Antes de cada pulsación comprueba si ya se reproduce, para no tocar un
     * vídeo en curso. Bloqueante (hasta ~30 s). Devuelve true si la Roku confirma que reproduce
     * (o si la app ya estaba abierta); [onStatus] informa del paso actual.
     */
    fun openInYoutube(context: Context, ip: String, videoId: String, guest: Boolean = true, onStatus: (String) -> Unit = {}): Boolean {
        val launch = "/launch/$YOUTUBE_APP?contentId=${enc(videoId)}&mediaType=movie"
        val wasOpen = activeApp(context, ip) == YOUTUBE_APP
        request(context, ip, "POST", launch)
        if (!guest || wasOpen) return true
        onStatus("Abriendo YouTube en la Roku…")
        // Arranque en frío: 5-10 s en muchas Roku hasta que YouTube es la app activa.
        val deadline = System.currentTimeMillis() + 15_000
        while (activeApp(context, ip) != YOUTUBE_APP && System.currentTimeMillis() < deadline) Thread.sleep(500)
        Thread.sleep(5000)
        repeat(2) {
            if (isPlaying(context, ip)) return true
            onStatus("Entrando como invitado en YouTube de la Roku…")
            key(context, ip, "Down")
            Thread.sleep(700)
            key(context, ip, "Select")
            Thread.sleep(3500)
            request(context, ip, "POST", launch)
            Thread.sleep(5000)
        }
        return isPlaying(context, ip)
    }

    /** XML de /query/apps (lanza [RokuException] si la Roku no contesta o lo rechaza). */
    fun apps(context: Context, ip: String): String = request(context, ip, "GET", "/query/apps")

    /** true si el XML de /query/apps incluye YT Clean como canal de desarrollador (`<app id="dev">YT Clean</app>`). */
    fun isYtCleanApps(xml: String): Boolean =
        Regex("<app\\b[^>]*\\bid=\"$DEV_APP\"[^>]*>([^<]*)</app>").find(xml)
            ?.groupValues?.get(1)?.contains("YT Clean", ignoreCase = true) == true

    /**
     * Reproduce el vídeo en YT Clean para Roku: sin anuncios y con el reproductor de la Roku, en la
     * calidad elegida en la tele. Si la app ya está abierta, la Roku le entrega el vídeo sin
     * reiniciarla. [startSeconds] es el segundo desde el que empezar (0 = desde el principio).
     */
    fun openInYtClean(context: Context, ip: String, videoId: String, startSeconds: Long = 0) {
        val start = if (startSeconds > 0) "&t=$startSeconds" else ""
        request(context, ip, "POST", "/launch/$DEV_APP?contentId=${enc(videoId)}&mediaType=movie$start")
    }

    /** Pulsa una tecla del control remoto (Down, Select, Home…). */
    fun key(context: Context, ip: String, key: String) {
        request(context, ip, "POST", "/keypress/$key")
    }

    /** ID de la app en primer plano (o null). */
    fun activeApp(context: Context, ip: String): String? = runCatching {
        Regex("<app[^>]*\\bid=\"([^\"]+)\"").find(request(context, ip, "GET", "/query/active-app"))?.groupValues?.get(1)
    }.getOrNull()

    /** true si el reproductor de la Roku tiene un vídeo cargado (reproduciendo, en pausa o cargando). */
    fun isPlaying(context: Context, ip: String): Boolean = runCatching {
        val state = Regex("<player[^>]*\\bstate=\"([^\"]+)\"").find(request(context, ip, "GET", "/query/media-player"))?.groupValues?.get(1)
        state in setOf("play", "pause", "buffer", "open")
    }.getOrDefault(false)

    /**
     * Reproduce una URL directa (MP4 o HLS) con el reproductor de la Roku, sin la app de YouTube
     * ni sus anuncios. Experimental: depende del modelo de Roku y de que YouTube acepte la URL.
     */
    fun playUrl(context: Context, ip: String, url: String, title: String, hls: Boolean) {
        val format = if (hls) "hls" else "mp4"
        val query = "t=v&u=${enc(url)}&videoName=${enc(title)}&videoFormat=$format"
        try {
            request(context, ip, "POST", "/input/$PLAY_ON_ROKU?$query")
        } catch (e: RokuException) {
            if (e.code != 404) throw e
            request(context, ip, "POST", "/launch/$PLAY_ON_ROKU?$query")
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** La Roku no contesta: apagada, en otra red o con otra IP (la guardada ya no vale). */
    private fun refused(ip: String) =
        "La Roku ($ip) rechaza el control desde el teléfono. En la Roku: Configuración → Sistema → " +
            "Configuración avanzada del sistema → Control por aplicaciones móviles → Acceso a la red: «Activado» " +
            "(en versiones anteriores, «Predeterminado» o «Permisivo»)."

    private fun noAnswer(ip: String) =
        "La Roku ($ip) no responde. Comprueba que esté encendida y en la misma Wi-Fi. Si cambió de IP, " +
            "búscala de nuevo o escribe la nueva (en la Roku: Configuración → Red → Información)."

    /** HTTP/1.1 mínimo sobre un socket a la IP local de la Roku. Devuelve el cuerpo. */
    private fun request(
        context: Context,
        ip: String,
        method: String,
        path: String,
        port: Int = PORT,
        body: String = "",
        connectTimeout: Int = 3000,
    ): String {
        if (!isLocalIpv4(ip)) throw RokuException("Solo se permiten direcciones de la red local")
        Socket().use { s ->
            lan(context)?.bindSocket(s)
            try {
                s.connect(InetSocketAddress(ip, port), connectTimeout)
            } catch (e: java.net.SocketTimeoutException) {
                throw RokuException(noAnswer(ip), RokuException.UNREACHABLE)
            } catch (e: java.net.NoRouteToHostException) {
                throw RokuException(noAnswer(ip), RokuException.UNREACHABLE)
            } catch (e: java.net.ConnectException) {
                // ECONNREFUSED: la tele contesta, pero ese puerto está cerrado. Otros fallos de
                // conexión (red caída, EHOSTUNREACH) se tratan como «no contesta».
                if (e.message?.contains("ECONNREFUSED") == true || e.message?.contains("refused", ignoreCase = true) == true) {
                    throw RokuException(refused(ip), RokuException.REFUSED)
                }
                throw RokuException(noAnswer(ip), RokuException.UNREACHABLE)
            } catch (e: java.net.SocketException) {
                throw RokuException(noAnswer(ip), RokuException.UNREACHABLE)
            }
            s.soTimeout = 6000
            val bytes = body.toByteArray(Charsets.UTF_8)
            val type = if (bytes.isNotEmpty()) "Content-Type: application/x-www-form-urlencoded\r\n" else ""
            val head = "$method $path HTTP/1.1\r\nHost: $ip:$port\r\nUser-Agent: YTClean\r\n$type" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            s.getOutputStream().apply { write(head.toByteArray(Charsets.UTF_8)); write(bytes); flush() }
            val raw = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            val status = Regex("^HTTP/1\\.[01] (\\d{3})").find(raw)?.groupValues?.get(1)?.toInt() ?: throw RokuException("Respuesta no válida de la Roku")
            if (status !in 200..299) {
                throw RokuException(
                    when (status) {
                        403 -> "La Roku no acepta esa orden desde el teléfono. En la Roku: Configuración → Sistema → Configuración avanzada del sistema → Control por aplicaciones móviles → Acceso a la red: «Activado» (en versiones anteriores, «Predeterminado» o «Permisivo»; «Limitado» no permite pulsar teclas)."
                        404 -> "La Roku no tiene esa aplicación o función (¿está instalada YouTube?)."
                        else -> "La Roku respondió con el error $status"
                    },
                    status,
                )
            }
            val i = raw.indexOf("\r\n\r\n")
            return if (i >= 0) raw.substring(i + 4) else ""
        }
    }

    /** Red Wi-Fi/Ethernet (aunque haya datos móviles activos), o null para la ruta por defecto. */
    @Suppress("DEPRECATION")
    private fun lan(context: Context): Network? {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        }
    }

    /** IPv4 privada (10/8, 172.16/12, 192.168/16) o de enlace local (169.254/16). */
    fun isLocalIpv4(s: String): Boolean {
        val p = s.split('.')
        if (p.size != 4) return false
        val o = p.map { t -> if (t.isEmpty() || t.length > 3 || !t.all(Char::isDigit)) return false else t.toInt() }
        if (o.any { it > 255 }) return false
        return o[0] == 10 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168) || (o[0] == 169 && o[1] == 254)
    }
}
