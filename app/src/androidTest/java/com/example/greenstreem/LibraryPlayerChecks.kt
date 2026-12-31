package com.example.greenstreem

import android.app.Dialog
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import fi.iki.elonen.NanoHTTPD
import java.io.File

/** Uses a private playlist in the separate .feedbackcheck app. No provider login. */
internal class LibraryPlayerChecks(private val i: Instrumentation) {
    private val c = i.targetContext
    private fun <T> ui(block: () -> T): T {
        var result: T? = null
        i.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun until(message: String, ok: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!ui(ok)) {
            if (SystemClock.elapsedRealtime() - start > 9000) {
                screenshot("failure")
                error(message)
            }
            Thread.sleep(100)
        }
    }
    private fun screenshot(name: String) {
        i.waitForIdleSync()
        SystemClock.sleep(250)
        val bitmap = i.uiAutomation.takeScreenshot() ?: return
        File(c.cacheDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }

    fun run() {
        check(c.packageName.endsWith(".feedbackcheck"))
        val provider = object: NanoHTTPD("127.0.0.1",0) {
            override fun serve(s: IHTTPSession): Response {
                val host = "http://127.0.0.1:$listeningPort"
                return newFixedLengthResponse(Response.Status.OK,"audio/x-mpegurl",
                    "#EXTM3U\n#EXTINF:-1 group-title=\"Live\",Sample TV\n$host/live/a.ts\n" +
                    "#EXTINF:-1 group-title=\"Movies\",Sample Movie\n$host/movie/a.mp4\n" +
                    "#EXTINF:-1 group-title=\"Series\",Sample Series S01E01\n$host/series/s.mp4\n")
            }
        }
        provider.start(5000,true)
        var main: MainActivity? = null
        try {
            val url="http://127.0.0.1:${provider.listeningPort}/playlist.m3u"
            val prefs = c.getSharedPreferences("iptv_prefs",0)
            prefs.edit().clear().putString("ui_mode","tv").putBoolean("pro_unlocked",true)
                .putBoolean("updater_auto_check",false).putBoolean("autoplay_last_channel",false).commit()
            PlaylistProfilesManager.upsertProfileAndActivate(c,PlaylistProfilesManager.createProfile("Search fixture",url,"",""))
            prefs.edit().putString("playlist_type","m3u").putString("m3u_url",url)
                .putBoolean("has_playlist",true).putBoolean("playlist_enabled",true).commit()
            val activity = i.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            main = activity
            until("No active test window") { activity.hasWindowFocus() }
            val display = ui {
                MainActivity::class.java.getDeclaredMethod("showDisplayModeDialog").apply { isAccessible = true }
                    .invoke(activity) as Dialog
            }
            val list = ui { display.findViewById<ListView>(android.R.id.list) }
            until("No visible display choices") { list.hasWindowFocus() && list.childCount > 0 }
            val width = activity.resources.displayMetrics.widthPixels
            val height = activity.resources.displayMetrics.heightPixels
            until("Expected Full as the default") { list.selectedItemPosition == 1 && list.hasFocus() }
            screenshot("default-display")
            i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
            for (pos in 0 until ui { list.count }) {
                if (pos != 0) i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
                until("Remote unable to reach option $pos") {
                    val row = list.selectedView
                    if (list.selectedItemPosition != pos || row == null) return@until false
                    val xy = IntArray(2)
                    row.getLocationOnScreen(xy)
                    xy[0] >= width / 50 && xy[0] + row.width <= width * 38 / 100 &&
                        xy[1] >= 0 && xy[1] + row.height <= height && row.width <= list.width &&
                        row.findViewById<TextView>(R.id.tvDisplayModeTitle).text.isNotBlank()
                }
                if (pos == 4) screenshot("display")
                if (pos == 8) screenshot("last-display")
            }
            ui { display.cancel() }
            until("No guide window") { activity.hasWindowFocus() }
            val search = activity.findViewById<TextView>(R.id.librarySearch)
            for ((nav, label) in listOf(R.id.navMovies to "Movies", R.id.navSeries to "Series", R.id.navSearch to "All")) {
                val monitor = i.addMonitor(SearchActivity::class.java.name, null, false)
                ui { activity.findViewById<View>(nav).performClick() }
                if (label != "All") {
                    val rv = activity.findViewById<RecyclerView>(R.id.rvCategories)
                    until("Missing search entry in $label") {
                        search.isShown && search.text.toString().contains(label) &&
                            (rv.adapter?.itemCount ?: 0) >= 3 && rv.findViewHolderForAdapterPosition(0) != null
                    }
                    until("No focused category in $label") { rv.hasFocus() || search.hasFocus() }
                    i.waitForIdleSync()
                    for (step in 1..5) {
                        if (ui { search.hasFocus() }) break
                        i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
                        i.waitForIdleSync()
                        Thread.sleep(200)
                    }
                    until("Up did not reach $label search") { search.hasFocus() }
                    i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
                    until("Down did not return to first category") { rv.findViewHolderForAdapterPosition(0)?.itemView?.hasFocus() == true }
                    i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
                    until("Could not return to $label search") { search.hasFocus() }
                    screenshot("rail-$label")
                    i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                }
                val screen = i.waitForMonitorWithTimeout(monitor,6000) as? SearchActivity ?: error("No $label search")
                until("Search not ready") { screen.hasWindowFocus() }
                ui {
                    check(screen.findViewById<View>(R.id.searchFilterScroll).isShown == (label == "All"))
                    screen.findViewById<EditText>(R.id.etSearch).setText("Sample")
                }
                until("Wrong result scope for $label") {
                    val status = screen.findViewById<TextView>(R.id.searchStatus).text.toString()
                    status == if (label == "All") "3 results" else "1 result"
                }
                val results = screen.findViewById<RecyclerView>(R.id.rvSearchResults)
                until("Missing matches for $label") {
                    val text = results.findViewsWithTextForCheck()
                    ("Sample Movie" in text) == (label != "Series") &&
                        ("Sample Series" in text) == (label != "Movies")
                }
                screenshot("search-$label")
                ui { screen.finish() }
                until("No library after Back") { activity.hasWindowFocus() }
            }
        } finally {
            ui { main?.finish() }
            provider.stop()
        }
    }
    private fun View.findViewsWithTextForCheck(): String {
        val views = arrayListOf<View>()
        findViewsWithText(views, "Sample", View.FIND_VIEWS_WITH_TEXT)
        return views.filterIsInstance<TextView>().joinToString(" ") { it.text }
    }
}
