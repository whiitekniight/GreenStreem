package com.example.greenstreem

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class DebridActivity : AppCompatActivity() {
    private lateinit var client: DebridClient
    private lateinit var page: LinearLayout
    private lateinit var status: TextView
    private lateinit var account: Button
    private lateinit var query: EditText
    private lateinit var search: Button
    private lateinit var searchRow: LinearLayout
    private lateinit var results: LinearLayout
    private lateinit var scroll: ScrollView
    private var work: Job? = null
    private var back: (() -> Unit)? = null
    private var searchResults = emptyList<JSONObject>()
    private var selectedTitleId: String? = null
    private var playbackSource: Button? = null
    private var displayedTitle: OpenTitle? = null

    private data class EpisodeList(val seriesId: String, val seriesName: String, val season: Int)

    private data class OpenTitle(
        val type: String,
        val id: String,
        val title: String,
        val season: Int = -1,
        val focusedEpisodeId: String? = null,
        val episodeList: EpisodeList? = null
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.BRANDED_SERVER_LOCKED) {
            finish()
            return
        }
        client = DebridClient(this)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xff132b24.toInt(), 0xff0d181b.toInt(), 0xff0a1116.toInt())
            )
        }
        applyPageSpacing(resources.configuration)
        setContentView(page)

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        page.addView(header, LinearLayout.LayoutParams(-1, -2))
        header.addView(TextView(this).apply {
            text = "Real-Debrid"
            textSize = 32f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(TEXT)
            setPadding(0, 0, dp(12), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        account = control("Connect Real-Debrid") { changeAccount() }.apply {
            gravity = Gravity.CENTER
            textSize = 14f
        }
        header.addView(account, LinearLayout.LayoutParams(-2, -2))

        searchRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        page.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        query = EditText(this).apply {
            hint = "Search movies and series"
            setSingleLine()
            textSize = 18f
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            background = focusBackground()
            setPadding(dp(16), dp(12), dp(16), dp(12))
            minHeight = dp(52)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) {
                    searchTitles()
                    true
                } else false
            }
        }
        searchRow.addView(query, LinearLayout.LayoutParams(0, -2, 1f))
        search = control("Search", primary = true) { searchTitles() }.apply { gravity = Gravity.CENTER }
        searchRow.addView(search, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        query.id = View.generateViewId()
        search.id = View.generateViewId()
        query.nextFocusRightId = search.id
        search.nextFocusLeftId = query.id

        status = TextView(this).apply {
            textSize = 16f
            setTextColor(MUTED)
            setPadding(dp(2), dp(12), dp(2), dp(10))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        page.addView(status)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(results)
        }
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        showAccount()
        if (client.connected) {
            query.setText(savedInstanceState?.getString("query").orEmpty())
            query.setSelection(query.length())
            restoreBrowseState(savedInstanceState)
        } else {
            account.requestFocus()
        }
    }

    private fun restoreBrowseState(saved: Bundle?) {
        if (saved == null) {
            query.requestFocus()
            return
        }
        searchResults = saved.getString("titles")?.let { objects(JSONArray(it)) }.orEmpty()
        selectedTitleId = saved.getString("selectedTitle")
        val titleId = saved.getString("openId")
        val name = saved.getString("openName")
        val type = saved.getString("openType")
        val seriesId = saved.getString("parentSeriesId")
        val seriesName = saved.getString("parentSeriesName")
        val episodeList = if (seriesId != null && seriesName != null) {
            EpisodeList(seriesId, seriesName, saved.getInt("parentSeason"))
        } else null
        when {
            titleId != null && name != null && type == "seasons" ->
                showSeasons(titleId, name, saved.getInt("openSeason", -1), saved.getString("focusedEpisodeId"))
            titleId != null && name != null && type != null -> showSources(type, titleId, name, episodeList)
            searchResults.isNotEmpty() -> showSearchResults()
            else -> query.requestFocus()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::query.isInitialized) return
        outState.putString("query", query.text.toString())
        outState.putString("selectedTitle", selectedTitleId)
        val titles = JSONArray()
        searchResults.forEach { title ->
            titles.put(JSONObject()
                .put("id", title.optString("id"))
                .put("name", title.optString("name"))
                .put("type", title.optString("type"))
                .put("releaseInfo", title.optString("releaseInfo")))
        }
        outState.putString("titles", titles.toString())
        displayedTitle?.let { title ->
            outState.putString("openId", title.id)
            outState.putString("openName", title.title)
            outState.putString("openType", title.type)
            outState.putInt("openSeason", title.season)
            outState.putString("focusedEpisodeId", title.focusedEpisodeId)
            title.episodeList?.let { episodeList ->
                outState.putString("parentSeriesId", episodeList.seriesId)
                outState.putString("parentSeriesName", episodeList.seriesName)
                outState.putInt("parentSeason", episodeList.season)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPageSpacing(newConfig)
    }

    private fun applyPageSpacing(config: Configuration) {
        val inset = if (config.screenWidthDp >= 720) dp(42) else dp(20)
        val compact = config.screenHeightDp < 460
        page.setPadding(inset, dp(if (compact) 10 else 24), inset, dp(if (compact) 8 else 20))
    }

    private fun showAccount() {
        val connected = client.connected
        account.text = if (connected) "Disconnect Real-Debrid" else "Connect Real-Debrid"
        status.text = if (connected) "Real-Debrid connected" else "Connect your account to play sources."
        searchRow.visibility = if (connected) View.VISIBLE else View.GONE
    }

    private fun changeAccount() {
        if (client.connected) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setMessage("Disconnect Real-Debrid from this device?")
                .setPositiveButton("Disconnect") { _, _ ->
                    runTask {
                        client.disconnect()
                        displayedTitle = null
                        searchResults = emptyList()
                        selectedTitleId = null
                        clearResults(null)
                        showAccount()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (work?.isActive == true) {
            work?.cancel()
            showAccount()
            return
        }
        runTask {
            account.text = "Cancel pairing"
            status.text = "Requesting a device code…"
            val pairing = client.startPairing()
            status.text = "On your phone, visit real-debrid.com/device and enter ${pairing.getString("user_code")}."
            client.completePairing(pairing)
            showAccount()
            query.requestFocus()
        }
    }

    private fun searchTitles() {
        val term = query.text.toString().trim()
        if (!client.connected || term.isBlank()) return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(query.windowToken, 0)
        runTask {
            displayedTitle = null
            searchResults = emptyList()
            selectedTitleId = null
            clearResults(null)
            status.text = "Searching movies and series…"
            val titles = coroutineScope {
                val movies = async { catalog("movie", term) }
                val series = async { catalog("series", term) }
                movies.await() + series.await()
            }
            searchResults = titles
            selectedTitleId = null
            showSearchResults()
        }
    }

    private fun showSearchResults() {
        work?.cancel()
        displayedTitle = null
        clearResults(null)
        status.text = if (searchResults.isEmpty()) "No matching titles." else "Choose a title"
        var selectedRow: Button? = null
        searchResults.forEach { title ->
            val name = title.getString("name")
            val id = title.getString("id")
            val type = title.getString("type")
            val year = title.optString("releaseInfo")
            val row = button(results, listOf(name, year, if (type == "series") "Series" else "Movie")
                .filter { it.isNotBlank() }.joinToString(" · ")) {
                selectedTitleId = id
                if (type == "series") showSeasons(id, name)
                else showSources("movie", id, name)
            }
            if (id == selectedTitleId) selectedRow = row
        }
        selectedRow?.requestFocusFromTouch() ?: focusResults()
    }

    private suspend fun catalog(type: String, term: String): List<JSONObject> =
        objects(client.json("$CATALOG/catalog/$type/top/search=${Uri.encode(term)}.json").optJSONArray("metas"))

    private fun showSeasons(
        id: String,
        name: String,
        selectedSeason: Int = -1,
        focusedEpisodeId: String? = null
    ): Unit = runTask {
        displayedTitle = OpenTitle("seasons", id, name, selectedSeason, focusedEpisodeId)
        clearResults(::showSearchResults)
        status.text = "Loading episodes…"
        val episodes = objects(client.json("$CATALOG/meta/series/${Uri.encode(id)}.json")
            .getJSONObject("meta").optJSONArray("videos"))
        val seasons = episodes.groupBy { it.optInt("season", -1) }.filterKeys { it >= 0 }.toSortedMap()
        val selectedEpisodes = seasons[selectedSeason]
        if (selectedEpisodes != null) {
            showEpisodes(EpisodeList(id, name, selectedSeason), selectedEpisodes, focusedEpisodeId)
        } else {
            status.text = if (seasons.isEmpty()) "No episodes found for $name." else name
            seasons.forEach { (season, entries) ->
                button(results, "Season $season") { showEpisodes(EpisodeList(id, name, season), entries) }
            }
            focusResults()
        }
    }

    private fun showEpisodes(
        episodeList: EpisodeList,
        episodes: List<JSONObject>,
        focusedEpisodeId: String? = null
    ) {
        val (id, name, season) = episodeList
        displayedTitle = OpenTitle("seasons", id, name, season, focusedEpisodeId)
        clearResults { showSeasons(id, name) }
        status.text = "$name · Season $season"
        var lastEpisode: Button? = null
        episodes.sortedBy { it.optInt("episode") }.forEach { episode ->
            val episodeId = episode.getString("id")
            val episodeName = episode.optString("title").ifBlank { episode.optString("name") }
            val label = "Episode ${episode.optInt("episode")}" +
                episodeName.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            val row = button(results, label) {
                showSources("series", episodeId, "$name · $label", episodeList, episodes)
            }
            if (episodeId == focusedEpisodeId) lastEpisode = row
        }
        if (lastEpisode?.requestFocusFromTouch() != true) focusResults()
    }

    private fun showSources(
        type: String,
        id: String,
        title: String,
        episodeList: EpisodeList? = null,
        episodes: List<JSONObject>? = null
    ): Unit = runTask {
        displayedTitle = OpenTitle(type, id, title, episodeList = episodeList)
        clearResults {
            when {
                episodeList == null -> showSearchResults()
                episodes != null -> showEpisodes(episodeList, episodes, id)
                else -> showSeasons(episodeList.seriesId, episodeList.seriesName, episodeList.season, id)
            }
        }
        status.text = "Finding sources for $title…"
        val sources = coroutineScope {
            val comet = async { fetchSources("Comet", COMET, type, id) }
            val torrentio = async { fetchSources("Torrentio", TORRENTIO, type, id) }
            val feeds = listOf(comet.await(), torrentio.await())
            check(feeds.any { it != null }) { "Could not reach either source provider. Try again." }
            val available = feeds.filterNotNull()
            available.flatMap { feed -> feed.withIndex() }
                .sortedBy { it.index }
                .map { it.value }
                .groupBy { it.hash to it.fileIndex }
                .values
        }
        val chooseSource = if (sources.isEmpty()) "No sources found for $title." else "Choose a source for $title"
        status.text = chooseSource
        sources.forEach { matches ->
            val source = matches.first()
            val providers = matches.map { it.provider }.distinct()
            val label = if (providers.size == 1) source.label
            else "${source.label}\nAlso found by ${providers.drop(1).joinToString()}"
            lateinit var row: Button
            row = button(results, label) {
                runTask {
                    status.text = "${source.provider} · Requesting the selected file…"
                    val url = client.playSource(source.hash, source.fileIndex) {
                        status.text = "${source.provider} · Waiting for Real-Debrid · $it%"
                    }
                    status.text = chooseSource
                    playbackSource = row
                    startActivity(Intent(this@DebridActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        .putExtra(EXTRA_DEBRID_PLAYBACK, true)
                        .putExtra("play_url", url)
                        .putExtra("resume_key", "debrid_$id")
                        .putExtra("media_title", title))
                }
            }
        }
        focusResults()
    }

    private data class Source(val provider: String, val hash: String, val fileIndex: Int, val label: String)

    private suspend fun fetchSources(provider: String, base: String, type: String, id: String): List<Source>? {
        val response = try {
            client.json("$base/stream/$type/${Uri.encode(id, ":")}.json")
        } catch (e: java.io.IOException) {
            return null
        } catch (e: org.json.JSONException) {
            return null
        }
        return objects(response.optJSONArray("streams")).mapNotNull { stream ->
            val hash = stream.optString("infoHash")
            if (!SOURCE_HASH.matches(hash)) return@mapNotNull null
            val name = stream.optString("name").ifBlank { provider }.replace('\n', ' ')
            val details = stream.optString("description").ifBlank { stream.optString("title") }
            val label = if (details.isBlank()) name else "$name\n$details"
            Source(provider, hash.lowercase(), stream.optInt("fileIdx", -1), label)
        }
    }

    override fun onResume() {
        super.onResume()
        playbackSource?.let { source ->
            source.requestFocusFromTouch()
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(query.windowToken, 0)
            scroll.post { scroll.smoothScrollTo(0, source.top) }
        }
    }

    private fun runTask(action: suspend () -> Unit) {
        work?.cancel()
        work = lifecycleScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: DebridClient.ApiError) {
                account.text = if (client.connected) "Disconnect Real-Debrid" else "Connect Real-Debrid"
                status.text = when (e.status) {
                    401 -> "Real-Debrid rejected the saved session. Disconnect and pair again."
                    403 -> "The service refused this request. Check your Real-Debrid account or try another source."
                    429 -> "Too many requests. Wait a moment and try again."
                    451 -> "Real-Debrid has blocked this source. Choose another source."
                    else -> e.message
                }
            } catch (e: Exception) {
                account.text = if (client.connected) "Disconnect Real-Debrid" else "Connect Real-Debrid"
                status.text = if (e is IllegalStateException) e.message else "Could not complete the request. Try again."
            }
        }
    }

    private fun clearResults(previous: (() -> Unit)?) {
        playbackSource = null
        results.removeAllViews()
        scroll.scrollTo(0, 0)
        back = previous
        if (previous != null) button(results, "Back") {
            work?.cancel()
            previous()
        }
    }

    private fun focusResults() {
        val firstResult = if (back == null) 0 else 1
        (results.getChildAt(firstResult) ?: results.getChildAt(0) ?: search).requestFocusFromTouch()
    }

    @Deprecated("Handled for TV remote back navigation")
    override fun onBackPressed() {
        work?.cancel()
        val previous = back
        if (previous != null) previous() else super.onBackPressed()
    }

    private fun button(parent: LinearLayout, title: String, action: () -> Unit): Button =
        control(title, action = action).also { row ->
            parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

    private fun control(title: String, primary: Boolean = false, action: () -> Unit): Button =
        Button(this).apply {
            text = title
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            stateListAnimator = null
            backgroundTintList = null
            background = focusBackground(primary)
            setTextColor(if (primary) 0xff092518.toInt() else TEXT)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minHeight = dp(52)
            minimumHeight = dp(52)
            setOnClickListener { action() }
        }

    private fun focusBackground(primary: Boolean = false): StateListDrawable {
        fun surface(fill: Int, border: Int, width: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(width), border)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),
                surface(if (primary) 0xffadf4ca.toInt() else 0xff244139.toInt(), ACCENT, 2))
            addState(intArrayOf(android.R.attr.state_pressed),
                surface(if (primary) 0xff92e0b3.toInt() else 0xff244139.toInt(), ACCENT, 2))
            addState(intArrayOf(),
                surface(if (primary) ACCENT else 0xff17262a.toInt(), if (primary) ACCENT else 0xff35464a.toInt(), 1))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun objects(array: JSONArray?): List<JSONObject> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }

    companion object {
        internal const val EXTRA_DEBRID_PLAYBACK = "com.example.greenstreem.extra.DEBRID_PLAYBACK"
        val TEXT = 0xfff1f8f4.toInt()
        val MUTED = 0xffb0c4bf.toInt()
        val ACCENT = 0xff76e5a9.toInt()
        const val CATALOG = "https://v3-cinemeta.strem.io"
        const val COMET = "https://comet.feels.legal"
        const val TORRENTIO = "https://torrentio.strem.fun"
        private val SOURCE_HASH = Regex("[0-9a-fA-F]{40}")
    }
}
