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
    @Test fun includesLiveAndConsecutiveReruns() {
        val slots=listOf(show(100),show(200),show(300))
        assertEquals(slots,SeriesAirings.matches("the first 48",slots,150,100))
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
