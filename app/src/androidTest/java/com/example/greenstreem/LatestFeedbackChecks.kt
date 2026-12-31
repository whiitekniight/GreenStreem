package com.example.greenstreem

import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.atomic.AtomicBoolean

/** Real HTTP failure/retry cases and recycled guide rows, in the isolated QA install. */
internal class LatestFeedbackChecks(private val i: Instrumentation) {
    private val c get() = i.targetContext
    private fun <T> ui(block: () -> T): T {
        var result: T? = null
        i.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun waitFor(message: String, timeout: Long = 12_000, block: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (block()) return
            Thread.sleep(100)
        }
        i.uiAutomation.takeScreenshot()?.let { bitmap ->
            java.io.File(c.getExternalFilesDir(null),"latest-feedback-failure.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
        error(message)
    }
    private fun tap(view: View) {
        val point=ui { val p=IntArray(2);view.getLocationOnScreen(p);check(view.isShown);(p[0]+view.width/2).toFloat() to (p[1]+view.height/2).toFloat() }
        val now=SystemClock.uptimeMillis()
        for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
            val event=android.view.MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,point.first,point.second,0)
            event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { i.sendPointerSync(event) } finally { event.recycle() }
        }
    }
    private fun openControls(main: MainActivity) {
        if(c.packageManager.hasSystemFeature("android.software.leanback"))i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MENU)
        else tap(main.findViewById(R.id.playerContainer))
        val state=ui { listOf("currentState","currentMode").joinToString { name -> "$name="+MainActivity::class.java.getDeclaredField(name).apply { isAccessible=true }.get(main) } }
        waitFor("Live controls did not open through touch/remote ($state)") { ui { main.findViewById<View>(R.id.btnLiveGoLive).isShown } }
    }
    fun run(pauseOnly: Boolean=false) {
        check(c.packageName.endsWith(".feedbackcheck"))
        val retry = AtomicBoolean(false)
        val episodeAvailable = AtomicBoolean(false)
        val pauseSequence=java.util.concurrent.atomic.AtomicInteger(1)
        val media = i.context.assets.open("feedback-cast.ts").use { it.readBytes() }
        val movie = i.context.assets.open("feedback-vod.mp4").use { it.readBytes() }
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(s: IHTTPSession): Response {
                if(s.uri=="/pause.m3u8") {
                    val sequence=pauseSequence.getAndIncrement()
                    return newFixedLengthResponse(Response.Status.OK,"application/vnd.apple.mpegurl",
                        "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:3\n#EXT-X-MEDIA-SEQUENCE:$sequence\n#EXT-X-DISCONTINUITY-SEQUENCE:${sequence-1}\n"+
                            (sequence..sequence+2).joinToString("") { "#EXT-X-DISCONTINUITY\n#EXTINF:3.0,\n/segment-$it.ts\n" })
                }
                if(s.uri.startsWith("/segment-"))return newFixedLengthResponse(Response.Status.OK,"video/mp2t",media.inputStream(),media.size.toLong())
                if (s.uri == "/episode.mp4") {
                    if (!episodeAvailable.get()) return newFixedLengthResponse(Response.Status.NOT_FOUND,"text/plain","Unavailable")
                    val range = RecordingByteRange.parse(s.headers["range"],movie.size.toLong())
                    return newFixedLengthResponse(if (s.headers.containsKey("range")) Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                        "video/mp4",java.io.ByteArrayInputStream(movie,range.start.toInt(),range.length.toInt()),range.length).apply {
                        addHeader("Accept-Ranges","bytes")
                        if (s.headers.containsKey("range")) addHeader("Content-Range","bytes ${range.start}-${range.start+range.length-1}/${movie.size}")
                    }
                }
                if (s.uri == "/live.ts" || s.uri.endsWith("/902.ts")) return newChunkedResponse(Response.Status.OK,"video/mp2t",object : java.io.InputStream() {
                    var pos = 0
                    override fun read(): Int = media[(pos++ % media.size)].toInt() and 255
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        Thread.sleep(20)
                        val count = minOf(len,188*8)
                        repeat(count) { b[off+it] = read().toByte() }
                        return count
                    }
                })
                if (s.uri == "/player_api.php") {
                    val id = s.parameters["series_id"]?.firstOrNull()
                    if (id == "4") Thread.sleep(25_000)
                    if (id == "1" || id == "5" && retry.get()) return newFixedLengthResponse(
                        Response.Status.OK, "application/json",
                        """{"info":{"plot":{"unexpected":"object"}},"seasons":[],"episodes":{"1":[{"id":"77","title":"Fixture episode","season":1,"episode_num":1,"container_extension":"mp4","direct_source":"","url":"http://127.0.0.1:$listeningPort/episode.mp4"}]}}"""
                    )
                    if (id == "3") return newFixedLengthResponse(Response.Status.OK,"application/json","not-json")
                    return newFixedLengthResponse(Response.Status.INTERNAL_ERROR,"text/plain","Temporary provider error")
                }
                return newFixedLengthResponse(Response.Status.OK,"audio/x-mpegurl",
                    if (retry.get()) "#EXTM3U\n" else "#EXTM3U\n#EXTINF:-1,Feedback Show S01E01\nhttp://127.0.0.1:$listeningPort/series/user/pass/99.mp4\n")
            }
        }
        server.start(30_000, true)
        val prefs = c.getSharedPreferences("iptv_prefs",0)
        prefs.edit().clear().putString("server_url","http://127.0.0.1:${server.listeningPort}")
            .putString("username","fixture").putString("password","fixture")
            .putString("playlist_type","xtream").putBoolean("has_playlist",true).putBoolean("playlist_enabled",true)
            .putBoolean("pro_unlocked",true).putBoolean("updater_auto_check",false).commit()
        XtreamManager.initFromPrefs(c)
        if(pauseOnly) { try { testPause(server.listeningPort);testArchive(server.listeningPort,media.size.toLong()) } finally { server.stop() };return }
        var host: SeriesDetailsActivity? = null
        try {
            // Search's actual click route, then provider metadata with an unexpected shape.
            val search = i.startActivitySync(Intent(c,SearchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SearchActivity
            val monitor = i.addMonitor(SeriesDetailsActivity::class.java.name,null,false)
            ui { SearchActivity::class.java.getDeclaredMethod("openSeries",XtreamSeries::class.java).apply { isAccessible=true }
                .invoke(search,XtreamSeries(1,"Feedback Show",1,null,null)) }
            host = i.waitForMonitorWithTimeout(monitor,8_000) as? SeriesDetailsActivity ?: error("Search did not open series")
            i.removeMonitor(monitor)
            var activity = host!!
            waitFor("Malformed optional metadata prevented episode display") { ui { activity.findViewById<RecyclerView>(R.id.rvEpisodes).adapter?.itemCount == 1 } }
            val parsed = SeriesDetailsActivity::class.java.getDeclaredMethod("parseEpisode",com.google.gson.JsonElement::class.java,String::class.java).apply { isAccessible=true }
            val episode = ui { parsed.invoke(activity,com.google.gson.JsonParser.parseString("""{"id":"77","title":"Fixture","direct_source":"","url":"https://example.org/77.mp4"}"""),"1") as XtreamEpisode }
            check(episode.directUrl == "https://example.org/77.mp4") { "Blank alias swallowed episode URL" }
            val playerMonitor = i.addMonitor(MainActivity::class.java.name,null,false)
            ui { activity.findViewById<RecyclerView>(R.id.rvEpisodes).scrollToPosition(0) }
            waitFor("Episode row not attached") { ui { activity.findViewById<RecyclerView>(R.id.rvEpisodes).findViewHolderForAdapterPosition(0) != null } }
            ui { activity.findViewById<RecyclerView>(R.id.rvEpisodes).findViewHolderForAdapterPosition(0)!!.itemView.performClick() }
            i.waitForMonitorWithTimeout(playerMonitor,8_000) as? MainActivity ?: error("Episode did not open player")
            i.removeMonitor(playerMonitor)
            fun foregroundMain(): MainActivity? = ui {
                val ref=GreenStreemApplication::class.java.getDeclaredField("foregroundActivity").apply { isAccessible=true }.get(c.applicationContext) as? java.lang.ref.WeakReference<*>
                ref?.get() as? MainActivity
            }
            waitFor("Player did not resume") { foregroundMain()!=null }
            val playerActivity=foregroundMain()!!
            try {
                val failure = MainActivity::class.java.getDeclaredField("vodFailureDialog").apply { isAccessible=true }
                waitFor("Provider 404 left a black player instead of Retry",20_000) { ui { (failure.get(playerActivity) as? android.app.AlertDialog)?.isShowing == true } }
                episodeAvailable.set(true)
                ui { (failure.get(playerActivity) as android.app.AlertDialog).getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick() }
                val playerField = MainActivity::class.java.getDeclaredField("player").apply { isAccessible=true }
                waitFor("Episode retry did not play recovered provider stream",20_000) { ui { (playerField.get(playerActivity) as? androidx.media3.exoplayer.ExoPlayer)?.isPlaying == true } }
            } finally { ui { playerActivity.finish() } }
            ui { activity.finish(); search.finish() }
            // Both HTTP failures and malformed JSON must use the working playlist fallback.
            for (id in listOf(2,3,4)) {
                activity = i.startActivitySync(Intent(c,SeriesDetailsActivity::class.java).putExtra("series_id",id)
                    .putExtra("series_name","Feedback Show").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SeriesDetailsActivity
                host = activity
                waitFor("Series $id did not recover through playlist",35_000) { ui { activity.findViewById<RecyclerView>(R.id.rvEpisodes).adapter?.itemCount == 1 } }
                ui { activity.finish() }
            }
            retry.set(true)
            activity = i.startActivitySync(Intent(c,SeriesDetailsActivity::class.java).putExtra("series_id",6)
                .putExtra("series_name","Unavailable Show").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SeriesDetailsActivity
            host = activity
            waitFor("Missing retry after provider/fallback failure") { ui { activity.findViewById<TextView>(R.id.tvSeriesStatus).isFocusable } }
            // Same screen can retry a recovered provider without reopening Search.
            ui { SeriesDetailsActivity::class.java.getDeclaredField("seriesId").apply { isAccessible=true }.setInt(activity,5)
                activity.findViewById<View>(R.id.tvSeriesStatus).performClick() }
            waitFor("Retry did not recover episodes") { ui { activity.findViewById<RecyclerView>(R.id.rvEpisodes).adapter?.itemCount == 1 } }
            check(ui { activity.findViewById<View>(R.id.tvSeriesStatus).visibility == View.GONE })
            testPlayingRows(activity)
            ui { activity.finish() }
            testPause(server.listeningPort)
            testArchive(server.listeningPort,media.size.toLong())
        } finally {
            host?.let { a -> ui { a.finish() } }
            server.stop()
        }
    }
    private fun testPause(port: Int) {
        val url = "http://127.0.0.1:$port/pause.m3u8"
        PlaylistProfilesManager.upsertProfileAndActivate(c,PlaylistProfilesManager.createProfile("Pause fixture",url,"",""))
        c.getSharedPreferences("iptv_prefs",0).edit().putString("playlist_type","m3u")
            .putString("m3u_url",url).putBoolean("has_playlist",true).putBoolean("playlist_enabled",true).commit()
        val main = i.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            val field = MainActivity::class.java.getDeclaredField("player").apply { isAccessible=true }
            ui { main.playChannel(Channel(id=900,name="Pause fixture",group="Fixture",streamUrl=url),false) }
            waitFor("Buffered live fixture did not start",30_000) { ui { (field.get(main) as? androidx.media3.exoplayer.ExoPlayer)?.isPlaying == true } }
            check(LivePauseService.readyUrl(url)!=null) { "Playback fell back instead of using disk buffer" }
            // Opening the same playing guide row enters full-screen on TVs.
            ui { main.playChannel(Channel(id=900,name="Pause fixture",group="Fixture",streamUrl=url),true) }
            openControls(main)
            val tv=c.packageManager.hasSystemFeature("android.software.leanback")
            if(tv)i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) else tap(main.findViewById(R.id.btnMoviePlayPause))
            waitFor("Play/Pause did not pause") { ui { !(field.get(main) as androidx.media3.exoplayer.ExoPlayer).playWhenReady } }
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK) // Close first-use explanation, keeping playback paused.
            val pausedPosition = ui { (field.get(main) as androidx.media3.exoplayer.ExoPlayer).currentPosition }
            Thread.sleep(1200)
            ui {
                val player = field.get(main) as androidx.media3.exoplayer.ExoPlayer
                check(!player.playWhenReady)
                check(kotlin.math.abs(player.currentPosition-pausedPosition)<100) { "Position advanced while paused" }
                // A stale watchdog must not mistake intentional pause for a freeze.
                MainActivity::class.java.getDeclaredField("lastLivePlaybackAdvancedAtMs").apply { isAccessible=true }.setLong(main,0)
                MainActivity::class.java.getDeclaredMethod("checkLivePlaybackStall").apply { isAccessible=true }.invoke(main)
                check(!player.playWhenReady)
            }
            if(tv)i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) else tap(main.findViewById(R.id.btnMoviePlayPause))
            waitFor("Resume did not advance from pause") { ui { (field.get(main) as androidx.media3.exoplayer.ExoPlayer).currentPosition > pausedPosition+400 } }
            openControls(main)
            ui {
                check(main.findViewById<View>(R.id.btnLiveGoLive).visibility==View.VISIBLE)
                check(!main.findViewById<TextView>(R.id.tvMovieControlsTitle).text.contains("Mbps"))
            }
            tap(main.findViewById(R.id.btnLiveGoLive))
            check(LivePauseService.pausedAtSeconds==null)
            check(LivePauseService.buffer!!.savedBytes()>0)
            val rawUrl="http://127.0.0.1:$port/live.ts"
            ui { main.playChannel(Channel(id=901,name="Changed channel",group="Fixture",streamUrl=rawUrl),false) }
            waitFor("Channel switch did not clear old pause") { LivePauseService.channelUrl!=url && LivePauseService.pausedAtSeconds==null }
            waitFor("Raw TS channel did not play through pause buffer",35_000) { ui {
                val player=field.get(main) as androidx.media3.exoplayer.ExoPlayer
                LivePauseService.readyUrl(rawUrl)!=null && player.isPlaying && player.currentMediaItem?.localConfiguration?.uri?.host=="127.0.0.1"
            } }
            c.getSharedPreferences("iptv_prefs",0).edit().putString("playlist_type","xtream")
                .putString("server_url","http://127.0.0.1:$port").putString("username","fixture").putString("password","fixture").commit()
            XtreamManager.initFromPrefs(c)
            ui {
                MainActivity::class.java.getDeclaredMethod("resumeLastChannel",Long::class.javaPrimitiveType).apply { isAccessible=true }.invoke(main,902L)
                // Xtream's existing URL policy tries the default-port endpoint first.
                // Assert startup enters capture for that chosen URL; raw-TS playback
                // itself is verified against the reachable fixture immediately above.
                val selected=MainActivity::class.java.getDeclaredField("currentLivePlaybackUrl").apply { isAccessible=true }.get(main) as String
                check(selected.endsWith("/902.ts") && LivePauseService.channelUrl==selected) { "Last-channel startup bypassed live pause" }
                check((MainActivity::class.java.getDeclaredField("livePauseJob").apply { isAccessible=true }.get(main) as? kotlinx.coroutines.Job)?.isActive==true)
            }
        } finally { ui { main.finish() } }
    }
    private fun testArchive(port: Int,segmentBytes: Long) {
        val folder=java.io.File(c.cacheDir,"pause-retention-fixture")
        val archive=LivePauseBuffer("http://127.0.0.1:$port/pause.m3u8",emptyMap(),folder,
            windowSeconds=9.0,maxBytes=segmentBytes*4,reserveBytes=0)
        try {
            waitFor("Rolling archive did not advance beyond its window",20_000) { archive.totalSeconds>15 }
            check(archive.savedSeconds()<=9.001)
            check(archive.savedBytes()<=segmentBytes*4)
            check(archive.earliestSeconds()>0)
            check(archive.manifest().contains("#EXT-X-DISCONTINUITY"))
            val retained=folder.listFiles()!!.size
            check(retained<=4) { "Evicted segments remained on storage: $retained" }
        } finally { archive.close() }
        check(!folder.exists()) { "Ending pause left temporary video behind" }
        val lowFolder=java.io.File(c.cacheDir,"pause-low-storage-fixture")
        val unavailable=LivePauseBuffer("http://127.0.0.1:$port/pause.m3u8",emptyMap(),lowFolder,
            reserveBytes=c.cacheDir.usableSpace+1024*1024)
        try { waitFor("Low storage did not stop capture safely") { unavailable.failure!=null } }
        finally { unavailable.close() }
        check(!lowFolder.exists())
    }
    private fun testPlayingRows(activity: SeriesDetailsActivity) {
        val rows = activity.findViewById<RecyclerView>(R.id.rvEpisodes)
        val adapter = EpgRowAdapter(10,ScrollSync(),false,220,64,{null},{_,_->},{_,_->},{_,_->},{})
        val now = System.currentTimeMillis()/1000
        val channels = (1..100).map { Channel(id=it.toLong(),name="Channel $it",logoUrl="",group="Fixture",streamUrl="http://example.org/$it.ts",number=it) }
        val listing = XtreamEpgListing(id="1",epgId="1",description="",start="",end="",title="Current program",startTimestamp=now-1800,stopTimestamp=now+1800)
        ui { rows.adapter=adapter; adapter.setData(channels,channels.associate { it.id.toInt() to listOf(listing) }); adapter.setCurrentPlayingChannelId(1) }
        waitFor("Guide rows not rendered") { ui { rows.findViewHolderForAdapterPosition(1) != null } }
        fun row(pos: Int) = rows.findViewHolderForAdapterPosition(pos) as EpgRowAdapter.VH
        ui {
            check(row(0).channelInfo.background != null)
            check(row(1).channelInfo.background == null)
            row(1).container.getChildAt(0).requestFocus()
            check(row(0).channelInfo.background != null) { "Playing row lost marker when cursor moved" }
            check(row(1).container.getChildAt(0).isFocused)
            rows.scrollToPosition(70)
        }
        waitFor("Rows did not recycle") { ui { rows.findViewHolderForAdapterPosition(70) != null } }
        ui { check(row(70).channelInfo.background == null); rows.scrollToPosition(0) }
        waitFor("Playing row did not return") { ui { rows.findViewHolderForAdapterPosition(0) != null } }
        ui { check(row(0).channelInfo.background != null); adapter.setCurrentPlayingChannelId(2) }
        i.waitForIdleSync()
        ui { check(row(0).channelInfo.background == null); check(row(1).channelInfo.background != null) }
    }
}
