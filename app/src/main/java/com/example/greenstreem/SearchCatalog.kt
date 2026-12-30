package com.example.greenstreem

import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import retrofit2.Call
import retrofit2.awaitResponse
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** Only the launching guide owns these lists. Never parcel a library or keep an Activity alive. */
internal class SearchSeed(
    live: Map<String, List<XtreamLiveStream>>?,
    val completeLive: Boolean,
    movies: Map<String, List<XtreamVodStream>>?,
    series: Map<String, List<XtreamSeries>>?,
    m3u: List<Channel>?
) {
    val live = WeakReference(live)
    val movies = WeakReference(movies)
    val series = WeakReference(series)
    val m3u = WeakReference(m3u)
    private val token = UUID.randomUUID().toString()

    fun attach(intent: Intent): Intent {
        pending = this
        return intent.putExtra(KEY, token)
    }

    companion object {
        private const val KEY = "search_seed"
        private var pending: SearchSeed? = null
        fun take(intent: Intent): SearchSeed? {
            val seed = pending?.takeIf { it.token == intent.getStringExtra(KEY) } ?: return null
            pending = null
            return seed
        }
    }
}

internal enum class SearchType(val label: String) {
    LIVE("Live TV"), PROGRAMS("Programs"), MOVIES("Movies"), SERIES("Series")
}

/** Main-thread state. A single query can receive batches from independent sources in any order. */
internal class SearchSection<T>(val type: SearchType) {
    val batches = mutableListOf<SearchIndex<T>>()
    var results = emptyList<T>()
    var loaded = false
    var failed = false
    var matching = false
    val busy get() = !loaded && !failed || matching
}

private suspend fun <T> Call<List<T>>.readList(): List<T>? = try {
    val response = awaitResponse()
    if (response.isSuccessful) response.body() else null
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** Reuse the guide's lists. Fill missing groups on providers that cap all-content responses.
 * Emit early so a single slow category cannot hold back an entire library. */
internal suspend fun <T> loadSearchCatalog(
    cached: Map<String, List<T>>?,
    complete: Boolean,
    fetch: (String?) -> Call<List<T>>,
    categories: () -> Call<List<XtreamCategory>>,
    identity: (T) -> Int,
    category: (T) -> String?,
    onGroups: suspend (List<XtreamCategory>) -> Unit = {},
    emit: suspend (List<T>) -> Unit
): Boolean {
    val seen = HashSet<Int>()
    val groups = HashSet<String>()
    val batch = ArrayList<T>()
    suspend fun flush() {
        if (batch.isEmpty()) return
        emit(batch.toList())
        batch.clear()
    }
    suspend fun collect(rows: List<T>) {
        for (row in rows) {
            if (row == null || !seen.add(identity(row))) continue
            category(row)?.let { groups.add(it) }
            batch.add(row)
            if (batch.size == 15000) flush()
        }
    }
    for (list in cached.orEmpty().values) collect(list)
    flush()
    val useCache = complete && seen.isNotEmpty()
    var hasLibrary = useCache
    if (!useCache) {
        val all = fetch(null).readList() ?: run {
            kotlinx.coroutines.delay(600)
            fetch(null).readList()
        }
        hasLibrary = !all.isNullOrEmpty()
        collect(all.orEmpty())
        flush()
    }
    if (seen.isNotEmpty() && useCache && cached != null) groups.addAll(cached.keys)
    val available = categories().readList() ?: return hasLibrary
    if (available.isEmpty()) return hasLibrary
    onGroups(available)
    val missing = available.mapNotNull { it.id?.takeIf(String::isNotBlank) }.distinct().filterNot(groups::contains)
    var failures = 0
    for (pair in missing.chunked(2)) {
        coroutineContext.ensureActive()
        val pages = coroutineScope { pair.map { async { fetch(it).readList() } }.awaitAll() }
        for (page in pages) {
            if (page == null) failures++ else collect(page)
        }
        flush()
        if (failures >= 6 && seen.isEmpty()) break
    }
    return failures == 0
}
