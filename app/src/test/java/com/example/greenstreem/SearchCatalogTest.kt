package com.example.greenstreem

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import java.io.IOException

class SearchCatalogTest {
    private class Page<T>(private val rows: List<T>?) : Call<List<T>> {
        override fun enqueue(callback: Callback<List<T>>) {
            if (rows == null) callback.onFailure(this, IOException("offline"))
            else callback.onResponse(this, Response.success(rows))
        }

        override fun execute(): Response<List<T>> = error("Must load asynchronously")
        override fun cancel() = Unit
        override fun isCanceled() = false
        override fun isExecuted() = false
        override fun clone(): Call<List<T>> = Page(rows)
        override fun request(): Request = error("Test only")
        override fun timeout(): Timeout = Timeout.NONE
    }

    private val groups = listOf(XtreamCategory("1", "News"), XtreamCategory("2", "Movies"))

    @Test
    fun warmSearchShowsGuideBeforeCheckingMissingGroups() = runBlocking {
        val batches = mutableListOf<List<Int>>()
        val requested = mutableListOf<String?>()
        val ok = loadSearchCatalog(
            cached = mapOf("1" to listOf(1, 1)), complete = true,
            fetch = { id -> requested.add(id); Page(listOf(1, 2)) },
            categories = {
                assertEquals(listOf(listOf(1)), batches)
                Page(groups)
            },
            identity = { it }, category = { it.toString() }, emit = { batches.add(it) }
        )
        assertTrue(ok)
        assertEquals(listOf("2"), requested)
        assertEquals(listOf(listOf(1), listOf(2)), batches)
    }

    @Test
    fun emptyBulkResultFallsBackToChannelsInEachGroup() = runBlocking {
        val found = mutableListOf<Int>()
        val ok = loadSearchCatalog<Int>(
            cached = null, complete = false,
            fetch = { id -> Page(listOfNotNull(id?.toInt())) }, categories = { Page(groups) },
            identity = { it }, category = { it.toString() }, emit = { found.addAll(it) }
        )
        assertTrue(ok)
        assertEquals(listOf(1, 2), found)
    }

    @Test
    fun incompleteSourceKeepsEarlierResultsAndOffersRetry() = runBlocking {
        val found = mutableListOf<Int>()
        val ok = loadSearchCatalog(
            cached = mapOf("1" to listOf(1)), complete = true,
            fetch = { Page<Int>(null) }, categories = { Page(groups) },
            identity = { it }, category = { it.toString() }, emit = { found.addAll(it) }
        )
        assertFalse(ok)
        assertEquals(listOf(1), found)
    }
}
