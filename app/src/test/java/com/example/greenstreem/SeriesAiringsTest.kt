package com.example.greenstreem

import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals

class SeriesAiringsTest {
    @Test fun listingWithoutNumbersStillGetsAShowFolder() {
        val name=RecordingNames.episode("Unearthed","Special access to investigations.",0)
        assertEquals("Unearthed",name.folder)
        assertTrue(name.file.matches(Regex("""[0-9-]{10} [0-9]{4} - Unearthed\.ts""")))
    }
    @Test fun xmlEpisodeAndSubtitleBecomeRecordingFile() {
        val header=RecordingNames.description(RecordingNames.xmlCode("xmltv_ns","0.2."),"The Call","Story.")
        assertEquals(RecordingNames.Name("Example","S01E03 - The Call.ts"), RecordingNames.episode("Example",header,0))
    }

    private fun show(time:Long,title:String="The First 48")=SeriesAirings.Airing(title,time,time+100)
    @Test fun followsTitleAtDifferentTimes() {
        val slots=listOf(show(900),show(300,"The First 48: After Hours"),show(150,"THE  FIRST 48"),show(150),show(10))
        assertEquals(listOf(150L,900L),SeriesAirings.matches("The First 48",slots,120,0).map { it.start })
    }
    @Test fun skipsEarlierAndInvalidListings() {
        val slots=listOf(show(100),show(200),show(300).copy(end=300),show(400).copy(end=999999999))
        assertEquals(listOf(show(200)),SeriesAirings.matches("The First 48",slots,120,200))
        assertEquals(0,SeriesAirings.matches("",slots,0,0).size)
    }
    @Test fun keepsDistinctTimesWhenGuideOnlyProvidesShowName() {
        val slots=listOf(show(100),show(200),show(300))
        assertEquals(slots,SeriesAirings.matches("the first 48",slots,150,100))
    }

    @Test fun goldRushUsesEpisodeNumbersEvenWhenEmbeddedInDescription() {
        val a = show(100,"Gold Rush : Rocky's Rally Cry").copy(description="S17E11 - Gold Rush Rocky's Rally Cry")
        val b = show(200,"Gold Rush : Drill, Tony, Drill ᴺᵉʷ").copy(description="S17 E12")
        val c = show(300,"Gold Rush : Foremen of Fortune [New]").copy(description="Season 17 Episode 13")
        val slots = listOf(a.copy(start=600,end=700),b,a,c,a.copy(start=500,end=600,title="Gold Rush : Rocky’s Rally Cry"))
        assertEquals(listOf(a,b,c),SeriesAirings.matches(a.title,slots,50,100))
        assertEquals("Gold Rush",SeriesAirings.showTitle(a.title))
        assertEquals("S17E11",a.episode.number)
        assertEquals("S17E11 - Rocky's Rally Cry.ts",RecordingNames.episode(a.title,a.description,a.start).file)
        assertEquals(a.episode.key,SeriesAirings.identify(a.recordingTitle()).key)
    }

    @Test fun honorsExistingRecordingsAndDoesNotMergeDistinctSeasons() {
        val seen=SeriesAirings.Index()
        seen.add(SeriesAirings.identify("Example","S01E02 - Home"))
        val same=show(200,"Example S1 E2 - Updated subtitle")
        val other=show(300,"Example S2 E2 - Home")
        val extra=show(400,"Example").copy(description="S02E03 - Home")
        assertEquals(listOf(other,extra),SeriesAirings.matches("Example",listOf(same,other,extra),0,0,seen))
        assertEquals(false,seen.contains(SeriesAirings.identify("Other S01E02")))
    }

    @Test fun matchingSubtitlesAreUsefulWithoutNumbers() {
        val first=show(100,"Gold Rush : Rocky's Rally Cry")
        val repeat=show(200,"Gold Rush : Rocky’s Rally Cry (Repeat)")
        val next=show(300,"Gold Rush : Foremen of Fortune")
        assertEquals(listOf(first,next), SeriesAirings.matches("Gold Rush",listOf(first,repeat,next),0,0))
        val plain=show(400,"Example").copy(description="The Call\nSome synopsis.")
        assertEquals(plain.episode.key,SeriesAirings.identify(plain.recordingTitle()).key)
        assertEquals(listOf(plain),SeriesAirings.matches("Example",listOf(plain,plain.copy(start=600,end=700)),0,0))
    }

    @Test fun zeroBasedXmlGuideAndSubtitle() {
        val code=RecordingNames.xmlCode("xmltv_ns","0.4.")
        val desc=RecordingNames.description(code,"The Hit List","An investigation.")
        val name=RecordingNames.episode("The First 48",desc,0)
        assertEquals("The First 48",name.folder)
        assertEquals("S01E05 - The Hit List.ts",name.file)
        assertEquals("S11E11",RecordingNames.xmlCode("onscreen","S11 E11"))
        assertEquals(null,RecordingNames.xmlCode("xmltv_ns",".4."))
    }
    @Test fun combinedGuideTitleAndSynopsis() {
        val desc = "S23 E12 Shelby in the Barn While closing the deal on a must-have neon Chevy sign in Alabama, Mike and Jersey go wild."
        assertEquals(RecordingNames.Name("American Pickers","S23E12 - Shelby in the Barn.ts"),
            RecordingNames.episode("American Pickers",desc,0))
        assertEquals("S23E12 - American Pickers.ts",RecordingNames.episode("American Pickers","S23 E12 Mike finds a car.",0).file)
    }
    @Test fun embeddedNumbersAreGrouped() {
        val show=RecordingNames.episode("The First 48 - S02E07 - The Call","",0)
        assertEquals("The First 48",show.folder)
        assertEquals("S02E07 - The Call.ts",show.file)
        assertEquals(SeriesAirings.key("The First 48"),SeriesAirings.key("The First 48 - S02E07"))
    }
    @Test fun noEpisodeDataUsesDateAndSafeName() {
        val show=RecordingNames.episode("../News: 48","A news report.",1720000000000)
        assertEquals("News 48",show.folder)
        org.junit.Assert.assertTrue(show.file.matches(Regex("""\d{4}-\d\d-\d\d \d{4} - News 48\.ts""")))
        assertEquals("Show",RecordingNames.segment(".."))
        assertEquals("Show AUX",RecordingNames.segment("AUX"))
    }
}
