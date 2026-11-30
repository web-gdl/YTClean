package com.webgdl.ytclean.data

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MultiInfoItemsCollector
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeChannelInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMixOrPlaylistLockupInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubePlaylistInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemLockupExtractor
import java.nio.charset.StandardCharsets

/**
 * Petición de búsqueda a /youtubei/v1/search con un `params` propio (los filtros).
 * Usa las piezas públicas de NewPipeExtractor: el mismo cliente, idioma y país que
 * el resto de la app, y sus lectores de cada tipo de resultado.
 */
internal object YtSearchRequest {
    /** Primera página: resultados y token de la siguiente (o null). */
    fun first(query: String, params: String): Pair<List<VideoItem>, String?> {
        val localization = NewPipe.getPreferredLocalization()
        val body = YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, NewPipe.getPreferredContentCountry())
            .value("query", query)
            .value("params", params)
            .done()
        val json = YoutubeParsingHelper.getJsonPostResponse("search", bytes(body), localization)
        val sections = json.getObject("contents")
            .getObject("twoColumnSearchResultsRenderer")
            .getObject("primaryContents")
            .getObject("sectionListRenderer")
            .getArray("contents")
        return parse(sections)
    }

    /** Página siguiente a partir del token de continuación. */
    fun more(token: String): Pair<List<VideoItem>, String?> {
        val localization = NewPipe.getPreferredLocalization()
        val body = YoutubeParsingHelper.prepareDesktopJsonBuilder(localization, NewPipe.getPreferredContentCountry())
            .value("continuation", token)
            .done()
        val json = YoutubeParsingHelper.getJsonPostResponse("search", bytes(body), localization)
        val sections = json.getArray("onResponseReceivedCommands")
            .getObject(0)
            .getObject("appendContinuationItemsAction")
            .getArray("continuationItems")
        return parse(sections)
    }

    private fun bytes(body: JsonObject) = JsonWriter.string(body).toByteArray(StandardCharsets.UTF_8)

    private fun parse(sections: JsonArray): Pair<List<VideoItem>, String?> {
        val items = mutableListOf<InfoItem>()
        var next: String? = null
        for (section in sections) {
            val s = section as? JsonObject ?: continue
            when {
                s.has("itemSectionRenderer") -> items += collect(s.getObject("itemSectionRenderer").getArray("contents"))
                s.has("continuationItemRenderer") -> next = s.getObject("continuationItemRenderer")
                    .getObject("continuationEndpoint")
                    .getObject("continuationCommand")
                    .getString("token")
                    ?.ifBlank { null }
            }
        }
        return Yt.toSearchItems(items) to next
    }

    private fun collect(contents: JsonArray): List<InfoItem> {
        val service = Yt.service
        val collector = MultiInfoItemsCollector(service.serviceId)
        val timeAgo = service.getTimeAgoParser(NewPipe.getPreferredLocalization())
        for (content in contents) {
            val item = content as? JsonObject ?: continue
            // Cada resultado por separado: uno con un formato nuevo no tira la página.
            runCatching {
                when {
                    item.has("videoRenderer") -> collector.commit(YoutubeStreamInfoItemExtractor(item.getObject("videoRenderer"), timeAgo))
                    item.has("channelRenderer") -> collector.commit(YoutubeChannelInfoItemExtractor(item.getObject("channelRenderer")))
                    item.has("playlistRenderer") -> collector.commit(YoutubePlaylistInfoItemExtractor(item.getObject("playlistRenderer")))
                    item.has("lockupViewModel") -> {
                        val model = item.getObject("lockupViewModel")
                        when (model.getString("contentType")) {
                            "LOCKUP_CONTENT_TYPE_VIDEO" -> collector.commit(YoutubeStreamInfoItemLockupExtractor(model, timeAgo))
                            "LOCKUP_CONTENT_TYPE_PLAYLIST", "LOCKUP_CONTENT_TYPE_PODCAST", "LOCKUP_CONTENT_TYPE_SHOW" ->
                                collector.commit(YoutubeMixOrPlaylistLockupInfoItemExtractor(model))
                        }
                    }
                }
            }
        }
        return collector.items
    }
}
