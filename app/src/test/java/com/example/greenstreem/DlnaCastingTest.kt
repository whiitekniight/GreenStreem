package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test

class DlnaCastingTest {
    @Test fun waitsForSlowSamsungFileWithoutDelayingRejectedFilesForever() = kotlinx.coroutines.runBlocking {
        var timeMs = 0L
        val state = java.util.concurrent.atomic.AtomicReference("TRANSITIONING")
        val renderer = object : fi.iki.elonen.NanoHTTPD("127.0.0.1", 0) {
            override fun serve(s: IHTTPSession): Response {
                s.parseBody(mutableMapOf())
                check(s.headers["soapaction"]?.contains("#GetTransportInfo") == true)
                return newFixedLengthResponse(Response.Status.OK, "text/xml",
                    "<Envelope><CurrentTransportState>${state.get()}</CurrentTransportState></Envelope>")
            }
        }
        renderer.start(5000, true)
        try {
            val device = DlnaCasting.Device("Samsung", "http://127.0.0.1:${renderer.listeningPort}/control",
                "urn:schemas-upnp-org:service:AVTransport:1")
            suspend fun waitFor(initial: String, startsAt: Long = Long.MAX_VALUE): Boolean {
                timeMs = 0
                state.set(initial)
                return DlnaCasting.awaitPlayback(device, { timeMs * 1_000_000 }) {
                    timeMs += 1000
                    if (timeMs >= startsAt) state.set("PLAYING")
                }
            }
            assertTrue(waitFor("TRANSITIONING", 10_000L))
            assertEquals(10_000L, timeMs)
            assertFalse(waitFor("STOPPED"))
            assertEquals(6_000L, timeMs)
            assertFalse(waitFor("TRANSITIONING"))
            assertEquals(25_000L, timeMs)
        } finally { renderer.stop() }
    }

    private fun description(control: String="/upnp/control")="""<root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>Living Room &amp; TV</friendlyName><serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>$control</controlURL></service></serviceList></device></root>"""
    @Test fun discoversTransportAndResolvesRelativeEndpoint() {
        val device=DlnaCasting.describe(description(),"http://192.168.1.50:1400/description.xml")!!
        assertEquals("Living Room & TV",device.name)
        assertEquals("http://192.168.1.50:1400/upnp/control",device.endpoint)
    }
    @Test fun doesNotTreatNonRendererAsTv() {
        assertNull(DlnaCasting.describe(description().replace("AVTransport:1","ContentDirectory:1"),"http://192.168.1.50/root.xml"))
    }
    @Test fun rejectsExternalEntityAndCrossHostControl() {
        assertTrue(runCatching { DlnaCasting.describe("<!DOCTYPE root [<!ENTITY x SYSTEM 'file:///etc/passwd'>]>"+description(),"http://192.168.1.50/root.xml") }.isFailure)
        assertTrue(runCatching { DlnaCasting.describe(description("http://evil.example/control"),"http://192.168.1.50/root.xml") }.isFailure)
    }
    @Test fun metadataEscapesProviderUrlsAndTitles() {
        assertEquals("A&amp;B&lt;C&gt;&quot;&apos;",CastSupport.xml("A&B<C>\"'"))
    }
    @Test fun rendererReceivesLoadPlaySeekAndStopInOrder() {
        val actions=java.util.concurrent.CopyOnWriteArrayList<String>()
        val bodies=java.util.concurrent.CopyOnWriteArrayList<String>()
        val server=object: fi.iki.elonen.NanoHTTPD("127.0.0.1",0) {
            override fun serve(s: IHTTPSession): Response {
                val action=s.headers["soapaction"].orEmpty().substringAfter('#').trim('"')
                actions.add(action)
                val body=mutableMapOf<String,String>(); s.parseBody(body); bodies.add(body["postData"].orEmpty())
                val value=if(action=="GetTransportInfo") "<CurrentTransportState>PLAYING</CurrentTransportState>" else ""
                return newFixedLengthResponse(Response.Status.OK,"text/xml","<Envelope><Body>$value</Body></Envelope>")
            }
        }
        server.start(5000,true)
        try {
            val device=DlnaCasting.Device("Test TV","http://127.0.0.1:${server.listeningPort}/control","urn:schemas-upnp-org:service:AVTransport:1")
            val resume=CastSupport.Media("http://192.0.2.1/video.mp4?a=1&b=2","A & B",position=30_000)
            DlnaCasting.load(device,resume)
            assertEquals(listOf("Stop","SetAVTransportURI","Play"),actions.toList())
            assertTrue(DlnaCasting.playing(device))
            DlnaCasting.resumeAfterStart(device,resume.copy(position=1200))
            DlnaCasting.resumeAfterStart(device,resume.copy(position=4999))
            DlnaCasting.resumeAfterStart(device,resume.copy(live=true))
            DlnaCasting.resumeAfterStart(device,resume.copy(durationMs=30000))
            assertFalse("Seek" in actions)
            DlnaCasting.resumeAfterStart(device,resume)
            DlnaCasting.action(device,"Pause"); DlnaCasting.action(device,"Stop")
            assertEquals(listOf("Stop","SetAVTransportURI","Play","GetTransportInfo","Seek","Pause","Stop"),actions.toList())
            assertTrue(bodies[1].contains("video.mp4?a=1&amp;b=2"))
            assertTrue(bodies[4].contains("00:00:30"))
            val movie=CastSupport.Media("http://192.0.2.1/movie.mp4","Test",proxied=true,
                durationMs=60000L,seekableSize=9558899L)
            fun metadata(media: CastSupport.Media): String {
                DlnaCasting.load(device,media)
                val xml=bodies[bodies.lastIndex-1]
                val doc=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
                return doc.getElementsByTagName("CurrentURIMetaData").item(0).textContent
            }
            val mp4=metadata(movie)
            assertTrue(mp4.contains("http-get:*:video/mp4:${CastFileFormat.features(true)}\" size=\"9558899\" duration=\"0:01:00.000\""))
            val ts=metadata(movie.copy(url="http://192.0.2.1/video.ts",durationMs=60032,seekableSize=10143728))
            assertTrue(ts.contains("http-get:*:video/mpeg:${CastFileFormat.features(true)}\" size=\"10143728\" duration=\"0:01:00.032\""))
            assertFalse(metadata(movie.copy(durationMs=0)).contains("duration="))
            assertFalse(metadata(movie.copy(seekableSize=0)).contains("DLNA.ORG_OP="))
            assertFalse(metadata(movie.copy(live=true)).contains("DLNA.ORG_OP="))
        } finally { server.stop() }
    }
    @Test fun readsSamsungPositionAndRejectsMalformedClocks() {
        val url = "http://192.168.1.60/one/movie.mp4"
        val time = java.util.concurrent.atomic.AtomicReference("0:00:01.200")
        val server = object : fi.iki.elonen.NanoHTTPD("127.0.0.1",0) {
            override fun serve(s: IHTTPSession): Response {
                s.parseBody(mutableMapOf())
                val value = when (s.headers["soapaction"].orEmpty().substringAfter('#').trim('"')) {
                    "GetPositionInfo" -> "<TrackURI>$url</TrackURI><RelTime>${time.get()}</RelTime>"
                    else -> error("Unexpected command")
                }
                return newFixedLengthResponse(Response.Status.OK,"text/xml","<Envelope><Body>$value</Body></Envelope>")
            }
        }
        server.start(5000,true)
        try {
            val tv = DlnaCasting.Device("TV","http://127.0.0.1:${server.listeningPort}/control","urn:schemas-upnp-org:service:AVTransport:1")
            assertEquals(1200L,DlnaCasting.position(tv))
            for (invalid in listOf("NOT_IMPLEMENTED","", "0:60:01", "0:00:-1", "0:00:NaN")) {
                time.set(invalid)
                assertTrue(runCatching { DlnaCasting.position(tv) }.isFailure)
            }
        } finally { server.stop() }
    }
    @Test fun retriesResourceRejectionOnceWithoutMetadataBeforePlaying() {
        val actions=java.util.concurrent.CopyOnWriteArrayList<String>()
        val metadata=java.util.concurrent.CopyOnWriteArrayList<String>()
        val server=object:fi.iki.elonen.NanoHTTPD("127.0.0.1",0) {
            override fun serve(s:IHTTPSession):Response {
                val action=s.headers["soapaction"].orEmpty().substringAfter('#').trim('"');actions.add(action)
                val body=mutableMapOf<String,String>();s.parseBody(body)
                if(action=="SetAVTransportURI") {
                    val doc=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(body["postData"]!!.byteInputStream())
                    val value=doc.getElementsByTagName("CurrentURIMetaData").item(0).textContent;metadata.add(value)
                    if(value.isNotEmpty())return newFixedLengthResponse(Response.Status.INTERNAL_ERROR,"text/xml","<Envelope><Body><errorCode>716</errorCode></Body></Envelope>")
                }
                return newFixedLengthResponse(Response.Status.OK,"text/xml","<Envelope/>")
            }
        }
        server.start(5000,true)
        try {
            DlnaCasting.load(DlnaCasting.Device("Strict TV","http://127.0.0.1:${server.listeningPort}/control","urn:schemas-upnp-org:service:AVTransport:1"),
                CastSupport.Media("http://127.0.0.1/movie.mp4","Movie",mimeHint="video/mp4"))
            assertEquals(listOf("Stop","SetAVTransportURI","SetAVTransportURI","Play"),actions.toList())
            assertTrue(metadata.first().contains("http-get:*:video/mp4:*"));assertEquals("",metadata.last())
        } finally { server.stop() }
    }

}
