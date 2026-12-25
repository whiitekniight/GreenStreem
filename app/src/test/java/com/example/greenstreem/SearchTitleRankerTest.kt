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
}
