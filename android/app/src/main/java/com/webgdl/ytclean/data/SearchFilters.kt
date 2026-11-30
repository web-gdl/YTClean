package com.webgdl.ytclean.data

/**
 * Filtros de la búsqueda. Los valores de [params] son los mismos que usa
 * youtube.com en el campo `params` de /youtubei/v1/search (un protobuf en
 * Base64) y están comprobados contra YouTube real en la prueba de contrato del
 * canal de Roku (web-gdl/RokuYTclean, tests/live).
 *
 * - Campo 1, orden: 3 = más vistos. YouTube retiró el orden por fecha (2) en
 *   2025, así que «Más recientes» ([SORT_RECENT]) se ordena en el teléfono.
 * - Campo 2, filtros: 1 fecha (1 última hora … 5 este año), 2 tipo (1 vídeo,
 *   2 canal, 3 lista), 3 duración (1 < 4 min, 3 4-20 min, 2 > 20 min),
 *   8 en directo.
 */
data class SearchFilters(
    val sort: Int = SORT_RELEVANCE,
    val date: Int = 0,
    val type: String = TYPE_VIDEO,
    val duration: Int = 0,
) {
    /** Canales y listas no admiten orden, fecha ni duración. */
    fun normalized(): SearchFilters =
        if (type == TYPE_CHANNEL || type == TYPE_PLAYLIST) copy(sort = SORT_RELEVANCE, date = 0, duration = 0)
        else this

    val isDefault: Boolean get() = this == SearchFilters()

    /** Ordena en el teléfono por fecha de publicación. */
    val sortsByAge: Boolean get() = normalized().sort == SORT_RECENT

    fun applies(name: String): Boolean = when (name) {
        DATE, DURATION, SORT -> type != TYPE_CHANNEL && type != TYPE_PLAYLIST
        else -> true
    }

    fun value(name: String): Any = when (name) {
        SORT -> sort
        DATE -> date
        TYPE -> type
        else -> duration
    }

    fun with(name: String, value: Any): SearchFilters = when (name) {
        SORT -> copy(sort = value as Int)
        DATE -> copy(date = value as Int)
        TYPE -> copy(type = value as String)
        else -> copy(duration = value as Int)
    }

    fun isDefault(name: String): Boolean = value(name) == SearchFilters().value(name)

    /** «Ordenar: Relevancia», para el chip. */
    fun chipText(name: String): String {
        val option = options(name).firstOrNull { it.value == value(name) } ?: options(name).first()
        return title(name) + ": " + option.short
    }

    /** Bytes del protobuf (antes de Base64). */
    fun paramBytes(): List<Int> {
        val f = normalized()
        val inner = mutableListOf<Int>()
        if (f.date in 1..5) inner += listOf(8, f.date)
        val typeCode = when (f.type) {
            TYPE_CHANNEL -> 2
            TYPE_PLAYLIST -> 3
            else -> 1
        }
        inner += listOf(16, typeCode)
        if (f.duration in 1..3) inner += listOf(24, f.duration)
        if (f.type == TYPE_LIVE) inner += listOf(64, 1)
        val bytes = mutableListOf<Int>()
        if (f.sort == SORT_VIEWS) bytes += listOf(8, 3)
        bytes += listOf(18, inner.size)
        bytes += inner
        return bytes
    }

    /** Valor del campo `params`, con «=» escapado como hace youtube.com. */
    fun params(): String = base64(paramBytes()).replace("=", "%3D")

    /** Resumen legible de los filtros activos («En directo · Más vistos primero · Hoy»). */
    fun summary(): String {
        val f = normalized()
        val parts = mutableListOf<String>()
        if (f.type != TYPE_VIDEO) parts += options(TYPE).first { it.value == f.type }.label
        if (f.sort != SORT_RELEVANCE) parts += options(SORT).first { it.value == f.sort }.label
        if (f.date != 0) parts += options(DATE).first { it.value == f.date }.label
        if (f.duration != 0) parts += options(DURATION).first { it.value == f.duration }.label
        return parts.joinToString(" · ")
    }

    /**
     * true si el resultado cae dentro de la fecha pedida. YouTube deja pasar
     * resultados antiguos en «Última hora» y «Hoy»; los que no tienen fecha
     * conocida (-1) se conservan.
     */
    fun keepByDate(uploadedAt: Long, now: Long): Boolean {
        val limit = DATE_LIMIT_MS[normalized().date] ?: return true
        if (uploadedAt <= 0) return true
        // Margen de 5 min: YouTube redondea las fechas («hace 1 hora»).
        return now - uploadedAt <= limit + 5 * 60_000L
    }

    data class Option(val value: Any, val label: String, val short: String = label)

    companion object {
        const val SORT = "sort"
        const val DATE = "date"
        const val TYPE = "type"
        const val DURATION = "duration"
        val NAMES = listOf(SORT, DATE, TYPE, DURATION)

        const val SORT_RELEVANCE = 0
        const val SORT_VIEWS = 3
        const val SORT_RECENT = 9

        const val TYPE_VIDEO = "video"
        const val TYPE_LIVE = "live"
        const val TYPE_CHANNEL = "channel"
        const val TYPE_PLAYLIST = "playlist"

        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR
        private val DATE_LIMIT_MS = mapOf(1 to HOUR, 2 to DAY, 3 to 7 * DAY, 4 to 31 * DAY, 5 to 366 * DAY)

        fun title(name: String): String = when (name) {
            SORT -> "Ordenar"
            DATE -> "Fecha"
            TYPE -> "Tipo"
            else -> "Duración"
        }

        fun options(name: String): List<Option> = when (name) {
            SORT -> listOf(
                Option(SORT_RELEVANCE, "Relevancia"),
                Option(SORT_VIEWS, "Más vistos primero", "Más vistos"),
                Option(SORT_RECENT, "Más recientes primero", "Más recientes"),
            )
            DATE -> listOf(
                Option(0, "Cualquier fecha", "Cualquiera"),
                Option(1, "Última hora"),
                Option(2, "Hoy"),
                Option(3, "Esta semana"),
                Option(4, "Este mes"),
                Option(5, "Este año"),
            )
            TYPE -> listOf(
                Option(TYPE_VIDEO, "Vídeos"),
                Option(TYPE_LIVE, "En directo"),
                Option(TYPE_CHANNEL, "Canales"),
                Option(TYPE_PLAYLIST, "Listas"),
            )
            else -> listOf(
                Option(0, "Cualquier duración", "Cualquiera"),
                Option(1, "Menos de 4 min", "< 4 min"),
                Option(3, "De 4 a 20 min", "4-20 min"),
                Option(2, "Más de 20 min", "> 20 min"),
            )
        }

        /** Base64 estándar (RFC 4648), sin depender de la versión de Android. */
        fun base64(bytes: List<Int>): String {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            val out = StringBuilder()
            var i = 0
            while (i < bytes.size) {
                val b0 = bytes[i]
                val b1 = if (i + 1 < bytes.size) bytes[i + 1] else 0
                val b2 = if (i + 2 < bytes.size) bytes[i + 2] else 0
                out.append(alphabet[b0 shr 2])
                out.append(alphabet[((b0 and 3) shl 4) or (b1 shr 4)])
                out.append(if (i + 1 < bytes.size) alphabet[((b1 and 15) shl 2) or (b2 shr 6)] else '=')
                out.append(if (i + 2 < bytes.size) alphabet[b2 and 63] else '=')
                i += 3
            }
            return out.toString()
        }

        /** Ordena por fecha (lo más nuevo primero); lo que no tiene fecha va al final. */
        fun sortByAge(items: List<VideoItem>): List<VideoItem> {
            val (known, unknown) = items.partition { it.uploadedAt > 0 }
            return known.sortedByDescending { it.uploadedAt } + unknown
        }

        /** Solo los resultados del tipo pedido y, con fecha, dentro del rango. */
        fun filterResults(items: List<VideoItem>, filters: SearchFilters, now: Long): List<VideoItem> {
            val f = filters.normalized()
            val wanted = when (f.type) {
                TYPE_CHANNEL -> VideoItem.KIND_CHANNEL
                TYPE_PLAYLIST -> VideoItem.KIND_PLAYLIST
                else -> VideoItem.KIND_VIDEO
            }
            return items.filter { item ->
                item.kind == wanted && f.keepByDate(item.uploadedAt, now) && (f.type != TYPE_LIVE || item.isLive)
            }
        }
    }
}
