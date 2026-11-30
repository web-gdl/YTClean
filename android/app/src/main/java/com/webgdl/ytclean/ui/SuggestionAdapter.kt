package com.webgdl.ytclean.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.webgdl.ytclean.R
import com.webgdl.ytclean.databinding.ItemSuggestionBinding

/** Fila bajo el buscador: una búsqueda reciente, una sugerencia de YouTube o un encabezado. */
data class SuggestionRow(val text: String, val kind: Int) {
    companion object {
        const val RECENT = 0
        const val SUGGEST = 1
        const val HEADER = 2
    }
}

class SuggestionAdapter(
    private val onPick: (String) -> Unit,
    private val onFill: (String) -> Unit,
    private val onRemove: (String) -> Unit,
) : ListAdapter<SuggestionRow, RecyclerView.ViewHolder>(Diff) {

    private class Row(val b: ItemSuggestionBinding) : RecyclerView.ViewHolder(b.root)
    private class Header(val view: TextView) : RecyclerView.ViewHolder(view)

    override fun getItemViewType(position: Int) = if (getItem(position).kind == SuggestionRow.HEADER) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == 1) {
            val ctx = parent.context
            val view = TextView(ctx).apply {
                val pad = (16 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad / 2, pad, pad / 4)
                setTextColor(ContextCompat.getColor(ctx, R.color.fg_muted))
                textSize = 13f
            }
            return Header(view)
        }
        val b = ItemSuggestionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        val tint = ColorStateList.valueOf(ContextCompat.getColor(parent.context, R.color.fg_muted))
        ImageViewCompat.setImageTintList(b.icon, tint)
        ImageViewCompat.setImageTintList(b.fill, tint)
        return Row(b)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = getItem(position)
        if (holder is Header) {
            holder.view.text = row.text
            return
        }
        val b = (holder as Row).b
        b.text.text = row.text
        val recent = row.kind == SuggestionRow.RECENT
        b.icon.setImageResource(if (recent) R.drawable.ic_history else R.drawable.ic_nav_search)
        b.root.setOnClickListener { onPick(row.text) }
        b.fill.setOnClickListener { onFill(row.text) }
        b.root.setOnLongClickListener {
            if (recent) onRemove(row.text)
            recent
        }
    }

    private object Diff : DiffUtil.ItemCallback<SuggestionRow>() {
        override fun areItemsTheSame(a: SuggestionRow, b: SuggestionRow) = a == b
        override fun areContentsTheSame(a: SuggestionRow, b: SuggestionRow) = a == b
    }
}

/**
 * Filas a mostrar: con el buscador vacío, las búsquedas recientes; mientras se
 * escribe, las recientes que coinciden (máx. 3) y después las sugerencias, sin repetir.
 */
fun suggestionRows(recents: List<String>, suggestions: List<String>, typed: String, max: Int = 12): List<SuggestionRow> {
    val q = typed.trim().lowercase()
    val rows = mutableListOf<SuggestionRow>()
    val seen = hashSetOf<String>()
    if (q.isEmpty()) {
        for (r in recents) if (rows.size < max && seen.add(r.lowercase())) rows += SuggestionRow(r, SuggestionRow.RECENT)
        return rows
    }
    val matching = recents.filter { it.lowercase().startsWith(q) } + recents.filter { !it.lowercase().startsWith(q) && it.lowercase().contains(q) }
    for (r in matching) if (rows.size < 3 && seen.add(r.lowercase())) rows += SuggestionRow(r, SuggestionRow.RECENT)
    for (s in suggestions) if (rows.size < max && s.lowercase() != q && seen.add(s.lowercase())) rows += SuggestionRow(s, SuggestionRow.SUGGEST)
    return rows
}

/** Lo que parece un enlace o un ID no se envía a las sugerencias. */
fun looksLikeLink(text: String): Boolean {
    val t = text.trim().lowercase()
    return t.contains("http") || t.contains("youtu") || t.contains("/") || t.contains("www.")
}
