package com.webgdl.ytclean.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.webgdl.ytclean.R
import com.webgdl.ytclean.data.Library
import com.webgdl.ytclean.data.SearchFilters
import com.webgdl.ytclean.data.Yt
import com.webgdl.ytclean.databinding.ActivityMainBinding
import com.webgdl.ytclean.player.PlaybackManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var search: FeedController
    private lateinit var subs: FeedController
    private var subsLoaded = false
    /** true mientras la pantalla de inicio muestra el historial en vez de resultados. */
    private var showingRecent = true
    /** Filtros de la búsqueda; se conservan entre búsquedas mientras la app está abierta. */
    private var filters = SearchFilters()
    /** Última búsqueda hecha (para recargarla al cambiar un filtro). */
    private var lastQuery = ""
    private lateinit var suggestAdapter: SuggestionAdapter
    private var suggestJob: Job? = null
    /** Sugerencias de YouTube para el texto actual (vacío hasta que llegan). */
    private var suggestions: List<String> = emptyList()
    private var suggestionsFor = ""
    private val closeSuggestions = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            b.searchInput.clearFocus()
            hideSuggestions()
        }
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        search = FeedController(lifecycleScope, b.list, b.progress, b.message, getString(R.string.no_results))
        subs = FeedController(lifecycleScope, b.subsList, b.subsProgress, b.subsMessage, "Sin novedades.")

        b.toolbar.inflateMenu(R.menu.main)
        b.toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.action_settings -> startActivity(Intent(this, SettingsActivity::class.java))
                R.id.action_refresh -> loadSubscriptions()
            }
            true
        }

        b.bottomNav.setOnItemSelectedListener { item ->
            showPane(item.itemId)
            true
        }

        b.searchInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                submit(b.searchInput.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        b.recentAll.setOnClickListener { LibraryListActivity.open(this, LibraryListActivity.MODE_HISTORY) }
        b.recentEnable.setOnClickListener {
            Library(this).keepHistory = true
            showRecent()
        }
        // Al borrar el texto del buscador se vuelve al historial.
        b.searchInput.doAfterTextChanged {
            if (it.isNullOrEmpty() && !showingRecent) showRecent()
            if (b.searchInput.hasFocus()) updateSuggestions(it?.toString().orEmpty())
        }
        setupSuggestions()
        buildFilterChips()

        b.libSaved.setOnClickListener { LibraryListActivity.open(this, LibraryListActivity.MODE_SAVED) }
        b.libHistory.setOnClickListener { LibraryListActivity.open(this, LibraryListActivity.MODE_HISTORY) }
        b.libPlaylists.setOnClickListener { SimpleListActivity.open(this, SimpleListActivity.MODE_PLAYLISTS) }
        b.libChannels.setOnClickListener { SimpleListActivity.open(this, SimpleListActivity.MODE_CHANNELS) }
        b.libDownloads.setOnClickListener { SimpleListActivity.open(this, SimpleListActivity.MODE_DOWNLOADS) }
        b.libNowPlaying.setOnClickListener { startActivity(Intent(this, PlayerActivity::class.java)) }

        // Notificación con controles de reproducción y progreso de descargas (Android 13+).
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        lifecycleScope.launch {
            PlaybackManager.get(this@MainActivity).state.collect { s ->
                b.libNowPlaying.visibility = if (s.current != null) View.VISIBLE else View.GONE
                b.libNowPlaying.text = "Reproduciendo: ${s.current?.title?.ifBlank { "…" } ?: ""}"
            }
        }

        handleIntent(intent)
        if (savedInstanceState == null && intent?.action == Intent.ACTION_MAIN) offerDefaultLinks()
    }

    override fun onResume() {
        super.onResume()
        Yt.hideShorts = Library(this).hideShorts
        // Al volver del reproductor o de Ajustes, el historial puede haber cambiado.
        if (showingRecent) showRecent()
    }

    /** Pantalla de inicio sin búsqueda: últimos vídeos vistos (o cómo activar el historial). */
    private fun showRecent() {
        showingRecent = true
        lastQuery = ""
        b.filterBar.visibility = View.GONE
        search.emptyText = getString(R.string.no_results)
        val lib = Library(this)
        b.recentHeader.visibility = View.VISIBLE
        if (!lib.keepHistory) {
            search.showItems(emptyList())
            b.recentAll.visibility = View.GONE
            b.recentEnable.visibility = View.VISIBLE
            b.message.text = "El historial está desactivado. Actívalo para ver aquí lo último que viste. Solo se guarda en este teléfono."
            return
        }
        b.recentEnable.visibility = View.GONE
        val items = lib.history().take(RECENT_COUNT)
        search.showItems(items)
        b.recentAll.visibility = if (lib.history().size > items.size) View.VISIBLE else View.GONE
        if (items.isEmpty()) b.message.text = getString(R.string.empty_home) + "\n\nAquí verás los últimos vídeos que reproduzcas."
    }

    /** Pasa de historial a resultados. */
    private fun leaveRecent() {
        showingRecent = false
        b.recentHeader.visibility = View.GONE
        b.recentEnable.visibility = View.GONE
        b.filterBar.visibility = View.VISIBLE
    }

    // ---- búsquedas recientes y sugerencias ----

    private fun setupSuggestions() {
        suggestAdapter = SuggestionAdapter(
            onPick = { text ->
                b.searchInput.setText(text)
                submit(text)
            },
            onFill = { text ->
                b.searchInput.setText(text)
                b.searchInput.setSelection(text.length)
            },
            onRemove = { text ->
                MaterialAlertDialogBuilder(this)
                    .setTitle(text)
                    .setMessage("¿Quitar de las búsquedas recientes?")
                    .setPositiveButton("Quitar") { _, _ ->
                        Library(this).removeSearch(text)
                        updateSuggestions(b.searchInput.text?.toString().orEmpty())
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            },
        )
        b.suggestList.layoutManager = LinearLayoutManager(this)
        b.suggestList.adapter = suggestAdapter
        onBackPressedDispatcher.addCallback(this, closeSuggestions)
        b.searchInput.setOnFocusChangeListener { _, focused ->
            if (focused) updateSuggestions(b.searchInput.text?.toString().orEmpty())
        }
        // El panel se cierra cuando el foco sale del buscador y del propio panel (con el
        // D-pad el foco baja a sus filas, y entonces debe seguir abierto).
        b.root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (b.suggestList.visibility != View.VISIBLE) return@addOnGlobalFocusChangeListener
            val inside = now != null && (now === b.searchInput || isInside(now, b.suggestList))
            if (!inside) hideSuggestions()
        }
    }

    /**
     * Con el buscador vacío: búsquedas recientes. Al escribir: las recientes que
     * coinciden y, 250 ms después de la última tecla, las sugerencias de YouTube
     * (si están activadas y el texto no es un enlace).
     */
    private fun updateSuggestions(text: String) {
        val lib = Library(this)
        renderSuggestions(text, lib.searches())
        suggestJob?.cancel()
        val q = text.trim()
        if (q.isEmpty() || !lib.suggestionsOn || looksLikeLink(q) || q == suggestionsFor) return
        suggestJob = lifecycleScope.launch {
            delay(250)
            val list = withContext(Dispatchers.IO) { runCatching { Yt.suggestions(q) }.getOrDefault(emptyList()) }
            if (b.searchInput.text?.toString()?.trim() != q) return@launch
            suggestions = list
            suggestionsFor = q
            renderSuggestions(text, Library(this@MainActivity).searches())
        }
    }

    private fun renderSuggestions(text: String, recents: List<String>) {
        val q = text.trim()
        val fromYoutube = if (q.isNotEmpty() && q == suggestionsFor) suggestions else emptyList()
        var rows = suggestionRows(recents, fromYoutube, q)
        if (q.isEmpty() && rows.isNotEmpty()) rows = listOf(SuggestionRow(getString(R.string.search_recent_title), SuggestionRow.HEADER)) + rows
        suggestAdapter.submitList(rows)
        val show = (b.searchInput.hasFocus() || b.suggestList.hasFocus()) && rows.isNotEmpty()
        setSuggestionsVisible(show)
    }

    /** Con el panel abierto, la lista de vídeos de debajo no recibe el foco del D-pad. */
    private fun setSuggestionsVisible(show: Boolean) {
        b.suggestList.visibility = if (show) View.VISIBLE else View.GONE
        b.list.descendantFocusability = if (show) android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        else android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        closeSuggestions.isEnabled = show
    }

    private fun isInside(view: View, parent: View): Boolean {
        var v: View? = view
        while (v != null) {
            if (v === parent) return true
            v = v.parent as? View
        }
        return false
    }

    private fun hideSuggestions() {
        suggestJob?.cancel()
        setSuggestionsVisible(false)
    }

    // ---- filtros ----

    private fun buildFilterChips() {
        b.filterChips.removeAllViews()
        for (name in SearchFilters.NAMES) {
            val chip = Chip(this).apply {
                isCheckable = true
                isCheckedIconVisible = false
                setOnClickListener { openFilter(name) }
            }
            b.filterChips.addView(chip)
        }
        renderFilterChips()
    }

    private fun renderFilterChips() {
        SearchFilters.NAMES.forEachIndexed { i, name ->
            val chip = b.filterChips.getChildAt(i) as Chip
            chip.text = filters.chipText(name) + " ▾"
            chip.isEnabled = filters.applies(name)
            // Marcado = filtro distinto del normal (se distingue sin abrirlo).
            chip.isChecked = filters.applies(name) && !filters.isDefault(name)
        }
    }

    private fun openFilter(name: String) {
        renderFilterChips()
        val options = SearchFilters.options(name)
        val current = options.indexOfFirst { it.value == filters.value(name) }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(SearchFilters.title(name))
            .setSingleChoiceItems(options.map { it.label }.toTypedArray(), current) { dialog, which ->
                dialog.dismiss()
                val value = options[which].value
                if (value == filters.value(name)) return@setSingleChoiceItems
                filters = filters.with(name, value)
                renderFilterChips()
                if (name == SearchFilters.SORT && value == SearchFilters.SORT_RECENT) {
                    Toast.makeText(this, "YouTube ya no ordena por fecha: se ordenan aquí los resultados más relevantes", Toast.LENGTH_LONG).show()
                }
                if (lastQuery.isNotEmpty() && !showingRecent) startSearch(lastQuery)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Busca con los filtros actuales. */
    private fun startSearch(query: String) {
        lastQuery = query
        leaveRecent()
        hideSuggestions()
        val summary = filters.summary()
        search.emptyText = if (summary.isEmpty() || filters.isDefault) getString(R.string.no_results)
        else "No se encontró nada con estos filtros ($summary). Prueba a cambiarlos."
        search.show(Yt.search(query, filters))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun showPane(id: Int) {
        b.paneHome.visibility = if (id == R.id.nav_home) View.VISIBLE else View.GONE
        b.paneSubs.visibility = if (id == R.id.nav_subs) View.VISIBLE else View.GONE
        b.paneLibrary.visibility = if (id == R.id.nav_library) View.VISIBLE else View.GONE
        b.toolbar.menu.findItem(R.id.action_refresh)?.isVisible = id == R.id.nav_subs
        b.toolbar.title = when (id) {
            R.id.nav_subs -> "Suscripciones"
            R.id.nav_library -> "Biblioteca"
            else -> getString(R.string.app_name)
        }
        if (id == R.id.nav_subs && !subsLoaded) loadSubscriptions()
    }

    private fun loadSubscriptions() {
        val channels = Library(this).subscriptions()
        if (channels.isEmpty()) {
            subs.showItems(emptyList())
            b.subsMessage.text = "Aún no sigues ningún canal. Abre un canal y pulsa «Suscribirse»: se guarda solo en este teléfono, sin cuenta."
            b.subsMessage.visibility = View.VISIBLE
            return
        }
        subsLoaded = true
        b.subsProgress.visibility = View.VISIBLE
        b.subsMessage.visibility = View.GONE
        lifecycleScope.launch {
            try {
                val (items, failed) = Yt.subscriptionFeed(channels.map { it.url })
                subs.showItems(items)
                if (failed > 0) {
                    Toast.makeText(this@MainActivity, "No se pudieron cargar $failed de ${channels.size} canales", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                b.subsMessage.text = errorMessage(e)
                b.subsMessage.visibility = View.VISIBLE
            } finally {
                b.subsProgress.visibility = View.GONE
            }
        }
    }

    /** Enlaces compartidos o abiertos con la app. */
    private fun handleIntent(intent: Intent?) {
        val raw = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text -> firstUrl(text) ?: text.trim().ifBlank { null }?.also { runSearch(it); return } }
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        val url = YoutubeLinks.normalize(raw)
        if (openYoutubeLink(this, url)) return
        YoutubeLinks.searchQuery(url)?.let { runSearch(it); return }
        // Otras páginas de YouTube (inicio, tendencias…): se queda en la portada de YT Clean.
        if (!YoutubeLinks.isYoutubeHost(url)) {
            Toast.makeText(this, "Ese enlace no es de YouTube", Toast.LENGTH_LONG).show()
        }
    }

    /** Busca un texto (enlaces de búsqueda o texto compartido sin enlace). */
    private fun runSearch(query: String) {
        b.bottomNav.selectedItemId = R.id.nav_home
        b.searchInput.setText(query)
        b.searchInput.clearFocus()
        Library(this).addSearch(query)
        startSearch(query)
    }

    /**
     * Una sola vez (Android 12+): ofrece activar YT Clean para abrir los enlaces de YouTube,
     * que Android no permite activar desde la propia app.
     */
    private fun offerDefaultLinks() {
        val prefs = getSharedPreferences(Library.NAME, MODE_PRIVATE)
        if (prefs.getBoolean("links_offered", false)) return
        val status = YoutubeLinks.defaultStatus(this) ?: return
        if (status.first >= status.second) return
        prefs.edit().putBoolean("links_offered", true).apply()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Abrir enlaces de YouTube con YT Clean")
            .setMessage("Para que los enlaces de YouTube (de WhatsApp, el navegador, etc.) se abran aquí sin preguntar, Android pide activarlo una vez en sus ajustes.\n\n" + YoutubeLinks.instructions() + "\n\nTambién está en Ajustes → Enlaces de YouTube.")
            .setPositiveButton("Activar") { _, _ -> YoutubeLinks.openSettings(this) }
            .setNegativeButton("Ahora no", null)
            .show()
    }

    private fun submit(raw: String) {
        val query = raw.trim()
        if (query.isEmpty()) return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(b.searchInput.windowToken, 0)
        b.searchInput.clearFocus()
        val url = firstUrl(query)?.let { YoutubeLinks.normalize(it) }
        if (url != null && openYoutubeLink(this, url)) return
        url?.let { YoutubeLinks.searchQuery(it) }?.let { runSearch(it); return }
        Library(this).addSearch(query)
        startSearch(query)
    }

    private companion object {
        /** Vídeos del historial en la pantalla de inicio (el resto, en «Ver todo»). */
        const val RECENT_COUNT = 30
    }
}
