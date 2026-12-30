package com.example.greenstreem

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Immutable batches, prepared off the UI thread once per source, not once per keystroke. */
internal class SearchIndex<T> private constructor(
    val items: List<T>,
    val titles: Array<String>
) {
    companion object {
        suspend fun <T> build(items: List<T>, title: (T) -> String?): SearchIndex<T> {
            val context = coroutineContext
            return SearchIndex(items, Array(items.size) { i ->
                if (i % 256 == 0) context.ensureActive()
                searchKey(title(items[i]).orEmpty())
            })
        }
    }
}

// Punctuation and spacing vary across providers. Keep digits (including release years).
private fun searchKey(value: String): String {
    val key = StringBuilder(value.length)
    var space = false
    for (ch in value) {
        when {
            ch == '\'' || ch == '’' -> continue
            ch.isLetterOrDigit() -> {
                if (space && key.isNotEmpty()) key.append(' ')
                space = false
                key.append(ch.lowercaseChar())
            }
            else -> space = true
        }
    }
    return key.toString()
}

private fun String.articleOffset(): Int = when {
    startsWith("the ") -> 4
    startsWith("an ") -> 3
    startsWith("a ") && length > 3 -> 2
    else -> 0
}

internal class SearchTitleRanker(query: String) {
    private val full = searchKey(query)
    private val phrase = full.substring(full.articleOffset())
    private val joined = phrase.replace(" ", "")
    private val words = phrase.split(' ')
    private val year = words.last().takeIf { it.length == 4 && (it.toIntOrNull() ?: 0) in 1800..2099 }

    private fun String.hasWordPrefix(word: String): Boolean {
        var start = indexOf(word)
        while (start >= 0) {
            if (start == 0 || this[start - 1] == ' ') return true
            start = indexOf(word, start + 1)
        }
        return false
    }

    // Match "hboeast" to "HBO East", "fire place" to "Fireplace", and, for
    // channels, a shortened first word joined to a second ("firetv" / "Fireplace TV").
    private fun joinedMatch(title: String, channel: Boolean): Boolean {
        var start = 0
        while (start < title.length) {
            var at = start
            var i = 0
            while (at < title.length && i < joined.length) {
                if (title[at] == ' ') {
                    at++
                } else if (title[at] == joined[i]) {
                    i++
                    at++
                } else break
            }
            if (i == joined.length) return true
            val end = title.indexOf(' ', start)
            if (end < 0) break
            if (channel && i >= 3 && at < end && joined.length - i >= 2 &&
                title.regionMatches(end + 1, joined, i, joined.length - i)) return true
            start = end + 1
        }
        return false
    }

    private fun rank(title: String, channel: Boolean): Int {
        if (phrase.isEmpty()) return -1
        if (title == full) return 0
        if (title.length in joined.length..(joined.length + 5) && title[0] == joined[0] &&
            title.replace(" ", "") == joined) return 1
        val offset = title.articleOffset()
        if (title.startsWith(phrase, offset)) {
            val end = offset + phrase.length
            if (end == title.length) return 1
            if (end + 5 == title.length && title[end] == ' ' &&
                (title.substring(end + 1).toIntOrNull() ?: 0) in 1800..2099) return 2
            if (title[end] == ' ') return 3
        }
        if (title.hasWordPrefix(phrase)) return 4
        if (year != null && !title.hasWordPrefix(year)) return -1
        if (words.size > 1 && words.all { title.hasWordPrefix(it) }) return 5
        if ((channel || words.size > 1 || joined.length >= 4) && joinedMatch(title, channel)) return 6
        // Avoid matching short callsigns in the middle of unrelated words.
        if (joined.length >= 4 && title.contains(phrase)) return 7
        if (words.size > 1 && words.all { if (it.length < 4) title.hasWordPrefix(it) else title.contains(it) }) return 8
        return -1
    }

    suspend fun <T> matches(batches: List<SearchIndex<T>>, channel: Boolean = false): List<T> {
        val buckets = List(9) { ArrayList<T>() }
        for (batch in batches) {
            for (i in batch.titles.indices) {
                if (i % 256 == 0) coroutineContext.ensureActive()
                val rank = rank(batch.titles[i], channel)
                if (rank >= 0 && buckets[rank].size < LIMIT) buckets[rank].add(batch.items[i])
            }
        }
        return buckets.asSequence().flatten().take(LIMIT).toList()
    }

    suspend fun <T> firstMatches(entries: Sequence<T>, name: (T) -> String): List<T> =
        matches(listOf(SearchIndex.build(entries.toList(), name)))

    private companion object {
        const val LIMIT = 120
    }
}
