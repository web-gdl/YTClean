package com.webgdl.ytclean.ui

import android.content.Context
import android.content.Intent
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.webgdl.ytclean.data.Channel
import com.webgdl.ytclean.data.Library
import com.webgdl.ytclean.data.VideoItem

/** Menú de pulsación larga para un canal o una lista de los resultados de búsqueda. */
object ResultActions {
    fun show(context: Context, item: VideoItem) {
        val lib = Library(context)
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (item.kind == VideoItem.KIND_CHANNEL) {
            actions += "Abrir el canal" to { openChannel(context, item.url) }
            val subscribed = lib.isSubscribed(item.url)
            actions += (if (subscribed) "Dejar de seguir" else "Suscribirse") to {
                val now = lib.toggleSubscription(Channel(item.url, item.title, item.thumbnail))
                VideoActions.toast(context, if (now) "Suscrito (solo en este teléfono)" else "Ya no sigues este canal")
            }
        } else {
            actions += "Abrir la lista" to { openPlaylist(context, item.url) }
            item.channelUrl?.let { url ->
                actions += ("Ir al canal${if (item.channel.isNotBlank()) ": ${item.channel}" else ""}") to { openChannel(context, url) }
            }
        }
        actions += "Compartir enlace" to {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.url)
            context.startActivity(Intent.createChooser(send, null))
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(item.title.ifBlank { item.url })
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .show()
    }
}
