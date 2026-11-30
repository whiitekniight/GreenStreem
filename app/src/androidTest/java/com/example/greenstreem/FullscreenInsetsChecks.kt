package com.example.greenstreem

import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

internal class FullscreenInsetsChecks(private val i: Instrumentation) {
    private fun <T> ui(block: () -> T): T {
        var result: T? = null
        i.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    fun run() {
        val c = i.targetContext
        check(c.packageName.endsWith(".feedbackcheck"))
        c.getSharedPreferences("iptv_prefs", 0).edit().clear()
            .putString("ui_mode", "mobile").putBoolean("pro_unlocked", true)
            .putBoolean("updater_auto_check", false).putBoolean("has_playlist", true)
            .putBoolean("playlist_enabled", true).putString("playlist_type", "xtream")
            .putString("server_url", "http://127.0.0.1:1").putString("username", "fixture")
            .putString("password", "fixture").commit()
        val bytes=i.context.assets.open("feedback-vod.mp4").use { it.readBytes() }
        val server=object:fi.iki.elonen.NanoHTTPD("127.0.0.1",0) {
            override fun serve(s:IHTTPSession):Response {
                if (!s.uri.endsWith(".mp4")) return newFixedLengthResponse("[]")
                val range=RecordingByteRange.parse(s.headers["range"],bytes.size.toLong())
                return newFixedLengthResponse(if(s.headers.containsKey("range"))Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                    "video/mp4",bytes.inputStream().apply { skip(range.start) },range.length).apply {
                    addHeader("Accept-Ranges","bytes")
                    if(s.headers.containsKey("range")) addHeader("Content-Range","bytes ${range.start}-${range.start+range.length-1}/${bytes.size}")
                }
            }
        }
        server.start(5000,true)
        val a = i.startActivitySync(Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("play_url", "http://127.0.0.1:${server.listeningPort}/fixture.mp4")
            .putExtra("media_title", "Fullscreen fixture").putExtra("resume_key", "movie_fixture")) as MainActivity
        fun rect(v: View) = Rect().also { val xy=IntArray(2);v.getLocationInWindow(xy);it.set(xy[0],xy[1],xy[0]+v.width,xy[1]+v.height) }
        val tv = c.packageManager.hasSystemFeature("android.software.leanback")
        try {
            val deadline=android.os.SystemClock.uptimeMillis()+15000
            while (!ui { (MainActivity::class.java.getDeclaredField("player").apply { isAccessible=true }.get(a) as androidx.media3.exoplayer.ExoPlayer).isPlaying }) {
                check(android.os.SystemClock.uptimeMillis()<deadline) { "Playback fixture did not start" }
                Thread.sleep(100)
            }
            for (orientation in if (tv) listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) else listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)) {
                ui { a.requestedOrientation = orientation }
                Thread.sleep(1800); i.waitForIdleSync()
                ui {
                    MainActivity::class.java.getDeclaredMethod("showMovieControls", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                        .apply { isAccessible=true }.invoke(a, false, true)
                    a.findViewById<View>(R.id.btnLiveGoLive).visibility = View.VISIBLE
                    a.findViewById<View>(R.id.btnLiveRewind).visibility = View.VISIBLE
                    MainActivity::class.java.getDeclaredMethod("keepMovieControlsVisible").apply { isAccessible=true }.invoke(a)
                    val tick=MainActivity::class.java.getDeclaredField("movieControlsTickRunnable").apply { isAccessible=true }.get(a) as? Runnable
                    val handler=MainActivity::class.java.getDeclaredField("movieControlsHandler").apply { isAccessible=true }.get(a) as android.os.Handler
                    tick?.let { handler.removeCallbacks(it) }
                }
                i.waitForIdleSync(); Thread.sleep(200)
                ui {
                    val bar = a.findViewById<View>(R.id.movieControlsBar)
                    val actions = a.findViewById<PlaybackControlsLayout>(R.id.movieControlsButtons)
                    check(actions.parent !is android.widget.HorizontalScrollView) { "Phone buttons still scroll sideways" }
                    check(rect(a.findViewById(android.R.id.content)).contains(rect(bar))) { "Playback bar outside window: ${rect(bar)}" }
                    for (n in 0 until actions.childCount) {
                        val button=actions.getChildAt(n)
                        if (button.visibility == View.GONE) continue
                        check(rect(bar).contains(rect(button))) { "Playback button clipped: ${button.id}: ${rect(button)} / ${rect(bar)}" }
                        check(button.height >= (44 * c.resources.displayMetrics.density).toInt()) { "Touch target too small" }
                    }
                    check(a.findViewById<View>(R.id.btnMovieSettings).isShown) { "Playback action hidden" }
                    val visible=(0 until actions.childCount).map { actions.getChildAt(it) }.filter { it.isShown }
                    visible.groupBy { it.top }.values.forEach { row ->
                        row.sortedBy { it.left }.zipWithNext().forEach { (left,right) ->
                            check(right.left-left.right >= (8*c.resources.displayMetrics.density).toInt()) { "Button outlines touch" }
                        }
                    }
                    if (!tv && c.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                        check(bar.height <= (120*c.resources.displayMetrics.density).toInt()) { "Phone controls are not compact" }
                    }
                }
                i.uiAutomation.takeScreenshot()?.let { bitmap ->
                    File(c.filesDir, "controls-$orientation.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    bitmap.recycle()
                }
                if (tv) {
                    val actions=a.findViewById<PlaybackControlsLayout>(R.id.movieControlsButtons)
                    val rows=ui { (0 until actions.childCount).map { actions.getChildAt(it) }.filter { it.isShown }.groupBy { it.top }.toSortedMap().values.map { row -> row.sortedBy { it.left } } }
                    check(rows.size==2) { "Shield controls should fit in two rows" }
                    for (row in rows) {
                        ui { row.first().requestFocus() }
                        for (button in row.drop(1)) {
                            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
                            check(ui { button.hasFocus() }) { "Remote could not reach action ${button.id}" }
                        }
                    }
                    ui { rows.first().first().requestFocus() }
                    i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
                    check(ui { rows.last().first().hasFocus() }) { "Remote cannot move between control rows" }
                }
                ui {
                    val content=a.findViewById<View>(android.R.id.content)
                    val player=a.findViewById<View>(R.id.playerView)
                    check(rect(content)==rect(player)) { "Video does not fill content: ${rect(content)} / ${rect(player)}" }
                    check(content.paddingLeft+content.paddingTop+content.paddingRight+content.paddingBottom==0)
                    if (!tv) {
                    val synthetic=WindowInsetsCompat.Builder()
                        .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 30, 48, 24))
                        .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout(), Insets.of(60, 0, 0, 0)).build()
                    repeat(2) { ViewCompat.dispatchApplyWindowInsets(content, synthetic) }
                    val guide=a.findViewById<View>(R.id.epgOverlay).layoutParams as android.view.ViewGroup.MarginLayoutParams
                    check(guide.leftMargin==60 && guide.topMargin==30 && guide.rightMargin==48 && guide.bottomMargin==24) { "Guide insets wrong or accumulated" }
                    check(rect(content)==rect(player)) { "Insets moved fullscreen video" }
                    ViewCompat.requestApplyInsets(content)
                    }
                }
            }
        } finally { ui { a.finish() }; server.stop() }
    }
}
