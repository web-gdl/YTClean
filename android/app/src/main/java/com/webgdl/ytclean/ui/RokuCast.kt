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
import com.webgdl.ytclean.cast.RokuException
import com.webgdl.ytclean.cast.YtCleanTv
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

    /**
     * Qué se puede hacer con una Roku: [ytClean] = YT Clean abierta (envío directo, sin el puerto
     * 8060); [ecp] = acepta el control por apps móviles; [hasYtClean] = YT Clean instalada (se puede
     * abrir con ECP aunque esté cerrada); [problem] = por qué no se puede usar, si nada funciona.
     */
    private data class Check(
        val device: RokuDevice,
        val ytClean: YtCleanTv?,
        val ecp: Boolean,
        val hasYtClean: Boolean,
        val problem: String?,
    )

    private var checking = false

    /**
     * Comprueba la Roku (bloqueante). Si la IP guardada ya no contesta, la busca de nuevo en la
     * red: primero YT Clean abierta (DIAL) y después cualquier Roku (ECP) con el mismo nombre o,
     * si solo hay una, esa.
     */
    private fun check(activity: AppCompatActivity, device: RokuDevice): Check {
        var target = device
        var ytClean = Roku.ytCleanPort(activity, device.ip)?.let { YtCleanTv(device.ip, it) }
        var ecpError: RokuException? = null
        var hasYtClean = false
        try {
            hasYtClean = Roku.isYtCleanApps(Roku.apps(activity, device.ip))
        } catch (e: RokuException) {
            ecpError = e
        }
        if (ytClean == null && ecpError?.code == RokuException.UNREACHABLE) {
            // La tele no contesta en esa IP: ¿cambió de IP?
            val found = Roku.discoverYtClean(activity).firstOrNull()
            if (found != null) {
                ytClean = found
                target = RokuDevice(found.ip, device.name)
            } else {
                val rokus = Roku.discover(activity, 2500)
                val same = rokus.firstOrNull { it.name == device.name } ?: rokus.singleOrNull()
                if (same != null) {
                    target = same
                    ecpError = null
                    try {
                        hasYtClean = Roku.isYtCleanApps(Roku.apps(activity, same.ip))
                    } catch (e: RokuException) {
                        ecpError = e
                    }
                }
            }
        }
        val ecp = ecpError == null
        val problem = when {
            ytClean != null || ecp -> null
            ecpError?.code == RokuException.UNREACHABLE ->
                "La Roku (${device.ip}) no responde y no se encontró en la red.\n\n" +
                    "• Comprueba que la tele esté encendida y en la misma Wi-Fi que el teléfono (no en la red de invitados).\n" +
                    "• Si cambió de IP, búscala de nuevo o escribe la nueva (en la Roku: Configuración → Red → Información).\n" +
                    "• Con YT Clean abierta en la tele, el teléfono la encuentra solo."
            else -> (ecpError?.message ?: "La Roku no acepta el control desde el teléfono.") +
                "\n\nAlternativa: abre YT Clean en la tele y vuelve a enviar; así no hace falta ese ajuste."
        }
        return Check(target, ytClean, ecp, hasYtClean || ytClean != null, problem)
    }

    private fun showError(activity: AppCompatActivity, title: String, message: String) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Entendido", null)
            .show()
    }

    private fun chooseMode(activity: AppCompatActivity, device: RokuDevice, item: VideoItem, info: StreamInfo?) {
        if (checking) return
        checking = true
        VideoActions.toast(activity, "Comprobando ${device.name}…")
        activity.lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { check(activity, device) }
            } finally {
                // También si la pantalla se cierra a medias: si no, ningún toque volvería a funcionar.
                checking = false
            }
            result.problem?.let {
                showError(activity, "No se puede enviar a ${device.name}", it)
                return@launch
            }
            if (result.device.ip != device.ip) {
                remember(activity, result.device)
                VideoActions.toast(activity, "${result.device.name} ahora está en ${result.device.ip}")
            }
            val modes = buildList {
                if (result.hasYtClean) add(Mode.YT_CLEAN)
                // La app de YouTube y el reproductor de la Roku necesitan el control por apps móviles.
                if (result.ecp) {
                    add(Mode.YOUTUBE)
                    add(Mode.DIRECT)
                }
            }
            val labels = modes.map { mode ->
                when (mode) {
                    Mode.YT_CLEAN -> "En YT Clean de la Roku (recomendado: sin anuncios)"
                    Mode.YOUTUBE -> if (result.hasYtClean) {
                        "En la app de YouTube de la Roku (entra como invitado y puede mostrar anuncios)"
                    } else {
                        "En la app de YouTube de la Roku (recomendado; entra como invitado y puede mostrar anuncios)"
                    }
                    Mode.DIRECT -> "Sin anuncios, con el reproductor de la Roku (experimental, calidad 360p)"
                }
            }
            MaterialAlertDialogBuilder(activity)
                .setTitle("Ver en ${result.device.name}")
                .setItems(labels.toTypedArray()) { _, which -> send(activity, result, item, info, modes[which]) }
                .show()
        }
    }

    private fun remember(activity: AppCompatActivity, device: RokuDevice) {
        activity.getSharedPreferences(PREFS, AppCompatActivity.MODE_PRIVATE).edit()
            .putString("ip", device.ip).putString("name", device.name).apply()
    }

    private fun send(activity: AppCompatActivity, check: Check, item: VideoItem, known: StreamInfo?, mode: Mode) {
        val device = check.device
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
                        // Con YT Clean abierta, directo a su servidor (no necesita el puerto 8060);
                        // si no, la Roku la abre con ECP.
                        val direct = check.ytClean?.let { tv -> runCatching { Roku.playOnYtClean(activity, tv, id, startSeconds) } }
                        if (direct == null || direct.isFailure) {
                            if (!check.ecp) throw direct?.exceptionOrNull() ?: error("YT Clean no está abierta en la tele.")
                            Roku.openInYtClean(activity, device.ip, id, startSeconds)
                        }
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
                remember(activity, device)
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
            }.onFailure { showError(activity, "No se pudo enviar a ${device.name}", it.message ?: "No se pudo enviar a la Roku.") }
        }
    }
}
