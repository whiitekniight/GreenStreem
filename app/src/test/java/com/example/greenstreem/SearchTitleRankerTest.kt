package com.example.greenstreem

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTitleRankerTest {
    @Test
    fun ranksExact1956TitleBeforeDecoratedListingsAndOtherEditions() = runBlocking {
        val expected = "The Ten Commandments (1956)"
        val catalog = sequenceOf("The Ten Commandments (2007)", "4K ${expected}", expected)
        val matches = SearchTitleRanker(expected).firstMatches(catalog) { it }
        assertEquals(listOf(expected, "4K ${expected}"), matches)
    }

    @Test
    fun findsChristmasStoryWithADifferentLeadingArticle() = runBlocking {
        val catalog = sequenceOf("A Christmas Story Christmas (2022)", "A Christmas Story (1983)")
        val matches = SearchTitleRanker("the christmas story").firstMatches(catalog) { it }
        assertEquals("A Christmas Story (1983)", matches.first())
    }

    @Test
    fun exactMatchRemainsFirstBeyondTheResultLimit() = runBlocking {
        val catalog = (1..150).asSequence().map { "Christmas Story Special $it" } + "A Christmas Story"
        val matches = SearchTitleRanker("A Christmas Story").firstMatches(catalog) { it }
        assertEquals("A Christmas Story", matches.first())
        assertEquals(120, matches.size)
    }

    @Test
    fun matchesChannelWordBreaksAndAbbreviationsWithoutSpecialCases() = runBlocking {
        val entries = listOf("Fire FM", "Fireplace TV", "HBO East", "USA | Science Network", "Fire TV")
        val index = listOf(SearchIndex.build(entries) { it })
        suspend fun search(text: String) = SearchTitleRanker(text).matches(index, channel = true)
        assertEquals(listOf("Fire TV", "Fireplace TV"), search("firetv"))
        assertEquals("Fireplace TV", search("fire place tv").first())
        assertEquals("HBO East", search("hboeast").single())
        assertEquals("USA | Science Network", search("scinet").single())
        assertEquals("HBO East", search("east hbo").single())
    }

    @Test
    fun shortCallsignDoesNotMatchInsideAnotherWord() = runBlocking {
        val entries = sequenceOf("Neighbors", "Wishbone", "US | HBO Comedy", "HBO")
        assertEquals(listOf("HBO", "US | HBO Comedy"), SearchTitleRanker("hbo").firstMatches(entries) { it })
    }

    @Test
    fun exactTitleInLaterBatchBeatsEarlierPartialMatches() = runBlocking {
        val batches = listOf(SearchIndex.build((1..250).map { "Special episode $it" }) { it },
            SearchIndex.build(listOf("Special", "The Special (1987)")) { it })
        val result = SearchTitleRanker("special").matches(batches)
        assertEquals(listOf("Special", "The Special (1987)"), result.take(2))
        assertEquals(120, result.size)
    }

    @Test
    fun searchIndexCanBeReusedWhenQueryChangesOrIsCleared() = runBlocking {
        val index = listOf(SearchIndex.build(listOf("A Dog’s Life (2020)", "Chicago Fire", "FIREPLACE TV")) { it })
        assertEquals(2, SearchTitleRanker("fire").matches(index).size)
        assertEquals(listOf("FIREPLACE TV"), SearchTitleRanker("fireplace").matches(index))
        assertEquals(0, SearchTitleRanker("...").matches(index).size)
        assertEquals(1, SearchTitleRanker("dogs life 2020").matches(index).size)
        assertEquals(0, SearchTitleRanker("dogs life 2021").matches(index).size)
    }
}
