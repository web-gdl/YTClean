package com.webgdl.ytclean.data

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs

/** Vídeo en una lista (búsqueda, canal, guardados). */
data class VideoItem(
    val url: String,
    val title: String = "",
    val channel: String = "",
    val channelUrl: String? = null,
    val thumbnail: String? = null,
    val durationSeconds: Long = -1,
    val views: Long = -1,
    val uploaded: String? = null,
    val isLive: Boolean = false,
    val isShort: Boolean = false,
    /** Fecha de publicación (ms) cuando se conoce; para ordenar el feed. */
    val uploadedAt: Long = -1,
    /** [KIND_VIDEO], [KIND_CHANNEL] o [KIND_PLAYLIST] (canales y listas solo aparecen en búsquedas). */
    val kind: String = KIND_VIDEO,
    /** Vídeos de una lista o suscriptores de un canal; -1 si no se conoce. */
    val count: Long = -1,
) {
    companion object {
        const val KIND_VIDEO = "video"
        const val KIND_CHANNEL = "channel"
        const val KIND_PLAYLIST = "playlist"
    }
}

/** Fuente paginada de vídeos. */
interface Feed {
    val hasMore: Boolean
    /** Primera página (llamar en un hilo de fondo). */
    fun first(): List<VideoItem>
    /** Página siguiente o lista vacía si no hay más. */
    fun next(): List<VideoItem>
}

object Yt {
    val service: StreamingService get() = ServiceList.YouTube

    fun isVideoUrl(url: String): Boolean = runCatching { service.streamLHFactory.acceptUrl(url) }.getOrDefault(false)
    fun isChannelUrl(url: String): Boolean = runCatching { service.channelLHFactory.acceptUrl(url) }.getOrDefault(false)
    fun isPlaylistUrl(url: String): Boolean = runCatching { service.playlistLHFactory.acceptUrl(url) }.getOrDefault(false)

    fun stream(url: String): StreamInfo = StreamInfo.getInfo(service, url)

    /** País del teléfono, o EE. UU. si el sistema no indica ninguno. */
    fun deviceCountry(): String = java.util.Locale.getDefault().country.ifBlank { "US" }

    /**
     * País del contenido: decide qué resultados y en qué idioma muestra YouTube
     * (como la opción «Región» de LibreTube). Vacío = el país del teléfono.
     */
    fun applyRegion(code: String) {
        org.schabi.newpipe.extractor.NewPipe.setPreferredContentCountry(
            org.schabi.newpipe.extractor.localization.ContentCountry(code.ifBlank { deviceCountry() }),
        )
    }

    /** Países que admite YouTube, como (código, nombre en el idioma del teléfono), ordenados por nombre. */
    fun supportedCountries(): List<Pair<String, String>> {
        val locale = java.util.Locale.getDefault()
        return service.supportedCountries.map { it.countryCode }
            .distinct()
            .map { it to java.util.Locale("", it).getDisplayCountry(locale).ifBlank { it } }
            .sortedBy { it.second.lowercase(locale) }
    }

    fun videoId(url: String): String? = runCatching { service.streamLHFactory.getId(url) }.getOrNull()

    /** Si se activan en Ajustes, se ocultan los Shorts de todas las listas. */
    @Volatile
    var hideShorts: Boolean = true

    /**
     * Novedades de los canales suscritos: la pestaña «Vídeos» de cada canal (no
     * incluye Shorts), en paralelo con un máximo de 4 peticiones a la vez.
     */
    suspend fun subscriptionFeed(channelUrls: List<String>): Pair<List<VideoItem>, Int> = coroutineScope {
        val io = Dispatchers.IO.limitedParallelism(4)
        val results = channelUrls.map { url ->
            async(io) {
                runCatching {
                    val id = service.channelLHFactory.getId(url)
                    val extractor = service.getChannelTabExtractorFromId(id, ChannelTabs.VIDEOS)
                    extractor.fetchPage()
                    toItems(ChannelTabInfo.getInfo(extractor).relatedItems).take(15)
                }
            }
        }.awaitAll()
        val failed = results.count { it.isFailure }
        val items = results.flatMap { it.getOrDefault(emptyList()) }
            .distinctBy { it.url }
            .sortedByDescending { it.uploadedAt }
            .take(300)
        items to failed
    }

    fun search(query: String): Feed = SearchFeed(query)

    /** Búsqueda con filtros (orden, fecha, tipo, duración); ver [SearchFilters]. */
    fun search(query: String, filters: SearchFilters): Feed = FilteredSearchFeed(query, filters)

    /**
     * Sugerencias de YouTube para un texto a medio escribir (máx. 8, sin repetir el
     * propio texto). Solo se piden si están activadas en Ajustes.
     */
    fun suggestions(query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val seen = hashSetOf(q.lowercase())
        return service.suggestionExtractor.suggestionList(q)
            .map { it.trim() }
            .filter { it.isNotEmpty() && seen.add(it.lowercase()) }
            .take(8)
    }

    fun channel(url: String): Pair<ChannelInfo, Feed> {
        val info = ChannelInfo.getInfo(service, url)
        val tab = info.tabs.firstOrNull { it.contentFilters.contains(ChannelTabs.VIDEOS) } ?: info.tabs.firstOrNull()
        return info to (if (tab != null) ChannelTabFeed(tab) else EmptyFeed)
    }

    fun playlist(url: String): Pair<PlaylistInfo, Feed> {
        val info = PlaylistInfo.getInfo(service, url)
        return info to PlaylistFeed(info)
    }

    /** Todos los vídeos de una lista de YouTube (hasta [max]), para descargarla entera. */
    fun playlistAll(url: String, max: Int = 1000): List<VideoItem> {
        val feed = PlaylistFeed(PlaylistInfo.getInfo(service, url))
        val all = feed.first().toMutableList()
        while (feed.hasMore && all.size < max) all += feed.next()
        return all.distinctBy { it.url }.take(max)
    }

    fun bestImage(images: List<Image>, targetHeight: Int = 360): String? =
        images.minByOrNull { abs((if (it.height > 0) it.height else targetHeight) - targetHeight) }?.url

    /** Vídeos, canales y listas de una búsqueda (los Shorts, según el ajuste). */
    fun toSearchItems(items: List<InfoItem>): List<VideoItem> = items.mapNotNull { item ->
        when (item) {
            is StreamInfoItem -> toItems(listOf(item)).firstOrNull()
            is ChannelInfoItem -> VideoItem(
                url = item.url,
                title = item.name,
                thumbnail = bestImage(item.thumbnails, 176),
                count = item.subscriberCount,
                kind = VideoItem.KIND_CHANNEL,
            )
            // Las mezclas automáticas (list=RD…) no son listas de verdad: cambian en cada visita.
            is PlaylistInfoItem -> if (item.url.contains("list=RD")) null else VideoItem(
                url = item.url,
                title = item.name,
                channel = item.uploaderName ?: "",
                channelUrl = item.uploaderUrl,
                thumbnail = bestImage(item.thumbnails),
                count = item.streamCount,
                kind = VideoItem.KIND_PLAYLIST,
            )
            else -> null
        }
    }

    fun toItems(items: List<InfoItem>): List<VideoItem> = items.filterIsInstance<StreamInfoItem>().map { s ->
        val short = s.isShortFormContent || s.url.contains("/shorts/")
        VideoItem(
            url = s.url,
            title = s.name,
            channel = s.uploaderName ?: "",
            channelUrl = s.uploaderUrl,
            thumbnail = bestImage(s.thumbnails),
            durationSeconds = s.duration,
            views = s.viewCount,
            uploaded = s.textualUploadDate,
            isLive = s.streamType == StreamType.LIVE_STREAM || s.streamType == StreamType.AUDIO_LIVE_STREAM,
            isShort = short,
            uploadedAt = runCatching { s.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() }.getOrNull() ?: -1,
        )
    }.filter { !(hideShorts && it.isShort) }

    private object EmptyFeed : Feed {
        override val hasMore = false
        override fun first() = emptyList<VideoItem>()
        override fun next() = emptyList<VideoItem>()
    }

    private class SearchFeed(query: String) : Feed {
        private val handler: SearchQueryHandler = service.searchQHFactory
            .fromQuery(query, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        private var page: Page? = null
        override val hasMore get() = Page.isValid(page)

        override fun first(): List<VideoItem> {
            val info = SearchInfo.getInfo(service, handler)
            page = info.nextPage
            return toItems(info.relatedItems)
        }

        override fun next(): List<VideoItem> {
            val p = page ?: return emptyList()
            val more = SearchInfo.getMoreItems(service, handler, p)
            page = more.nextPage
            return toItems(more.items)
        }
    }

    /**
     * Búsqueda con el campo `params` de [SearchFilters] (NewPipeExtractor solo
     * admite el tipo). Con «Más recientes» se leen 3 páginas y se ordenan aquí,
     * porque YouTube ya no ordena por fecha. Cada página se vuelve a filtrar por
     * tipo y fecha; si queda casi vacía se pide la siguiente (hasta 4).
     */
    private class FilteredSearchFeed(private val query: String, filters: SearchFilters) : Feed {
        private val filters = filters.normalized()
        private var token: String? = null
        private var started = false
        override val hasMore get() = !started || token != null

        override fun first(): List<VideoItem> {
            started = true
            val (items, next) = YtSearchRequest.first(query, filters.params())
            token = next
            var out = keep(items)
            if (filters.sortsByAge) {
                var pages = 1
                while (token != null && pages < 3) {
                    out = out + keep(page())
                    pages++
                }
                // Sin más páginas: las siguientes romperían el orden por fecha.
                token = null
                return SearchFilters.sortByAge(out.distinctBy { it.url })
            }
            return fill(out)
        }

        override fun next(): List<VideoItem> {
            if (token == null) return emptyList()
            return fill(keep(page()))
        }

        private fun page(): List<VideoItem> {
            val t = token ?: return emptyList()
            val (items, next) = YtSearchRequest.more(t)
            token = next
            return items
        }

        /** Si el filtro propio deja la página casi vacía, se piden más (hasta 4 en total). */
        private fun fill(start: List<VideoItem>): List<VideoItem> {
            var out = start
            var extra = 0
            while (out.size < 6 && token != null && extra < 3) {
                out = out + keep(page())
                extra++
            }
            return out
        }

        private fun keep(items: List<VideoItem>) = SearchFilters.filterResults(items, filters, System.currentTimeMillis())
    }

    private class PlaylistFeed(private val info: PlaylistInfo) : Feed {
        private var page: Page? = null
        override val hasMore get() = Page.isValid(page)

        override fun first(): List<VideoItem> {
            page = info.nextPage
            return toItems(info.relatedItems)
        }

        override fun next(): List<VideoItem> {
            val p = page ?: return emptyList()
            val more = PlaylistInfo.getMoreItems(service, info.url, p)
            page = more.nextPage
            return toItems(more.items)
        }
    }

    private class ChannelTabFeed(private val tab: ListLinkHandler) : Feed {
        private var page: Page? = null
        override val hasMore get() = Page.isValid(page)

        override fun first(): List<VideoItem> {
            val info = ChannelTabInfo.getInfo(service, tab)
            page = info.nextPage
            return toItems(info.relatedItems)
        }

        override fun next(): List<VideoItem> {
            val p = page ?: return emptyList()
            val more = ChannelTabInfo.getMoreItems(service, tab, p)
            page = more.nextPage
            return toItems(more.items)
        }
    }
}
