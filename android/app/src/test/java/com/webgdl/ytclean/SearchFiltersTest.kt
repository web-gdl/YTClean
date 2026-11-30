package com.webgdl.ytclean

import com.webgdl.ytclean.data.SearchFilters
import com.webgdl.ytclean.data.SearchFilters.Companion.SORT_RECENT
import com.webgdl.ytclean.data.SearchFilters.Companion.SORT_VIEWS
import com.webgdl.ytclean.data.VideoItem
import com.webgdl.ytclean.ui.SuggestionRow
import com.webgdl.ytclean.ui.looksLikeLink
import com.webgdl.ytclean.ui.suggestionRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Los valores esperados de `params` son los que comprueba cada semana contra
 * YouTube real la prueba de contrato del canal de Roku (RokuYTclean, tests/live).
 */
class SearchFiltersTest {
    private fun p(f: SearchFilters) = f.params()

    @Test fun paramsMatchYoutube() {
        assertEquals("EgIQAQ%3D%3D", p(SearchFilters()))
        assertEquals("CAMSAhAB", p(SearchFilters(sort = SORT_VIEWS)))
        assertEquals("EgQIARAB", p(SearchFilters(date = 1)))
        assertEquals("EgQIAhAB", p(SearchFilters(date = 2)))
        assertEquals("EgQIAxAB", p(SearchFilters(date = 3)))
        assertEquals("EgQIBBAB", p(SearchFilters(date = 4)))
        assertEquals("EgQIBRAB", p(SearchFilters(date = 5)))
        assertEquals("EgQQARgB", p(SearchFilters(duration = 1)))
        assertEquals("EgQQARgD", p(SearchFilters(duration = 3)))
        assertEquals("EgQQARgC", p(SearchFilters(duration = 2)))
        assertEquals("EgQQAUAB", p(SearchFilters(type = "live")))
        assertEquals("EgIQAg%3D%3D", p(SearchFilters(type = "channel")))
        assertEquals("EgIQAw%3D%3D", p(SearchFilters(type = "playlist")))
        assertEquals("CAMSBggEEAEYAw%3D%3D", p(SearchFilters(sort = SORT_VIEWS, date = 4, duration = 3)))
        assertEquals("EgYIAhABQAE%3D", p(SearchFilters(type = "live", date = 2)))
    }

    @Test fun recentIsSortedLocally() {
        assertEquals("EgIQAQ%3D%3D", p(SearchFilters(sort = SORT_RECENT)))
        assertEquals("EgQIAxAB", p(SearchFilters(sort = SORT_RECENT, date = 3)))
        assertTrue(SearchFilters(sort = SORT_RECENT).sortsByAge)
        assertFalse(SearchFilters(sort = SORT_VIEWS).sortsByAge)
    }

    @Test fun channelsAndListsIgnoreVideoFilters() {
        assertEquals("EgIQAg%3D%3D", p(SearchFilters(type = "channel", sort = SORT_VIEWS, date = 2, duration = 1)))
        assertFalse(SearchFilters(type = "playlist").applies(SearchFilters.DATE))
        assertTrue(SearchFilters(type = "video").applies(SearchFilters.DATE))
        assertTrue(SearchFilters(type = "channel").applies(SearchFilters.TYPE))
        assertFalse(SearchFilters(type = "channel", sort = SORT_RECENT).sortsByAge)
    }

    @Test fun base64() {
        assertEquals("", SearchFilters.base64(emptyList()))
        assertEquals("Zg==", SearchFilters.base64(listOf(102)))
        assertEquals("Zm8=", SearchFilters.base64(listOf(102, 111)))
        assertEquals("Zm9v", SearchFilters.base64(listOf(102, 111, 111)))
        assertEquals("Zm9vYmFy", SearchFilters.base64("foobar".map { it.code }))
        assertEquals("//79", SearchFilters.base64(listOf(255, 254, 253)))
    }

    @Test fun texts() {
        assertEquals("Ordenar: Relevancia", SearchFilters().chipText(SearchFilters.SORT))
        assertEquals("Ordenar: Más recientes", SearchFilters(sort = SORT_RECENT).chipText(SearchFilters.SORT))
        assertEquals("Duración: 4-20 min", SearchFilters(duration = 3).chipText(SearchFilters.DURATION))
        assertEquals("", SearchFilters().summary())
        assertEquals("En directo · Más vistos primero · Hoy", SearchFilters(sort = SORT_VIEWS, date = 2, type = "live").summary())
        assertTrue(SearchFilters().isDefault)
        assertFalse(SearchFilters(sort = SORT_VIEWS).isDefault(SearchFilters.SORT))
    }

    @Test fun dateGuard() {
        val now = 1_000_000_000_000L
        val h = 3_600_000L
        assertTrue(SearchFilters(date = 1).keepByDate(now - h, now))
        assertFalse(SearchFilters(date = 1).keepByDate(now - 2 * h, now))
        assertTrue(SearchFilters(date = 2).keepByDate(now - 23 * h, now))
        assertFalse(SearchFilters(date = 2).keepByDate(now - 48 * h, now))
        assertFalse(SearchFilters(date = 4).keepByDate(now - 60 * 24 * h, now))
        assertTrue(SearchFilters(date = 1).keepByDate(-1, now))
        assertTrue(SearchFilters().keepByDate(now - 9000 * 24 * h, now))
    }

    @Test fun filterAndSort() {
        val now = 1_000_000_000_000L
        val h = 3_600_000L
        val items = listOf(
            VideoItem("a", uploadedAt = now - h),
            VideoItem("b", uploadedAt = now - 12 * h),
            VideoItem("c", kind = VideoItem.KIND_CHANNEL),
            VideoItem("d"),
            VideoItem("e", isLive = true),
            VideoItem("f", kind = VideoItem.KIND_PLAYLIST),
        )
        assertEquals(listOf("a", "d", "e"), SearchFilters.filterResults(items, SearchFilters(date = 1), now).map { it.url })
        assertEquals(listOf("c"), SearchFilters.filterResults(items, SearchFilters(type = "channel"), now).map { it.url })
        assertEquals(listOf("f"), SearchFilters.filterResults(items, SearchFilters(type = "playlist"), now).map { it.url })
        assertEquals(listOf("e"), SearchFilters.filterResults(items, SearchFilters(type = "live"), now).map { it.url })
        assertEquals(4, SearchFilters.filterResults(items, SearchFilters(), now).size)
        val sorted = SearchFilters.sortByAge(listOf(
            VideoItem("old", uploadedAt = now - 100 * h),
            VideoItem("none"),
            VideoItem("new", uploadedAt = now - h),
        ))
        assertEquals(listOf("new", "old", "none"), sorted.map { it.url })
    }

    @Test fun suggestionList() {
        val recents = listOf("Pan casero", "recetas de pasta", "pan de muerto", "guitarra", "panqueques", "el pan")
        val empty = suggestionRows(recents, emptyList(), "")
        assertEquals(6, empty.size)
        assertTrue(empty.all { it.kind == SuggestionRow.RECENT })
        val rows = suggestionRows(recents, listOf("pan casero", "pan dulce", "Pan de Muerto", "panadería"), "pan")
        assertEquals(listOf("Pan casero", "pan de muerto", "panqueques", "pan dulce", "panadería"), rows.map { it.text })
        assertEquals(SuggestionRow.SUGGEST, rows[3].kind)
        assertEquals("el pan", suggestionRows(recents, emptyList(), "el p")[0].text)
        assertEquals(2, suggestionRows(emptyList(), listOf("a", "b", "c"), "x", max = 2).size)
        assertEquals(1, suggestionRows(listOf("a", "A"), emptyList(), "").size)
        assertEquals(0, suggestionRows(emptyList(), listOf("pan"), "pan").size)
    }

    @Test fun links() {
        assertTrue(looksLikeLink("https://youtu.be/dQw4w9WgXcQ"))
        assertTrue(looksLikeLink("youtube.com/watch?v=x"))
        assertFalse(looksLikeLink("pan casero"))
    }
}
