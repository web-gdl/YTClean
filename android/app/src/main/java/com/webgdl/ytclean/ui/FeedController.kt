package com.webgdl.ytclean.ui

import android.view.View
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.webgdl.ytclean.data.Feed
import com.webgdl.ytclean.data.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Carga una [Feed] en una lista con paginación al desplazarse. */
class FeedController(
    private val scope: LifecycleCoroutineScope,
    private val list: RecyclerView,
    private val progress: View,
    private val message: TextView,
    /** Texto cuando no hay resultados (la búsqueda lo cambia según los filtros). */
    var emptyText: String,
    onLongClick: ((VideoItem) -> Unit)? = null,
    onClick: ((VideoItem, List<VideoItem>) -> Unit)? = null,
) {
    private val adapter = VideoAdapter(
        onClick = { item ->
            when {
                // Canales y listas (resultados de búsqueda) se abren en su pantalla.
                item.kind == VideoItem.KIND_CHANNEL -> openChannel(list.context, item.url)
                item.kind == VideoItem.KIND_PLAYLIST -> openPlaylist(list.context, item.url)
                onClick != null -> onClick(item, items)
                else -> openVideo(list.context, item.url)
            }
        },
        onLongClick = { item ->
            when {
                item.kind != VideoItem.KIND_VIDEO -> ResultActions.show(list.context, item)
                onLongClick != null -> onLongClick(item)
                else -> VideoActions.show(list.context, item)
            }
        },
    )
    private var feed: Feed? = null
    private var items = emptyList<VideoItem>()
    /** Vídeos cargados hasta ahora. */
    val loaded: List<VideoItem> get() = items
    private var job: Job? = null
    private var moreJob: Job? = null
    private var loadingMore = false
    /** Páginas pedidas solas porque la lista no llenaba la pantalla (con tope). */
    private var autoLoads = 0

    init {
        // 1 columna en el teléfono; cuadrícula en pantallas anchas (res/values-w900dp-h480dp).
        list.layoutManager = GridLayoutManager(list.context, list.resources.getInteger(com.webgdl.ytclean.R.integer.video_columns))
        list.adapter = adapter
        list.onNearEnd { loadMore() }
    }

    fun show(newFeed: Feed) {
        job?.cancel()
        moreJob?.cancel()
        autoLoads = 0
        feed = newFeed
        items = emptyList()
        adapter.submitList(items)
        message.visibility = View.GONE
        progress.visibility = View.VISIBLE
        loadingMore = false
        job = scope.launch {
            try {
                val first = withContext(Dispatchers.IO) { newFeed.first() }
                items = first
                adapter.submitList(items) { fillScreen() }
                if (first.isEmpty() && !newFeed.hasMore) showMessage(emptyText)
                if (first.isEmpty() && newFeed.hasMore) loadMore()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                showMessage(errorMessage(e))
            } finally {
                progress.visibility = View.GONE
            }
        }
    }

    fun showItems(list: List<VideoItem>) {
        job?.cancel()
        moreJob?.cancel()
        loadingMore = false
        feed = null
        items = list
        adapter.submitList(list)
        if (list.isEmpty()) showMessage(emptyText) else message.visibility = View.GONE
    }

    private fun loadMore() {
        val f = feed ?: return
        if (loadingMore || !f.hasMore) return
        loadingMore = true
        moreJob = scope.launch {
            try {
                val more = withContext(Dispatchers.IO) { f.next() }
                if (feed === f) {
                    val seen = items.map { it.url }.toHashSet()
                    items = items + more.filter { seen.add(it.url) }
                    adapter.submitList(items) { fillScreen() }
                    if (items.isEmpty() && !f.hasMore) showMessage(emptyText)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            } finally {
                if (feed === f) loadingMore = false
            }
        }
    }

    /**
     * Si la lista no llega a desplazarse (pocos resultados tras un filtro), no habría
     * gesto que pidiera la página siguiente: se pide sola, hasta 5 veces por búsqueda.
     */
    private fun fillScreen() {
        val f = feed ?: return
        if (!f.hasMore || loadingMore || autoLoads >= 5) return
        if (list.canScrollVertically(1)) return
        autoLoads++
        loadMore()
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
    }
}
