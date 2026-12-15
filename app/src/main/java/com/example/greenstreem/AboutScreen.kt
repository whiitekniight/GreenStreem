package com.example.greenstreem

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

internal object AboutScreen {
    fun show(activity: AppCompatActivity) {
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density + 0.5f).toInt()
        val scroll = ScrollView(activity).apply {
            setBackgroundColor(0xff101820.toInt())
            isFillViewport = true
        }
        val frame = LinearLayout(activity).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val width = (activity.resources.displayMetrics.widthPixels - dp(32)).coerceIn(dp(200), dp(720))
        frame.addView(content, LinearLayout.LayoutParams(width, -2))
        scroll.addView(frame)

        fun label(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(activity).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        fun paragraph(value: String) {
            content.addView(label(value, 16f, 0xffc5d0da.toInt()).apply {
                setPadding(0, dp(6), 0, dp(12))
            })
        }
        fun heading(value: String) {
            content.addView(label(value, 20f, AppearanceTheme.accentColor(activity), true).apply {
                setPadding(0, dp(16), 0, dp(4))
            })
        }
        fun action(value: String, click: () -> Unit) {
            content.addView(Button(activity).apply {
                text = value
                isAllCaps = false
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setTextColor(Color.WHITE)
                backgroundTintList = null
                background = AppearanceTheme.buttonBackground(activity)
                setPadding(dp(16), 0, dp(16), 0)
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(6) })
        }
        val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ImageView(activity).apply {
            setImageResource(R.mipmap.ic_launcher)
            contentDescription = null
        }, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(16) })
        val identity = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        identity.addView(label("GreenStreem", 26f, Color.WHITE, true))
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        identity.addView(label("IPTV Player · Version ${info.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})", 15f, 0xffc5d0da.toInt()))
        header.addView(identity, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header)
        heading("Release notes")
        paragraph("The guide now follows the focused card with a colored outline. Movie and search posters fit portrait screens. The About page now includes support and license information.")
        if (!BuildConfig.PLAY_STORE_BUILD) {
            action("Check for updates") {
                activity.lifecycleScope.launch { AppUpdater.checkForUpdates(activity, manual = true) }
            }
        }
        heading("Project details")
        paragraph("GreenStreem is a player for your own authorized IPTV sources. Content and guide data depend on your provider.")
        action("GreenStreem website") { open(activity, "https://greenstreemlabs.com/") }
        action("Contact support") {
            open(activity, "mailto:support@greenstreemlabs.com?subject=GreenStreem%20support", true)
        }
        heading("Open source licenses")
        paragraph("GreenStreem uses open source libraries. Select a library to view its license information.")
        action("View licenses") {
            val entries = linkedMapOf(
                "AndroidX and Media3 · Apache 2.0" to "https://www.apache.org/licenses/LICENSE-2.0",
                "Retrofit and OkHttp · Apache 2.0" to "https://square.github.io/okhttp/",
                "Glide · BSD and other terms" to "https://github.com/bumptech/glide/blob/master/LICENSE",
                "jcifs-ng · LGPL" to "https://github.com/AgNO3/jcifs-ng",
                "Jellyfin FFmpeg decoder · license information" to "https://github.com/jellyfin/jellyfin-androidx-media",
                "NanoHTTPD · BSD" to "https://github.com/NanoHttpd/nanohttpd"
            )
            AlertDialog.Builder(activity).setTitle("Open source licenses")
                .setItems(entries.keys.toTypedArray()) { _, index ->
                    open(activity, entries.values.elementAt(index))
                }.setNegativeButton("Close", null).show()
        }
        activity.setContentView(scroll)
        ScreenBack.install(activity)
    }

    private fun open(activity: AppCompatActivity, address: String, email: Boolean = false) {
        val intent = Intent(if (email) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, Uri.parse(address))
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, "No app is available to open this link", Toast.LENGTH_LONG).show()
        }
    }
}
