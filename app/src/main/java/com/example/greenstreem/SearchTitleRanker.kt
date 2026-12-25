package com.example.greenstreem

import java.util.Locale
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class SearchTitleRanker(query: String) {
    private val exactQuery = query.trim().lowercase(Locale.ROOT)
    private val normalizedQuery = normalize(query)
    private val queryWithYearRemoved = normalizedQuery.replace(trailingYear, "")
    private val words = normalizedQuery.split(' ').filter { it.isNotBlank() }

    private fun rank(title: String): Int? {
        val exactTitle = title.trim().lowercase(Locale.ROOT)
        if (exactTitle == exactQuery) return 0
        val normalizedTitle = normalize(exactTitle)
        return when {
            normalizedQuery.isEmpty() -> null
            normalizedTitle == normalizedQuery -> 1
            queryWithYearRemoved == normalizedQuery &&
                normalizedTitle.replace(trailingYear, "") == normalizedQuery -> 2
            normalizedTitle.contains(normalizedQuery) -> 3
            words.all { normalizedTitle.contains(it) } -> 4
            else -> null
        }
    }

    suspend fun <T> firstMatches(
        entries: Sequence<T>,
        identity: ((T) -> Any)? = null,
        name: (T) -> String
    ): List<T> {
        val buckets = List(5) { ArrayList<T>() }
        for (entry in entries) {
            coroutineContext.ensureActive()
            val rank = rank(name(entry)) ?: continue
            if (buckets[rank].size < 120) buckets[rank].add(entry)
        }
        val ranked = buckets.asSequence().flatten()
        return (if (identity == null) ranked else ranked.distinctBy(identity)).take(120).toList()
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(separators, " ").trim().replace(article, "")

    private companion object {
        val separators = Regex("""[^\p{L}\p{N}]+""")
        val article = Regex("^(the|a|an) ")
        val trailingYear = Regex(""" (?:18|19|20)\d{2}$""")
    }
}
