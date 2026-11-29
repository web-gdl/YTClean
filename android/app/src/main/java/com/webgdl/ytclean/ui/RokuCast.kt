package com.webgdl.ytclean.ui

import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.webgdl.ytclean.R
import com.webgdl.ytclean.cast.Roku
import com.webgdl.ytclean.cast.RokuDevice
import com.webgdl.ytclean.data.VideoItem
import com.webgdl.ytclean.data.Yt
import com.webgdl.ytclean.player.PlaybackManager
import com.webgdl.ytclean.player.YtMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo

/** «Enviar a Roku»: elegir la Roku de la red local y cómo reproducir el vídeo en ella. */
object RokuCast {
    private const val PREFS = "roku"

    fun show(activity: AppCompatActivity, item: VideoItem, info: StreamInfo? = null) {
        val prefs = activity.getSharedPreferences(PREFS, AppCompatActivity.MODE_PRIVATE)
        val last = prefs.getString("ip", null)?.let { RokuDevice(it, prefs.getString("name", null) ?: "Roku ($it)") }
        val dp = activity.resources.displayMetrics.density
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        val progress = LinearProgressIndicator(activity).apply { isIndeterminate = true }
        val status = TextView(activity).apply {
            text = "Buscando Roku en la red Wi-Fi…"
            setTextColor(activity.getColor(R.color.fg_muted))
            setPadding((24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), (4 * dp).toInt())
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(progress)
            addView(status)
            addView(list)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Enviar a Roku")
            .setView(root)
            .setNeutralButton("Escribir la IP…") { _, _ -> askIp(activity, item, info) }
            .setNegativeButton("Cancelar", null)
            .create()
        val ripple = android.util.TypedValue().also { activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId
        val shown = HashSet<String>()
        fun addRow(d: RokuDevice, label: String = d.name) {
            if (!shown.add(d.ip)) return
            list.addView(TextView(activity).apply {
                text = "$label\n${d.ip}"
                textSize = 16f
                setTextColor(activity.getColor(R.color.fg))
                setPadding((24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), (12 * dp).toInt())
                setBackgroundResource(ripple)
                setOnClickListener { dialog.dismiss(); chooseMode(activity, d, item, info) }
            })
        }
        last?.let { addRow(it, "${it.name} (última usada)") }
        dialog.show()
        activity.lifecycleScope.launch {
            val found = runCatching { withContext(Dispatchers.IO) { Roku.discover(activity) } }
            progress.visibility = View.GONE
            found.getOrNull()?.forEach { addRow(it) }
            status.text = when {
                found.isFailure -> "No se pudo buscar en la red. Comprueba que el teléfono está en la misma Wi-Fi que la Roku."
                found.getOrNull().isNullOrEmpty() && last == null -> "No se encontró ninguna Roku. Comprueba que está encendida y en la misma Wi-Fi, o escribe su IP (Configuración → Red → Información)."
                found.getOrNull().isNullOrEmpty() -> "No se encontraron otras Roku."
                else -> "Elige dónde verlo:"
            }
        }
    }

    private fun askIp(activity: AppCompatActivity, item: VideoItem, info: StreamInfo?) {
        val input = EditText(activity).apply {
            hint = "192.168.1.50"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(activity.getSharedPreferences(PREFS, AppCompatActivity.MODE_PRIVATE).getString("ip", ""))
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("IP de la Roku")
            .setMessage("En la Roku: Configuración → Red → Información → Dirección IP.")
            .setView(input)
            .setPositiveButton("Conectar") { _, _ ->
                val ip = input.text.toString().trim()
                if (!Roku.isLocalIpv4(ip)) {
                    VideoActions.toast(activity, "Escribe una IP de tu red local, como 192.168.1.50")
                } else {
                    activity.lifecycleScope.launch {
                        val name = withContext(Dispatchers.IO) { runCatching { Roku.name(activity, ip) } }
                        name.onSuccess { chooseMode(activity, RokuDevice(ip, it), item, info) }
                            .onFailure { VideoActions.toast(activity, it.message ?: "No hay ninguna Roku en $ip") }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Cómo reproducir el vídeo en la Roku. */
    private enum class Mode { YT_CLEAN, YOUTUBE, DIRECT }

    /** Roku en las que ya se encontró YT Clean (durante esta sesión de la app). */
    private val withYtClean = HashSet<String>()
    private var checking = false

    private fun chooseMode(activity: AppCompatActivity, device: RokuDevice, item: VideoItem, info: StreamInfo?) {
        if (checking) return
        checking = true
        if (device.ip !in withYtClean) VideoActions.toast(activity, "Comprobando ${device.name}…")
        activity.lifecycleScope.launch {
            // Si la Roku tiene YT Clean para Roku, es la mejor opción: sin anuncios.
            val ytClean = try {
                device.ip in withYtClean || withContext(Dispatchers.IO) { Roku.hasYtClean(activity, device.ip) }
            } finally {
                // También si la pantalla se cierra a medias: si no, ningún toque volvería a funcionar.
                checking = false
            }
            if (ytClean) withYtClean += device.ip
            val modes = buildList {
                if (ytClean) add(Mode.YT_CLEAN)
                add(Mode.YOUTUBE)
                add(Mode.DIRECT)
            }
            val labels = modes.map { mode ->
                when (mode) {
                    Mode.YT_CLEAN -> "En YT Clean de la Roku (recomendado: sin anuncios)"
                    Mode.YOUTUBE -> if (ytClean) {
                        "En la app de YouTube de la Roku (entra como invitado y puede mostrar anuncios)"
                    } else {
                        "En la app de YouTube de la Roku (recomendado; entra como invitado y puede mostrar anuncios)"
                    }
                    Mode.DIRECT -> "Sin anuncios, con el reproductor de la Roku (experimental, calidad 360p)"
                }
            }
            MaterialAlertDialogBuilder(activity)
                .setTitle("Ver en ${device.name}")
                .setItems(labels.toTypedArray()) { _, which -> send(activity, device, item, info, modes[which]) }
                .show()
        }
    }

    private fun send(activity: AppCompatActivity, device: RokuDevice, item: VideoItem, known: StreamInfo?, mode: Mode) {
        VideoActions.toast(activity, "Enviando a ${device.name}…")
        // Si es el vídeo que suena en el teléfono, la tele sigue desde el mismo punto
        // (salvo en directos o si ya casi terminó).
        val manager = PlaybackManager.get(activity)
        val player = manager.player
        val startSeconds = if (manager.state.value.current?.url == item.url && !player.isCurrentMediaItemLive) {
            val position = player.currentPosition / 1000
            val duration = if (player.duration > 0) player.duration / 1000 else 0L
            if (duration > 0 && position >= duration - 20) 0L else position
        } else {
            0L
        }
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var confirmed = true
                    if (mode == Mode.YT_CLEAN) {
                        val id = Yt.videoId(item.url) ?: error("Enlace de vídeo no válido")
                        Roku.openInYtClean(activity, device.ip, id, startSeconds)
                    } else if (mode == Mode.DIRECT) {
                        val info = known ?: Yt.stream(item.url)
                        val live = YtMedia.isLive(info)
                        val url = if (live) info.hlsUrl?.ifBlank { null } else YtMedia.downloadMuxed(info)?.content
                        url ?: error("Este vídeo no tiene un formato que la Roku pueda reproducir directamente; usa la opción de la app de YouTube.")
                        Roku.playUrl(activity, device.ip, url, info.name, hls = live)
                    } else {
                        val id = Yt.videoId(item.url) ?: error("Enlace de vídeo no válido")
                        confirmed = Roku.openInYoutube(activity, device.ip, id) { msg ->
                            activity.runOnUiThread { VideoActions.toast(activity, msg) }
                        }
                    }
                    confirmed
                }
            }
            result.onSuccess { confirmed ->
                activity.getSharedPreferences(PREFS, AppCompatActivity.MODE_PRIVATE).edit()
                    .putString("ip", device.ip).putString("name", device.name).apply()
                // Se pausa aquí para no oírlo dos veces.
                if (manager.state.value.current?.url == item.url) manager.player.pause()
                if (mode == Mode.YT_CLEAN) {
                    VideoActions.toast(activity, "Enviado a YT Clean en ${device.name}")
                } else if (confirmed) {
                    VideoActions.toast(activity, "Reproduciendo en ${device.name}")
                } else {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("Enviado a ${device.name}")
                        .setMessage("La Roku no confirmó que el vídeo se esté reproduciendo. Si YouTube sigue en «Agregar una cuenta», elige «Mirar como invitado» con el control y vuelve a enviarlo: con la app ya abierta, el vídeo entra directo.")
                        .setPositiveButton("Entendido", null)
                        .show()
                }
            }.onFailure { VideoActions.toast(activity, it.message ?: "No se pudo enviar a la Roku") }
        }
    }
}
