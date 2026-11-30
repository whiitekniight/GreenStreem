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
        val media = File(c.filesDir, "fullscreen-fixture.mp4")
        i.context.assets.open("feedback-vod.mp4").use { input -> media.outputStream().use { input.copyTo(it) } }
        val a = i.startActivitySync(Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("play_url", media.toURI().toString())
            .putExtra("media_title", "Fullscreen fixture").putExtra("resume_key", "movie_fixture")) as MainActivity
        fun rect(v: View) = Rect().also { val xy=IntArray(2);v.getLocationInWindow(xy);it.set(xy[0],xy[1],xy[0]+v.width,xy[1]+v.height) }
        try {
            for (orientation in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)) {
                ui { a.requestedOrientation = orientation }
                Thread.sleep(1800); i.waitForIdleSync()
                ui {
                    val content=a.findViewById<View>(android.R.id.content)
                    val player=a.findViewById<View>(R.id.playerView)
                    check(rect(content)==rect(player)) { "Video does not fill content: ${rect(content)} / ${rect(player)}" }
                    check(content.paddingLeft+content.paddingTop+content.paddingRight+content.paddingBottom==0)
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
        } finally { ui { a.finish() }; media.delete() }
    }
}
