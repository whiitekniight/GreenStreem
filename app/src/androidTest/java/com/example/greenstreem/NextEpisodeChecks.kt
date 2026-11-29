package com.example.greenstreem

import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.view.View
import fi.iki.elonen.NanoHTTPD

internal class NextEpisodeChecks(private val i: Instrumentation) {
    private val c get()=i.targetContext
    private fun <T> ui(block:()->T):T { var result:T?=null;i.runOnMainSync { result=block() };@Suppress("UNCHECKED_CAST") return result as T }
    private fun waitFor(message:String,timeout:Long=20_000,check:()->Boolean) {
        val end=SystemClock.uptimeMillis()+timeout
        while(SystemClock.uptimeMillis()<end) { if(check())return;Thread.sleep(100) }
        error(message)
    }
    private fun player(a:MainActivity)=MainActivity::class.java.getDeclaredField("player").apply { isAccessible=true }.get(a) as androidx.media3.exoplayer.ExoPlayer
    private fun key(a:MainActivity)=MainActivity::class.java.getDeclaredField("currentVodResumeKey").apply { isAccessible=true }.get(a)
    private fun seek(a:MainActivity,remaining:Long) = ui {
        val p=player(a)
        MainActivity::class.java.getDeclaredMethod("seekMovieBy",Long::class.javaPrimitiveType,Boolean::class.javaPrimitiveType)
            .apply { isAccessible=true }.invoke(a,p.duration-p.currentPosition-remaining,false)
    }
    fun run() {
        check(c.packageName.endsWith(".feedbackcheck"))
        val bytes=i.context.assets.open("feedback-vod.mp4").use { it.readBytes() }
        val server=object:NanoHTTPD("127.0.0.1",0) {
            override fun serve(s:IHTTPSession):Response {
                val range=RecordingByteRange.parse(s.headers["range"],bytes.size.toLong())
                return newFixedLengthResponse(if(s.headers.containsKey("range"))Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                    "video/mp4",bytes.inputStream().apply { skip(range.start) },range.length).apply {
                    addHeader("Accept-Ranges","bytes")
                    if(s.headers.containsKey("range"))addHeader("Content-Range","bytes ${range.start}-${range.start+range.length-1}/${bytes.size}")
                }
            }
        }
        server.start(30_000,true)
        val urls=arrayListOf("http://127.0.0.1:${server.listeningPort}/one.mp4","http://127.0.0.1:${server.listeningPort}/two.mp4")
        val keys=arrayListOf("series_1_s1_ep1","series_1_s1_ep2")
        c.getSharedPreferences("iptv_prefs",0).edit().clear().putBoolean("pro_unlocked",true)
            .putBoolean("updater_auto_check",false).putBoolean("autoplay_last_channel",true)
            .putBoolean("has_playlist",true).putBoolean("playlist_enabled",true).putString("playlist_type","xtream")
            .putString("server_url","http://127.0.0.1:${server.listeningPort}").putString("username","fixture").putString("password","fixture").commit()
        val intent=Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("play_url",urls[0]).putExtra("media_title","Fixture episode 1").putExtra("resume_key",keys[0])
            .putStringArrayListExtra("series_episode_urls",urls).putStringArrayListExtra("series_episode_titles",arrayListOf("Episode 1","Episode 2"))
            .putStringArrayListExtra("series_episode_keys",keys).putExtra("series_episode_index",0).putExtra("series_return_id",1)
        var main=i.startActivitySync(intent) as MainActivity
        try {
            waitFor("Fresh series did not play") { ui { player(main).isPlaying && player(main).duration>30_000 } }
            ui { player(main).pause() };seek(main,20_000)
            check(ui { !main.findViewById<View>(R.id.nextEpisodePrompt).isShown })
            ui { player(main).play() }
            waitFor("Fresh series: no Start Now after seeking past final ten seconds",16_000) { ui { main.findViewById<View>(R.id.nextEpisodePrompt).isShown } }
            // Reopen without playback extras, matching last-episode startup on Shield.
            ui { main.finish() }
            main=i.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            waitFor("Reopened episode did not resume") { ui { key(main)==keys[0] && player(main).isPlaying } }
            check(ui { MainActivity::class.java.getDeclaredMethod("hasNextSeriesEpisode").apply { isAccessible=true }.invoke(main) as Boolean }) {
                "Reopened episode lost the next-episode queue"
            }
            ui { player(main).pause() };seek(main,20_000);ui { player(main).play() }
            waitFor("Resumed series: no Start Now after final-ten-second seek",16_000) { ui { main.findViewById<View>(R.id.nextEpisodePrompt).isShown } }
            ui { main.findViewById<View>(R.id.btnNextEpisodeStart).performClick() }
            waitFor("Start Now did not play the following episode") { ui { key(main)==keys[1] && player(main).isPlaying } }
            ui { main.finish() }
            val p=c.getSharedPreferences("iptv_prefs",0)
            val base=XtreamManager.baseUrl
            val m3u="$base/get.php?username=fixture&password=fixture&type=m3u_plus&output=ts"
            val cacheKey="series_fallback_${"$base|fixture|$m3u".hashCode()}_1_fixture"
            val edit=p.edit()
            p.all.keys.filter { it.startsWith("series_playback_queue_") }.forEach { edit.remove(it) }
            val episodes=mapOf("1" to listOf(
                XtreamEpisode("1","Episode 1","mp4",1,1,urls[0]),
                XtreamEpisode("2","Episode 2","mp4",1,2,urls[1])))
            edit.putString(cacheKey,com.google.gson.Gson().toJson(episodes)).putLong("${cacheKey}_at",System.currentTimeMillis())
                .putString("last_playback_url",urls[0]).putString("last_playback_resume_key",keys[0]).commit()
            main=i.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            waitFor("Legacy saved episode did not resume") { ui { key(main)==keys[0] && player(main).isPlaying } }
            check(ui { MainActivity::class.java.getDeclaredMethod("hasNextSeriesEpisode").apply { isAccessible=true }.invoke(main) as Boolean }) {
                "Existing 1.9.75 episode catalog did not restore next-episode queue"
            }
            seek(main,8_000)
            waitFor("Legacy episode: seek into final ten seconds did not show Start Now",3_000) { ui { main.findViewById<View>(R.id.nextEpisodePrompt).isShown } }
            // Restoring another provider/account must not reuse this queue.
            p.edit().putString("username","different-account").commit()
            XtreamManager.initFromPrefs(c)
            check(SeriesPlaybackQueue.restore(c,keys[0],urls[0])==null)
        } finally { ui { main.finish() };server.stop() }
    }
}
