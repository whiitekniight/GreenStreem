package com.example.greenstreem

import android.content.Context
import android.content.Intent
import android.app.DownloadManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.KeyEvent
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.graphics.Color
import android.content.res.ColorStateList
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.coroutines.coroutineContext
import java.util.Locale

class SearchActivity : AppCompatActivity() {

    private lateinit var etSearch: EditText
    private lateinit var rvResults: RecyclerView
    private val prefs by lazy { getSharedPreferences("iptv_prefs", MODE_PRIVATE) }
    private val db by lazy { AppDatabase.getDatabase(this) }
    
    private val live = SearchSection<Channel>(SearchType.LIVE)
    private val movies = SearchSection<XtreamVodStream>(SearchType.MOVIES)
    private val series = SearchSection<XtreamSeries>(SearchType.SERIES)
    private val programs = SearchSection<ProgramSearchResult>(SearchType.PROGRAMS)
    private val library by lazy {
        when (intent.getStringExtra(EXTRA_LIBRARY)) {
            SearchType.MOVIES.name -> SearchType.MOVIES
            SearchType.SERIES.name -> SearchType.SERIES
            else -> null
        }
    }
    private val recentKey get() = library?.let { "${KEY_RECENT_SEARCHES}_${it.name}" } ?: KEY_RECENT_SEARCHES
    private val sections by lazy {
        listOf(live, programs, movies, series).filter { library == null || it.type == library }
    }
    private val seed by lazy { SearchSeed.take(intent) }
    private val loads = mutableMapOf<SearchType, Job>()
    private val scans = mutableMapOf<SearchType, Job>()
    private var selectedType: SearchType? = null
    private val filters = linkedMapOf<SearchType?, TextView>()
    private var focusWhenReady = false
    private var hasActiveSearch = false
    private var lastSearchQuery = ""
    private var pendingFocusPosition = RecyclerView.NO_POSITION
    private var recentQueries: MutableList<String> = mutableListOf()
    private val searchHandler = Handler(Looper.getMainLooper())
    private var searchRunnable: Runnable? = null
    private val gson = Gson()

    private data class ProgramSearchResult(val channel: Channel, val title: String)

    private val searchAdapter by lazy { GlobalSearchAdapter(
        style = style,
        onRecentClick = { query ->
            etSearch.setText(query)
            etSearch.setSelection(query.length)
            searchRunnable?.let { searchHandler.removeCallbacks(it) }
            performSearch(query, saveQuery = true, focusResults = true)
        },
        onRecentDelete = { query -> deleteRecentQuery(query) },
        onClearRecent = { confirmClearRecentQueries() },
        onChannelClick = { channel -> playChannel(channel) },
        onChannelLongClick = { channel -> showChannelActions(channel) },
        onProgramClick = { result -> playChannel(result.channel) },
        onMovieClick = { movie -> openMovieDetails(movie) },
        onMovieLongClick = { movie -> showMovieActions(movie) },
        onSeriesClick = { series -> openSeries(series) },
        onSeriesLongClick = { series -> showSeriesActions(series) },
        onItemDpad = { position, keyCode -> moveSearchFocus(position, keyCode) }
    ) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        etSearch = findViewById(R.id.etSearch)
        rvResults = findViewById(R.id.rvSearchResults)
        
        selectedType = library ?: savedInstanceState?.getString("search_filter")?.let { name ->
            SearchType.entries.firstOrNull { it.name == name }
        }
        val widthDp = resources.configuration.screenWidthDp
        val spanCount = if (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) 6
        else ((widthDp - 80) / 125).coerceIn(2, 6)
        searchAdapter.spanCount = spanCount
        searchAdapter.liveColumns = if (widthDp >= 700 && spanCount % 2 == 0) 2 else 1
        val layoutManager = GridLayoutManager(this, spanCount)
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return when (searchAdapter.getItemViewType(position)) {
                    GlobalSearchAdapter.TYPE_HEADER,
                    GlobalSearchAdapter.TYPE_RECENT_QUERY,
                    GlobalSearchAdapter.TYPE_RECENT_CLEAR -> layoutManager.spanCount
                    GlobalSearchAdapter.TYPE_CHANNEL,
                    GlobalSearchAdapter.TYPE_PROGRAM -> layoutManager.spanCount / searchAdapter.liveColumns
                    else -> 1
                }
            }
        }
        
        rvResults.layoutManager = layoutManager
        rvResults.adapter = searchAdapter
        rvResults.itemAnimator = null
        rvResults.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        searchAdapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() {
                applyPendingSearchFocus()
            }
        })
        rvResults.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                handleSearchBack()
                true
            } else {
                false
            }
        }

        recentQueries = loadRecentQueries().toMutableList()
        searchAdapter.setRecentQueries(recentQueries)
        setupSearchPanel()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleSearchBack()
            }
        })

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                scheduleSearch(s.toString())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        etSearch.setOnEditorActionListener { _, actionId, event ->
            val enterPressed = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP
            val submitAction = actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_NEXT ||
                actionId == EditorInfo.IME_ACTION_DONE
            if (submitAction || enterPressed) {
                submitSearchFromKeyboard()
                true
            } else {
                false
            }
        }
        etSearch.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN) {
                hideKeyboard()
                if (library != null) {
                    val retry = findViewById<View>(R.id.searchRetry)
                    if (retry.isShown) retry.requestFocus() else focusFirstSearchItem()
                } else filters[selectedType]?.requestFocus()
                true
            } else false
        }
        etSearch.requestFocus()
    }

    private val style by lazy { SearchStyle(this) }

    private fun setupSearchPanel() {
        val wide = resources.configuration.screenWidthDp >= 620
        val surface = findViewById<View>(R.id.searchSurface)
        surface.background = style.panel(.055f, 0)
        if (wide) surface.setPadding(searchDp(26), searchDp(16), searchDp(26), 0)
        findViewById<View>(R.id.searchBanner).background = style.panel(.96f, 14)
        findViewById<View>(R.id.tvSearchTitle).visibility = if (wide) View.VISIBLE else View.GONE
        etSearch.background = style.control(input = true)
        if (library != null) {
            findViewById<TextView>(R.id.tvSearchTitle).text = library?.label
            etSearch.hint = if (library == SearchType.MOVIES) "Search movies" else "Search TV series"
            findViewById<View>(R.id.searchFilterScroll).visibility = View.GONE
        } else if (!wide) etSearch.hint = "Search your library"
        findViewById<ProgressBar>(R.id.searchProgress).indeterminateTintList = ColorStateList.valueOf(style.highlight)
        findViewById<View>(R.id.clearSearch).apply {
            background = style.control()
            setOnClickListener {
                etSearch.requestFocus()
                etSearch.text.clear()
            }
        }
        val retry = findViewById<View>(R.id.searchRetry)
        retry.apply {
            background = style.control(selected = true)
            setOnClickListener {
                etSearch.requestFocus()
                startLoads()
                updateStatus()
            }
        }
        val bar = findViewById<LinearLayout>(R.id.searchFilters)
        if (library == null) for (type in listOf(null) + SearchType.entries) {
            val chip = TextView(this).apply {
                text = type?.label ?: "All"
                textSize = 14f
                gravity = android.view.Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(searchDp(14), 0, searchDp(14), 0)
                isFocusable = true
                style.decorate(this, type, 17)
                setOnClickListener {
                    focusWhenReady = false
                    selectedType = type
                    refreshFilters()
                    renderResults()
                    if (searchAdapter.itemCount > 0) scrollSearchPositionIntoView(0)
                }
                setOnKeyListener { _, key, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    when (key) {
                        KeyEvent.KEYCODE_DPAD_UP -> etSearch.requestFocus()
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (retry.visibility == View.VISIBLE) retry.requestFocus() else focusFirstSearchItem()
                            true
                        }
                        else -> false
                    }
                }
            }
            filters[type] = chip
            bar.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                searchDp(if (wide) 36 else 42)).apply { marginEnd = searchDp(7) })
        }
        refreshFilters()
        updateStatus()
    }

    private fun refreshFilters() {
        filters.forEach { (type, view) ->
            view.isSelected = type == selectedType
            view.background = style.control(selected = view.isSelected)
        }
    }

    private fun updateStatus() {
        val query = etSearch.text.toString().trim()
        val shown = sections.filter { selectedType == null || it.type == selectedType }
        val count = shown.sumOf { it.results.size }
        val pending = shown.filter { it.busy }
        val failed = shown.filter { it.failed }
        val searching = hasActiveSearch && (searchRunnable != null || pending.isNotEmpty())
        val loading = pending.joinToString(", ") { it.type.label }
        val limit = shown.any { it.results.size == 120 }
        val countText = when {
            count == 1 -> "1 result"
            limit -> "$count+ results"
            else -> "$count results"
        }
        val preview = selectedType == null && sections.count { it.results.isNotEmpty() } > 1 &&
            sections.any { it.results.size > searchAdapter.previewSize(it.type) }
        val status = when {
            query.length == 1 -> "Type one more character to search"
            searching && count > 0 -> "$countText   ·   Searching $loading…"
            searching -> if (loading.isEmpty()) "Searching…" else "Searching $loading…"
            hasActiveSearch && preview -> "$countText   ·   Top matches below. Choose a tab for more."
            hasActiveSearch && count > 0 -> countText
            hasActiveSearch && failed.isNotEmpty() -> "Search incomplete"
            hasActiveSearch && library != null -> "No matches in ${library?.label}. Try fewer words."
            hasActiveSearch && selectedType != null -> "No matches in ${selectedType?.label}. Try All."
            hasActiveSearch -> "No matches. Try fewer words or check the spelling."
            pending.isNotEmpty() -> "Loading $loading…"
            else -> "Type a name or part of a title"
        }
        val message = if (failed.isEmpty()) status else status + "   ·   Couldn’t load " +
            failed.joinToString(", ") { it.type.label }
        findViewById<TextView>(R.id.searchStatus).apply { if (text != message) text = message }
        findViewById<View>(R.id.searchProgress).visibility = if (searching || pending.isNotEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.searchRetry).visibility = if (failed.isNotEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.clearSearch).visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("search_filter", selectedType?.name)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        startLoads()
        val query = etSearch.text.toString()
        if (query.trim().length >= 2) performSearch(query, saveQuery = false)
    }

    override fun onStop() {
        searchRunnable?.let(searchHandler::removeCallbacks)
        searchRunnable = null
        loads.values.forEach { it.cancel() }
        loads.clear()
        cancelScans()
        super.onStop()
    }

    private fun startLoads() {
        if (prefs.getString(KEY_PLAYLIST_TYPE, PLAYLIST_TYPE_XTREAM) == PLAYLIST_TYPE_M3U) {
            loadM3u()
            return
        }
        if (XtreamManager.getService() == null) XtreamManager.initFromPrefs(this)
        val service = XtreamManager.getService()
        val seed = this.seed
        val user = XtreamManager.username
        val pass = XtreamManager.password
        if (library == null) launchLoad(live) {
            if (service == null) return@launchLoad false
            loadSearchCatalog(seed?.live?.get(), seed?.completeLive == true,
                { service.getLiveStreams(user, pass, it) }, { service.getLiveCategories(user, pass) },
                { it.streamId }, { it.categoryId }, onGroups = { groups ->
                    val names = groups.associate { it.id to it.name }
                    withContext(Dispatchers.Main) {
                        searchAdapter.liveGroupNames = names
                        searchAdapter.refreshLiveNames()
                    }
                }) { rows ->
                index(live, rows.mapNotNull { stream ->
                    val name = stream.name.orEmpty().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    Channel(stream.streamId.toLong(), name, stream.categoryId.orEmpty(),
                        stream.streamIcon, "", stream.epgId, stream.num)
                }) { it.name }
            }
        }
        if (library == null || library == SearchType.MOVIES) launchLoad(movies) {
            if (service == null) return@launchLoad false
            loadSearchCatalog(seed?.movies?.get(), true,
                { service.getVodStreams(user, pass, it) }, { service.getVodCategories(user, pass) },
                { it.streamId }, { it.categoryId }) { index(movies, it) { row -> row.name } }
        }
        if (library == null || library == SearchType.SERIES) launchLoad(series) {
            if (service == null) return@launchLoad false
            loadSearchCatalog(seed?.series?.get(), true,
                { service.getSeries(user, pass, it) }, { service.getSeriesCategories(user, pass) },
                { it.seriesId }, { it.categoryId }) { index(series, it) { row -> row.name } }
        }
        if (live.loaded) loadPrograms()
        updateStatus()
    }

    private fun launchLoad(section: SearchSection<*>, load: suspend () -> Boolean) {
        if (section.loaded || loads[section.type]?.isActive == true) return
        section.failed = false
        section.batches.clear()
        loads[section.type] = lifecycleScope.launch {
            val ok = try {
                withContext(Dispatchers.IO) { load() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            section.loaded = ok
            section.failed = !ok
            if (section == live) {
                if (prefs.getString(KEY_PLAYLIST_TYPE, PLAYLIST_TYPE_XTREAM) == PLAYLIST_TYPE_M3U) {
                    for (other in listOf(movies, series)) {
                        other.loaded = ok
                        other.failed = !ok
                    }
                }
                if (library == null) loadPrograms()
            }
            if (section.batches.isEmpty()) section.results = emptyList()
            renderResults()
        }
    }

    private suspend fun <T> index(section: SearchSection<T>, rows: List<T>, title: (T) -> String?) {
        if (rows.isEmpty()) return
        val batch = SearchIndex.build(rows, title)
        withContext(Dispatchers.Main) {
            section.batches.add(batch)
            scan(section)
        }
    }

    private fun loadPrograms() {
        val channels = live.batches.toList()
        val complete = !live.failed
        launchLoad(programs) {
            if (channels.isEmpty()) return@launchLoad complete
            val byId = channels.asSequence().flatMap { it.items }.associateBy { it.id.toInt() }
            val rows = ArrayList<ProgramSearchResult>()
            for (entry in db.epgCacheDao().getAll()) {
                coroutineContext.ensureActive()
                val channel = byId[entry.streamId] ?: continue
                val listings = runCatching {
                    gson.fromJson(entry.listingsJson, Array<XtreamEpgListing>::class.java)
                }.getOrNull() ?: continue
                val seen = HashSet<String>()
                for (listing in listings) {
                    val title = DataUtils.decodeBase64(listing?.title).trim()
                    if (title.isNotEmpty() && seen.add(title)) rows.add(ProgramSearchResult(channel, title))
                }
            }
            index(programs, rows) { it.title }
            complete
        }
    }

    private fun loadM3u() {
        if (live.loaded || loads[SearchType.LIVE]?.isActive == true) {
            if (library == null && live.loaded) loadPrograms()
            return
        }
        for (section in listOf(movies, series)) {
            section.failed = false
            section.batches.clear()
        }
        val seed = this.seed
        launchLoad(live) {
            val rows = seed?.m3u?.get()?.takeIf { it.isNotEmpty() } ?: run {
                val url = prefs.getString(KEY_M3U_URL, "").orEmpty()
                URL(url).openConnection().apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                }.getInputStream().use { M3uParser.parse(it) }
            }
            val channels = ArrayList<Channel>()
            val vod = ArrayList<XtreamVodStream>()
            val shows = linkedMapOf<String, XtreamSeries>()
            for (channel in rows) {
                coroutineContext.ensureActive()
                val url = channel.streamUrl
                val name = channel.name
                val group = channel.group
                when {
                    url.contains("/live/", ignoreCase = true) -> channels.add(channel)
                    isM3uMovieEntry(name, group, url) -> if (library != SearchType.SERIES) vod.add(XtreamVodStream(
                        vod.size + 1, name, stableIdForM3uUrl(url), channel.logoUrl, group,
                        url.substringBefore('?').substringAfterLast('.', "").takeIf { it.length in 2..5 }, url))
                    isM3uSeriesEntry(name, group, url) -> if (library != SearchType.MOVIES) {
                        val title = m3uSeriesTitle(name)
                        val key = normalizedSeriesKey(title)
                        if (key.isNotBlank()) shows.getOrPut(key) {
                            XtreamSeries(num = shows.size + 1, name = title, seriesId = -stableIdForM3uUrl(key),
                                cover = channel.logoUrl, categoryId = group)
                        }
                    }
                    else -> channels.add(channel)
                }
            }
            if (library == null) index(live, channels.distinctBy { it.streamUrl }) { it.name }
            index(movies, vod.distinctBy { it.directUrl }) { it.name }
            index(series, shows.values.toList()) { it.name }
            rows.isNotEmpty()
        }
    }

    private fun scheduleSearch(query: String) {
        searchRunnable?.let(searchHandler::removeCallbacks)
        searchRunnable = null
        val trimmed = query.trim()
        if (trimmed == lastSearchQuery && hasActiveSearch) return
        cancelScans()
        focusWhenReady = false
        pendingFocusPosition = RecyclerView.NO_POSITION
        lastSearchQuery = ""
        hasActiveSearch = trimmed.length >= 2
        sections.forEach { it.results = emptyList() }
        if (hasActiveSearch) {
            searchRunnable = Runnable { performSearch(query, saveQuery = false) }
                .also { searchHandler.postDelayed(it, 140L) }
        }
        renderResults()
    }

    private fun submitSearchFromKeyboard() {
        performSearch(etSearch.text.toString(), saveQuery = true, focusResults = true)
        hideKeyboard()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etSearch.windowToken, 0)
    }

    private fun focusFirstSearchItem() {
        val firstPosition = searchAdapter.firstFocusablePosition()
        if (firstPosition == RecyclerView.NO_POSITION) {
            if (hasActiveSearch && sections.any { it.busy && (selectedType == null || it.type == selectedType) }) {
                focusWhenReady = true
                return
            }
            etSearch.requestFocus()
            return
        }
        queueSearchFocus(firstPosition)
    }

    private fun requestSearchItemFocus(position: Int) {
        val itemView = rvResults.findViewHolderForAdapterPosition(position)?.itemView
        if (itemView?.requestFocus() == true) return
        rvResults.postDelayed({
            rvResults.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
        }, 50L)
    }

    private fun moveSearchFocus(position: Int, keyCode: Int): Boolean {
        val target = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> searchAdapter.nextFocusablePosition(position)
            KeyEvent.KEYCODE_DPAD_UP -> searchAdapter.previousFocusablePosition(position)
            else -> RecyclerView.NO_POSITION
        }
        if (target == RecyclerView.NO_POSITION) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                (filters[selectedType] ?: etSearch).requestFocus()
            }
            return true
        }
        focusSearchItem(target)
        return true
    }

    private fun focusSearchItem(position: Int) {
        val itemView = rvResults.findViewHolderForAdapterPosition(position)?.itemView
        if (itemView?.requestFocus() == true) return
        queueSearchFocus(position)
    }

    private fun scrollSearchPositionIntoView(position: Int) {
        val layout = rvResults.layoutManager as? GridLayoutManager ?: return
        val header = searchAdapter.headerPositionFor(position)
        if (position == 0 || position == header + 1) {
            layout.scrollToPositionWithOffset(header.coerceAtLeast(0), 0)
        } else if (position !in layout.findFirstCompletelyVisibleItemPosition()..layout.findLastCompletelyVisibleItemPosition()) {
            layout.scrollToPositionWithOffset(position, rvResults.height / 3)
        }
    }

    private fun cancelScans() {
        scans.values.forEach { it.cancel() }
        scans.clear()
        sections.forEach { it.matching = false }
    }

    private fun performSearch(query: String, saveQuery: Boolean = true, focusResults: Boolean = false) {
        searchRunnable?.let(searchHandler::removeCallbacks)
        searchRunnable = null
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            scheduleSearch(query)
            return
        }
        hasActiveSearch = true
        if (saveQuery) {
            saveRecentQuery(trimmed)
            if (sections.any { it.failed }) startLoads()
        }
        if (focusResults) focusWhenReady = true
        if (lastSearchQuery != trimmed || sections.any { it.batches.isNotEmpty() && it.type !in scans }) {
            cancelScans()
            lastSearchQuery = trimmed
            sections.forEach { scan(it) }
        }
        renderResults()
    }

    private fun <T> scan(section: SearchSection<T>) {
        val query = lastSearchQuery
        if (query.isEmpty() || section.batches.isEmpty() || section.matching) return
        section.matching = true
        scans[section.type] = lifecycleScope.launch {
            val ranker = SearchTitleRanker(query)
            // Coalesce new category batches without restarting work already in progress.
            do {
                val snapshot = section.batches.toList()
                val found = withContext(Dispatchers.Default) {
                    ranker.matches(snapshot, channel = section.type == SearchType.LIVE)
                }
                if (lastSearchQuery != query) return@launch
                section.results = found
                section.matching = section.batches.size != snapshot.size
                renderResults()
            } while (section.matching)
        }
    }

    private fun renderResults() {
        updateStatus()
        if (!hasActiveSearch) {
            searchAdapter.setRecentQueries(recentQueries)
            return
        }
        val anchor = currentSearchFocusAnchor()
        val changed = searchAdapter.setResults(
            visible(live), visible(movies), visible(series), visible(programs), anchor?.key)
        if (focusWhenReady && searchAdapter.hasFocusableItems()) {
            focusWhenReady = false
            focusFirstSearchItem()
        } else if (changed && anchor?.key != null) {
            rvResults.post {
                if (currentSearchFocusAnchor() != null || etSearch.hasFocus() || filters.values.any { it.hasFocus() }) return@post
                val target = searchAdapter.positionForFocusKey(anchor.key)
                if (target != RecyclerView.NO_POSITION) queueSearchFocus(target)
            }
        }
    }

    private fun <T> visible(section: SearchSection<T>): List<T> =
        if (selectedType == null || selectedType == section.type) section.results else emptyList()

    private fun isM3uMovieEntry(name: String, group: String, url: String): Boolean {
        val lowerUrl = url.lowercase(Locale.getDefault())
        val lowerGroup = group.lowercase(Locale.getDefault())
        val lowerName = name.lowercase(Locale.getDefault())
        val extension = lowerUrl.substringBefore('?').substringAfterLast('.', "")
        return "/movie/" in lowerUrl ||
            lowerGroup.startsWith("movie") ||
            lowerGroup.startsWith("vod") ||
            " movie" in lowerGroup ||
            "movies" in lowerGroup ||
            "vod" in lowerGroup ||
            "film" in lowerGroup ||
            "cinema" in lowerGroup ||
            Regex("""\b(19|20)\d{2}\b""").containsMatchIn(lowerName) &&
                extension in setOf("mp4", "mkv", "avi", "mov", "m4v")
    }

    private fun isM3uSeriesEntry(name: String, group: String, url: String): Boolean {
        val lowerUrl = url.lowercase(Locale.getDefault())
        val lowerGroup = group.lowercase(Locale.getDefault())
        val lowerName = name.lowercase(Locale.getDefault())
        val haystack = "$lowerGroup $lowerName"
        return "/series/" in lowerUrl ||
            lowerGroup.startsWith("series") ||
            " series" in lowerGroup ||
            "tv series" in lowerGroup ||
            "tv show" in lowerGroup ||
            "shows" in lowerGroup ||
            "boxset" in lowerGroup ||
            "season" in lowerGroup ||
            Regex("""\bs\s*\d{1,3}\s*e\s*\d{1,3}\b""", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ||
            Regex("""\bseason\s*\d{1,3}.*?\bepisode\s*\d{1,3}\b""", RegexOption.IGNORE_CASE).containsMatchIn(haystack) ||
            Regex("""\b\d{1,3}x\d{1,3}\b""").containsMatchIn(haystack)
    }

    private fun m3uSeriesTitle(rawName: String): String {
        return rawName
            .replace(Regex("""(?i)\s*[-._ ]*\bS\s*\d{1,3}\s*E\s*\d{1,3}\b.*$"""), "")
            .replace(Regex("""(?i)\s*[-._ ]*\bSeason\s*\d{1,3}.*?\bEpisode\s*\d{1,3}\b.*$"""), "")
            .replace(Regex("""(?i)\s*[-._ ]*\b\d{1,3}x\d{1,3}\b.*$"""), "")
            .trim()
            .ifBlank { rawName.trim() }
    }

    private fun normalizedSeriesKey(value: String): String {
        return value
            .lowercase(Locale.getDefault())
            .replace("&", "and")
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
    }

    private fun stableIdForM3uUrl(url: String): Int {
        return ((url.hashCode().toLong() and 0x7fffffffL) + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }


    private data class SearchFocusAnchor(val key: String?, val position: Int)

    private fun currentSearchFocusAnchor(): SearchFocusAnchor? {
        val focused = currentFocus ?: return null
        if (!rvResults.hasFocus() || focused === etSearch) return null
        val holder = rvResults.findContainingViewHolder(focused)
        val position = holder?.bindingAdapterPosition?.takeIf { it != RecyclerView.NO_POSITION } ?: return null
        return SearchFocusAnchor(searchAdapter.focusKeyAt(position), position)
    }

    private fun queueSearchFocus(position: Int) {
        pendingFocusPosition = position
        applyPendingSearchFocus()
    }

    private fun applyPendingSearchFocus() {
        val position = pendingFocusPosition
        if (position == RecyclerView.NO_POSITION) return
        val target = searchAdapter.focusablePositionAtOrAfter(position)
        if (target == RecyclerView.NO_POSITION) {
            pendingFocusPosition = RecyclerView.NO_POSITION
            return
        }
        scrollSearchPositionIntoView(target)
        rvResults.post {
            val itemView = rvResults.findViewHolderForAdapterPosition(target)?.itemView
            if (itemView?.requestFocus() == true) {
                pendingFocusPosition = RecyclerView.NO_POSITION
            } else {
                rvResults.postDelayed({
                    val retryView = rvResults.findViewHolderForAdapterPosition(target)?.itemView
                    if (retryView?.requestFocus() == true) {
                        pendingFocusPosition = RecyclerView.NO_POSITION
                    }
                }, 50L)
            }
        }
    }

    private fun handleSearchBack() {
        val currentQuery = etSearch.text?.toString().orEmpty()
        when {
            currentQuery.isNotBlank() || hasActiveSearch -> {
                searchRunnable?.let { searchHandler.removeCallbacks(it) }
                if (currentQuery.isNotBlank()) {
                    saveRecentQuery(currentQuery)
                }
                etSearch.setText("")
                hasActiveSearch = false
                searchAdapter.setRecentQueries(recentQueries)
                focusFirstSearchItem()
            }
            rvResults.hasFocus() -> etSearch.requestFocus()
            else -> finish()
        }
    }

    private fun loadRecentQueries(): List<String> {
        return prefs.getString(recentKey, "")
            .orEmpty()
            .split("|")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(MAX_RECENT_SEARCHES)
    }

    private fun saveRecentQuery(raw: String) {
        val query = raw.trim()
        if (query.length < 2) return
        val next = mutableListOf<String>()
        next.add(query)
        next.addAll(recentQueries.filterNot { it.equals(query, ignoreCase = true) })
        recentQueries = next.take(MAX_RECENT_SEARCHES).toMutableList()
        prefs.edit().putString(recentKey, recentQueries.joinToString("|")).apply()
        if (!hasActiveSearch) {
            searchAdapter.setRecentQueries(recentQueries)
        }
    }

    private fun deleteRecentQuery(query: String) {
        recentQueries = recentQueries
            .filterNot { it.equals(query, ignoreCase = true) }
            .toMutableList()
        prefs.edit().putString(recentKey, recentQueries.joinToString("|")).apply()
        searchAdapter.setRecentQueries(recentQueries)
        Toast.makeText(this, "Search removed", Toast.LENGTH_SHORT).show()
    }

    private fun confirmClearRecentQueries() {
        AlertDialog.Builder(this)
            .setTitle("Clear recent searches?")
            .setMessage("This removes all saved search history.")
            .setPositiveButton("Clear") { _, _ ->
                recentQueries.clear()
                prefs.edit().remove(recentKey).apply()
                etSearch.setText("")
                hasActiveSearch = false
                searchAdapter.setRecentQueries(recentQueries)
                Toast.makeText(this, "Search history cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun playChannel(channel: Channel) {
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra("play_channel", channel)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(intent)
        finish()
    }

    private fun showChannelActions(channel: Channel) {
        lifecycleScope.launch {
            val isFavorite = withContext(Dispatchers.IO) {
                db.favoriteDao().isFavorite(channel.id.toInt())
            }
            val favoriteLabel = if (isFavorite) "Remove from Favorites" else "Add to Favorites"
            AlertDialog.Builder(this@SearchActivity)
                .setTitle(ChannelNameFormatter.format(this@SearchActivity, channel.name))
                .setItems(arrayOf("Play", favoriteLabel)) { _, which ->
                    when (which) {
                        0 -> playChannel(channel)
                        1 -> toggleFavorite(channel, isFavorite)
                    }
                }
                .show()
        }
    }

    private fun toggleFavorite(channel: Channel, isFavorite: Boolean) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val favorite = Favorite(channel.id.toInt(), channel.name, channel.logoUrl, channel.epgId, channel.group)
                if (isFavorite) db.favoriteDao().delete(favorite) else db.favoriteDao().insert(favorite)
            }
            Toast.makeText(
                this@SearchActivity,
                if (isFavorite) "Removed from Favorites" else "Added to Favorites",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun playMovie(movie: XtreamVodStream) {
        val url = buildMovieUrl(movie)
        if (shouldUseExternalMoviePlayer()) {
            openMovieExternally(url, movie.name)
            return
        }
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra("play_url", url)
        intent.putExtra("media_title", movie.name)
        intent.putExtra("resume_key", "movie_${movie.streamId}")
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(intent)
        finish()
    }

    private fun showMovieActions(movie: XtreamVodStream) {
        val inMyList = movie.streamId in getMyListMovieIds()
        val myListLabel = if (inMyList) "Remove from My List" else "Add to My List"
        AlertDialog.Builder(this)
            .setTitle(movie.name)
            .setItems(arrayOf("Play", "Open in external player", "Download movie", myListLabel)) { _, which ->
                val url = buildMovieUrl(movie)
                when (which) {
                    0 -> playMovie(movie)
                    1 -> openMovieExternally(url, movie.name)
                    2 -> downloadMovie(url, movie.name, movie.containerExtension)
                    3 -> toggleMovieMyList(movie)
                }
            }
            .show()
    }

    private fun buildMovieUrl(movie: XtreamVodStream): String {
        val ext = movie.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4"
        return movie.directUrl ?: "${XtreamManager.baseUrl}/movie/${XtreamManager.username}/${XtreamManager.password}/${movie.streamId}.$ext"
    }

    private fun shouldUseExternalMoviePlayer(): Boolean {
        return getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
            .getString(KEY_MOVIE_PLAYER_MODE, MOVIE_PLAYER_BUILT_IN) == MOVIE_PLAYER_EXTERNAL
    }

    private fun openMovieExternally(url: String, title: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(android.net.Uri.parse(url), "video/*")
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra("title", title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(Intent.createChooser(intent, "Open movie with"))
        finish()
    }

    private fun openSeries(series: XtreamSeries) {
        val intent = Intent(this, SeriesDetailsActivity::class.java)
        intent.putExtra("series_id", series.seriesId)
        intent.putExtra("series_name", series.name)
        intent.putExtra("series_cover", series.cover)
        startActivity(intent)
    }

    private fun showSeriesActions(series: XtreamSeries) {
        val inMyList = series.seriesId in getMyListSeriesIds()
        val myListLabel = if (inMyList) "Remove from My List" else "Add to My List"
        AlertDialog.Builder(this)
            .setTitle(series.name)
            .setItems(arrayOf("Open series", myListLabel)) { _, which ->
                when (which) {
                    0 -> openSeries(series)
                    1 -> toggleSeriesMyList(series)
                }
            }
            .show()
    }

    private fun toggleMovieMyList(movie: XtreamVodStream) {
        val ids = getMyListMovieIds().toMutableSet()
        val added = if (ids.contains(movie.streamId)) {
            ids.remove(movie.streamId)
            false
        } else {
            ids.add(movie.streamId)
            true
        }
        prefs.edit().putString(KEY_MY_LIST_MOVIES, ids.sorted().joinToString(",")).apply()
        Toast.makeText(this, if (added) "Added to My List" else "Removed from My List", Toast.LENGTH_SHORT).show()
    }

    private fun toggleSeriesMyList(series: XtreamSeries) {
        val ids = getMyListSeriesIds().toMutableSet()
        val added = if (ids.contains(series.seriesId)) {
            ids.remove(series.seriesId)
            false
        } else {
            ids.add(series.seriesId)
            true
        }
        prefs.edit().putString(KEY_MY_LIST_SERIES, ids.sorted().joinToString(",")).apply()
        Toast.makeText(this, if (added) "Added to My List" else "Removed from My List", Toast.LENGTH_SHORT).show()
    }

    private fun getMyListMovieIds(): Set<Int> {
        return prefs.getString(KEY_MY_LIST_MOVIES, "")
            .orEmpty()
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
    }

    private fun getMyListSeriesIds(): Set<Int> {
        return prefs.getString(KEY_MY_LIST_SERIES, "")
            .orEmpty()
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
    }

    private fun downloadMovie(url: String, title: String, extension: String?) {
        val smbServer = prefs.getString(DownloadPrefs.KEY_SMB_SERVER, "").orEmpty()
        val smbShare = prefs.getString(DownloadPrefs.KEY_SMB_SHARE, "").orEmpty()
        if (smbServer.isNotBlank() && smbShare.isNotBlank()) {
            downloadMovieToSmb(url, title, extension)
            return
        }
        val manager = getSystemService(DownloadManager::class.java) ?: run {
            Toast.makeText(this, "Downloads are not available on this device", Toast.LENGTH_LONG).show()
            return
        }
        val location = prefs.getString(DownloadPrefs.KEY_LOCATION, DownloadPrefs.LOCATION_DOWNLOADS)
            ?: DownloadPrefs.LOCATION_DOWNLOADS
        val subfolder = prefs.getString(DownloadPrefs.KEY_SUBFOLDER, DownloadPrefs.DEFAULT_SUBFOLDER)
            ?.let { DownloadPrefs.cleanPathSegment(it) }
            ?.ifBlank { DownloadPrefs.DEFAULT_SUBFOLDER }
            ?: DownloadPrefs.DEFAULT_SUBFOLDER
        val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(80).ifBlank { "movie" }
        val ext = extension?.takeIf { it.isNotBlank() } ?: url.substringBefore('?').substringAfterLast('.', "mp4")
        val destinationName = "$subfolder/$safeTitle.$ext"
        val request = DownloadManager.Request(android.net.Uri.parse(url))
            .setTitle(safeTitle)
            .setDescription("GreenStreem movie download to ${DownloadPrefs.locationLabel(location)}")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(DownloadPrefs.publicDirectory(location), destinationName)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
        runCatching {
            manager.enqueue(request)
            updateDownloadStatus(DownloadPrefs.STATUS_RUNNING, safeTitle, "${DownloadPrefs.locationLabel(location)}/$destinationName", 0)
            Toast.makeText(this, "Download started", Toast.LENGTH_SHORT).show()
        }.onFailure {
            updateDownloadStatus(DownloadPrefs.STATUS_FAILED, safeTitle, it.message ?: "Download failed", 0)
            Toast.makeText(this, "Download failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun downloadMovieToSmb(url: String, title: String, extension: String?) {
        val server = prefs.getString(DownloadPrefs.KEY_SMB_SERVER, "").orEmpty()
        val share = prefs.getString(DownloadPrefs.KEY_SMB_SHARE, "").orEmpty()
        val folder = prefs.getString(DownloadPrefs.KEY_SMB_FOLDER, "").orEmpty()
        val subfolder = prefs.getString(DownloadPrefs.KEY_SUBFOLDER, DownloadPrefs.DEFAULT_SUBFOLDER)
            ?.let { DownloadPrefs.cleanPathSegment(it) }
            ?.ifBlank { DownloadPrefs.DEFAULT_SUBFOLDER }
            ?: DownloadPrefs.DEFAULT_SUBFOLDER
        val targetFolder = DownloadPrefs.joinPath(folder, subfolder)
        val username = prefs.getString(DownloadPrefs.KEY_SMB_USERNAME, "").orEmpty()
        val password = prefs.getString(DownloadPrefs.KEY_SMB_PASSWORD, "").orEmpty()
        val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(80).ifBlank { "movie" }
        val ext = extension?.takeIf { it.isNotBlank() } ?: url.substringBefore('?').substringAfterLast('.', "mp4")
        val fileName = "$safeTitle.$ext"
        val target = SmbBrowser.targetUrl(server, share, targetFolder)

        updateDownloadStatus(DownloadPrefs.STATUS_RUNNING, safeTitle, target, 0)
        Toast.makeText(this, "Network download started", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val connection = URL(url).openConnection()
                    val totalBytes = connection.contentLengthLong.takeIf { it > 0L } ?: -1L
                    connection.getInputStream().use { input ->
                        SmbBrowser.openOutputStream(server, username, password, share, targetFolder, fileName).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var copiedBytes = 0L
                            var lastProgress = -1
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                copiedBytes += count
                                if (totalBytes > 0L) {
                                    val progress = ((copiedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    if (progress != lastProgress && (progress == 100 || progress - lastProgress >= 2)) {
                                        lastProgress = progress
                                        updateDownloadStatus(DownloadPrefs.STATUS_RUNNING, safeTitle, target, progress)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            result.onSuccess {
                updateDownloadStatus(DownloadPrefs.STATUS_DONE, safeTitle, target, 100)
                Toast.makeText(this@SearchActivity, "Saved to $target", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                updateDownloadStatus(
                    DownloadPrefs.STATUS_FAILED,
                    safeTitle,
                    error.message ?: error.javaClass.simpleName,
                    prefs.getInt(DownloadPrefs.KEY_DOWNLOAD_PROGRESS, 0)
                )
                Toast.makeText(this@SearchActivity, "Network download failed: ${error.message ?: error.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateDownloadStatus(status: String, title: String, target: String, progress: Int) {
        prefs.edit()
            .putString(DownloadPrefs.KEY_DOWNLOAD_STATUS, status)
            .putString(DownloadPrefs.KEY_DOWNLOAD_TITLE, title)
            .putString(DownloadPrefs.KEY_DOWNLOAD_TARGET, target)
            .putInt(DownloadPrefs.KEY_DOWNLOAD_PROGRESS, progress.coerceIn(0, 100))
            .putLong(DownloadPrefs.KEY_DOWNLOAD_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    private class GlobalSearchAdapter(
        private val style: SearchStyle,
        private val onRecentClick: (String) -> Unit,
        private val onRecentDelete: (String) -> Unit,
        private val onClearRecent: () -> Unit,
        private val onChannelClick: (Channel) -> Unit,
        private val onChannelLongClick: (Channel) -> Unit,
        private val onProgramClick: (ProgramSearchResult) -> Unit,
        private val onMovieClick: (XtreamVodStream) -> Unit,
        private val onMovieLongClick: (XtreamVodStream) -> Unit,
        private val onSeriesClick: (XtreamSeries) -> Unit,
        private val onSeriesLongClick: (XtreamSeries) -> Unit,
        private val onItemDpad: (Int, Int) -> Boolean
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        companion object {
            const val TYPE_HEADER = 0
            const val TYPE_CHANNEL = 1
            const val TYPE_MOVIE = 2
            const val TYPE_SERIES = 3
            const val TYPE_RECENT_QUERY = 4
            const val TYPE_RECENT_CLEAR = 5
            const val TYPE_PROGRAM = 6

        }

        var spanCount: Int = 6
        var liveColumns: Int = 1
        var liveGroupNames = emptyMap<String, String>()
        fun previewSize(type: SearchType) = when (type) {
            SearchType.LIVE, SearchType.PROGRAMS -> 2 * liveColumns
            SearchType.MOVIES, SearchType.SERIES -> spanCount
        }
        private fun columns(item: Any) = when (item) {
            is Channel, is ProgramSearchResult -> liveColumns
            is XtreamVodStream, is XtreamSeries -> spanCount
            else -> 1
        }
        private var items: List<Any> = emptyList()

        fun refreshLiveNames() {
            val start = items.indexOfFirst { it is Channel }
            if (start >= 0) notifyItemRangeChanged(start, items.count { it is Channel })
        }

        fun hasFocusableItems(): Boolean = firstFocusablePosition() != RecyclerView.NO_POSITION

        fun firstFocusablePosition(): Int {
            return items.indexOfFirst { it !is String }
                .takeIf { it >= 0 }
                ?: RecyclerView.NO_POSITION
        }

        fun focusablePositionAtOrAfter(position: Int): Int {
            if (items.isEmpty()) return RecyclerView.NO_POSITION
            val safePosition = position.coerceIn(0, items.lastIndex)
            val after = (safePosition..items.lastIndex).firstOrNull { items[it] !is String }
            if (after != null) return after
            return (safePosition downTo 0).firstOrNull { items[it] !is String }
                ?: RecyclerView.NO_POSITION
        }

        fun headerPositionFor(position: Int): Int {
            if (position !in items.indices) return RecyclerView.NO_POSITION
            return (position downTo 0).firstOrNull { items[it] is String }
                ?: RecyclerView.NO_POSITION
        }

        fun focusKeyAt(position: Int): String? {
            return items.getOrNull(position)?.let(::focusKeyFor)
        }

        fun positionForFocusKey(key: String): Int {
            return items.indexOfFirst { focusKeyFor(it) == key }
                .takeIf { it >= 0 }
                ?: RecyclerView.NO_POSITION
        }

        fun nextFocusablePosition(position: Int): Int {
            return verticalFocusablePosition(position, down = true)
        }

        fun previousFocusablePosition(position: Int): Int {
            return verticalFocusablePosition(position, down = false)
        }

        private fun verticalFocusablePosition(position: Int, down: Boolean): Int {
            if (position !in items.indices) return RecyclerView.NO_POSITION
            val width = columns(items[position])
            val sectionStart = ((position downTo 0).firstOrNull { items[it] is String } ?: -1) + 1
            val sectionEnd = ((position + 1)..items.lastIndex)
                .firstOrNull { items[it] is String }
                ?.minus(1)
                ?: items.lastIndex
            val sectionOffset = position - sectionStart
            val column = sectionOffset % width
            val sameSectionTarget = position + if (down) width else -width
            if (sameSectionTarget in sectionStart..sectionEnd) return sameSectionTarget

            if (down && position + width - column <= sectionEnd) return sectionEnd
            val adjacentStart: Int
            val adjacentEnd: Int
            if (down) {
                val nextHeader = sectionEnd + 1
                if (nextHeader !in items.indices || items[nextHeader] !is String) return RecyclerView.NO_POSITION
                adjacentStart = nextHeader + 1
                adjacentEnd = (adjacentStart..items.lastIndex)
                    .firstOrNull { items[it] is String }
                    ?.minus(1)
                    ?: items.lastIndex
            } else {
                adjacentEnd = sectionStart - 2
                if (adjacentEnd < 0) return RecyclerView.NO_POSITION
                adjacentStart = ((adjacentEnd downTo 0).firstOrNull { items[it] is String } ?: -1) + 1
            }
            if (adjacentStart > adjacentEnd) return RecyclerView.NO_POSITION

            val nextWidth = columns(items[adjacentStart])
            val nextColumn = column.coerceAtMost(nextWidth - 1)
            return if (down) {
                (adjacentStart + nextColumn).coerceAtMost(adjacentEnd)
            } else {
                val lastRowStart = adjacentStart + ((adjacentEnd - adjacentStart) / nextWidth) * nextWidth
                (lastRowStart + nextColumn).coerceAtMost(adjacentEnd)
            }
        }

        private fun isPosterItem(item: Any): Boolean {
            return item is XtreamVodStream || item is XtreamSeries
        }

        private fun focusKeyFor(item: Any): String? {
            return when (item) {
                is Channel -> "channel:${item.id}"
                is ProgramSearchResult -> "program:${item.channel.id}:${item.title}"
                is XtreamVodStream -> "movie:${item.directUrl ?: item.streamId}"
                is XtreamSeries -> "series:${item.seriesId}"
                is RecentSearchQuery -> "recent:${item.query}"
                is ClearRecentSearches -> "recent:clear"
                else -> null
            }
        }

        fun setRecentQueries(queries: List<String>) {
            if (queries.isEmpty()) {
                if (items.isEmpty()) return
                items = emptyList()
                notifyDataSetChanged()
                return
            }
            val newList = mutableListOf<Any>()
            newList.add("Recent Searches")
            queries.forEach { newList.add(RecentSearchQuery(it)) }
            newList.add(ClearRecentSearches)
            if (items == newList) return
            items = newList
            notifyDataSetChanged()
        }

        fun setResults(
            channels: List<Channel>,
            movies: List<XtreamVodStream>,
            series: List<XtreamSeries>,
            programs: List<ProgramSearchResult>,
            focusKey: String?
        ): Boolean {
            val newList = mutableListOf<Any>()
            val preview = listOf(channels, programs, movies, series).count { it.isNotEmpty() } > 1
            fun addSection(type: SearchType, label: String, rows: List<Any>) {
                if (rows.isEmpty()) return
                val focusedIndex = if (focusKey == null) -1 else rows.indexOfFirst { focusKeyFor(it) == focusKey }
                val shown = if (preview) rows.take(maxOf(previewSize(type), focusedIndex + 1)) else rows
                val total = if (rows.size == 120) "120+" else rows.size.toString()
                val count = if (shown.size < rows.size) "${shown.size} of $total" else total
                newList.add("$label|$count")
                newList.addAll(shown)
            }
            addSection(SearchType.LIVE, "Live Channels", channels)
            addSection(SearchType.PROGRAMS, "Programs", programs)
            addSection(SearchType.MOVIES, "Movies", movies)
            addSection(SearchType.SERIES, "Series", series)
            if (items == newList) return false
            val oldItems = items
            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldItems.size
                override fun getNewListSize(): Int = newList.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    return itemKey(oldItems[oldItemPosition]) == itemKey(newList[newItemPosition])
                }
                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    return oldItems[oldItemPosition] == newList[newItemPosition]
                }
            })
            items = newList
            diff.dispatchUpdatesTo(this)
            return true
        }

        private fun itemKey(item: Any): String {
            return focusKeyFor(item) ?: "header:$item"
        }

        override fun getItemViewType(position: Int): Int {
            return when (items[position]) {
                is String -> TYPE_HEADER
                is Channel -> TYPE_CHANNEL
                is XtreamVodStream -> TYPE_MOVIE
                is XtreamSeries -> TYPE_SERIES
                is RecentSearchQuery -> TYPE_RECENT_QUERY
                is ClearRecentSearches -> TYPE_RECENT_CLEAR
                is ProgramSearchResult -> TYPE_PROGRAM
                else -> -1
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return when (viewType) {
                TYPE_HEADER -> HeaderVH(style.header().apply {
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                TYPE_RECENT_QUERY, TYPE_RECENT_CLEAR -> RecentVH(TextView(parent.context).apply {
                    id = android.R.id.text1
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.searchDp(44)).apply {
                        bottomMargin = context.searchDp(5)
                    }
                })
                TYPE_PROGRAM, TYPE_CHANNEL -> ItemVH(inflater.inflate(R.layout.item_search_live, parent, false))
                else -> ItemVH(inflater.inflate(R.layout.item_poster, parent, false).apply {
                    findViewById<TextView>(R.id.tvPosterTitle).apply {
                        layoutParams = layoutParams.apply { height = context.searchDp(26) }
                        textSize = 12f
                        background = style.panel(.42f, 4)
                    }
                })
            }
        }

        private fun loadPoster(artwork: ImageView, url: String?, series: Boolean) {
            val placeholder = style.posterPlaceholder(series)
            Glide.with(artwork).load(url)
                .placeholder(placeholder)
                .error(placeholder)
                .override(260, 390)
                .into(artwork)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = items[position]
            holder.itemView.isFocusable = true
            if (isPosterItem(item)) {
                holder.itemView.background = style.panel(.13f, 6)
                holder.itemView.foreground = AppearanceTheme.posterBackground(holder.itemView.context)
            } else {
                if (holder !is HeaderVH) holder.itemView.background = style.control()
            }
            holder.itemView.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP)
                ) {
                    val adapterPosition = holder.bindingAdapterPosition
                    if (adapterPosition != RecyclerView.NO_POSITION) {
                        return@setOnKeyListener onItemDpad(adapterPosition, keyCode)
                    }
                }
                false
            }

            when (holder) {
                is HeaderVH -> {
                    val tv = holder.itemView.findViewById<TextView>(android.R.id.text1)
                    val label = (item as String).substringBefore('|')
                    val type = when (label) {
                        "Live Channels" -> SearchType.LIVE
                        "Programs" -> SearchType.PROGRAMS
                        "Movies" -> SearchType.MOVIES
                        "Series" -> SearchType.SERIES
                        else -> null
                    }
                    tv.text = label
                    style.decorate(tv, type, 20)
                    holder.itemView.findViewById<TextView>(android.R.id.text2).apply {
                        text = item.substringAfter('|', "")
                        setTextColor(style.color(type))
                    }
                    holder.itemView.isFocusable = false
                }
                is RecentVH -> {
                    val tv = holder.itemView.findViewById<TextView>(android.R.id.text1)
                    val isClearRow = item is ClearRecentSearches
                    val query = (item as? RecentSearchQuery)?.query.orEmpty()
                    tv.text = if (isClearRow) "Clear all recent searches" else query
                    tv.setTextColor(if (isClearRow) android.graphics.Color.rgb(255, 180, 120) else android.graphics.Color.WHITE)
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    val inset = tv.context.searchDp(14)
                    tv.setPadding(inset, 0, inset, 0)
                    if (!isClearRow) style.decorate(tv, null, 17)
                    holder.itemView.setOnClickListener {
                        if (isClearRow) onClearRecent() else onRecentClick(query)
                    }
                    holder.itemView.setOnLongClickListener {
                        if (!isClearRow) {
                            onRecentDelete(query)
                            true
                        } else {
                            false
                        }
                    }
                }
                is ItemVH -> {
                    val ivLogo = holder.itemView.findViewById<ImageView>(R.id.ivChannelLogo) ?: holder.itemView.findViewById<ImageView>(R.id.ivPoster)
                    val tvName = holder.itemView.findViewById<TextView>(R.id.tvChannelName) ?: holder.itemView.findViewById<TextView>(R.id.tvPosterTitle)
                    
                    if (item is Channel || item is ProgramSearchResult) {
                        val color = style.color(if (item is Channel) SearchType.LIVE else SearchType.PROGRAMS)
                        ivLogo.background = style.panel(.055f, 6)
                        holder.itemView.findViewById<ImageView>(R.id.searchPlay).setColorFilter(color)
                        holder.itemView.findViewById<TextView>(R.id.searchSubtitle).apply {
                            text = if (item is Channel) {
                                val number = if (item.number > 0) "Channel ${item.number}" else "Live TV"
                                val group = liveGroupNames[item.group]
                                if (group.isNullOrBlank()) number else "$number   ·   $group"
                            } else ChannelNameFormatter.format(context, (item as ProgramSearchResult).channel.name)
                            setTextColor(ColorStateList(
                                arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                                intArrayOf(Color.WHITE, color)))
                        }
                        configurePosterMarquee(holder, tvName)
                    }
                    when (item) {
                        is Channel -> {
                            tvName.text = ChannelNameFormatter.format(holder.itemView.context, item.name)
                            Glide.with(holder.itemView).load(item.logoUrl).error(R.drawable.gs_search_tv).into(ivLogo)
                            holder.itemView.setOnClickListener { onChannelClick(item) }
                            holder.itemView.setOnLongClickListener {
                                onChannelLongClick(item)
                                true
                            }
                        }
                        is ProgramSearchResult -> {
                            tvName.text = item.title
                            Glide.with(holder.itemView).load(item.channel.logoUrl).error(R.drawable.gs_search_tv).into(ivLogo)
                            holder.itemView.setOnClickListener { onProgramClick(item) }
                            holder.itemView.setOnLongClickListener {
                                onProgramClick(item)
                                true
                            }
                        }
                        is XtreamVodStream -> {
                            tvName.text = item.name
                            configurePosterMarquee(holder, tvName)
                            loadPoster(ivLogo, item.streamIcon, series = false)
                            holder.itemView.setOnClickListener { onMovieClick(item) }
                            holder.itemView.setOnLongClickListener {
                                onMovieLongClick(item)
                                true
                            }
                        }
                        is XtreamSeries -> {
                            tvName.text = item.name
                            configurePosterMarquee(holder, tvName)
                            loadPoster(ivLogo, item.cover, series = true)
                            holder.itemView.setOnClickListener { onSeriesClick(item) }
                            holder.itemView.setOnLongClickListener {
                                onSeriesLongClick(item)
                                true
                            }
                        }
                    }
                }
            }
        }

        private fun configurePosterMarquee(holder: ItemVH, titleView: TextView) {
            titleView.apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                setHorizontallyScrolling(true)
                isSelected = holder.itemView.hasFocus()
            }
            val subtitle = holder.itemView.findViewById<TextView>(R.id.searchSubtitle)
            subtitle?.isSelected = holder.itemView.hasFocus()
            holder.itemView.setOnFocusChangeListener { _, hasFocus ->
                titleView.isSelected = hasFocus
                subtitle?.isSelected = hasFocus
            }
        }

        override fun getItemCount() = items.size

        class HeaderVH(v: View) : RecyclerView.ViewHolder(v)
        class RecentVH(v: View) : RecyclerView.ViewHolder(v)
        class ItemVH(v: View) : RecyclerView.ViewHolder(v)

        private data class RecentSearchQuery(val query: String)
        private object ClearRecentSearches

        override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            super.onViewRecycled(holder)
            holder.itemView.setOnClickListener(null)
            holder.itemView.setOnLongClickListener(null)
            holder.itemView.setOnFocusChangeListener(null)
            holder.itemView.findViewById<TextView>(R.id.tvPosterTitle)?.isSelected = false
        }
    }

    companion object {
        internal const val EXTRA_LIBRARY = "search_library"
        private const val KEY_RECENT_SEARCHES = "recent_searches"
        private const val KEY_MOVIE_PLAYER_MODE = "player_movie_player_mode"
        private const val KEY_MY_LIST_MOVIES = "my_list_movie_ids"
        private const val KEY_MY_LIST_SERIES = "my_list_series_ids"
        private const val MOVIE_PLAYER_BUILT_IN = "built_in"
        private const val MOVIE_PLAYER_EXTERNAL = "external"
        private const val MAX_RECENT_SEARCHES = 12
        private const val KEY_PLAYLIST_TYPE = "playlist_type"
        private const val PLAYLIST_TYPE_XTREAM = "xtream"
        private const val PLAYLIST_TYPE_M3U = "m3u"
        private const val KEY_M3U_URL = "m3u_url"
    }

    private fun openMovieDetails(movie: XtreamVodStream) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra("show_movie_details", true)
            putExtra("movie_num", movie.num)
            putExtra("movie_name", movie.name)
            putExtra("movie_stream_id", movie.streamId)
            putExtra("movie_stream_icon", movie.streamIcon)
            putExtra("movie_category_id", movie.categoryId)
            putExtra("movie_container_extension", movie.containerExtension)
            putExtra("movie_direct_url", movie.directUrl)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }
}
