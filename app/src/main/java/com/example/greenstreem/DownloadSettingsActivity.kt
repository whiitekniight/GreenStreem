package com.example.greenstreem

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class DownloadSettingsActivity : AppCompatActivity() {
    private lateinit var destination: TextView
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var progress: ProgressBar
    private lateinit var stop: TextView
    private lateinit var primary: View
    private val narrow get() = resources.configuration.screenWidthDp < 600
    private fun px(n: Int) = (resources.displayMetrics.density * n).toInt()

    private fun label(value: String, size: Int, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ProFeatureGate.require(this, "Movie downloads are available in GreenStreem Pro.")) return
        val pad = px(if (narrow) 16 else 28)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, px(18), pad, px(22))
        }
        fun section(horizontal: Boolean = false, strength: Float = 0f): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                if (horizontal) gravity = Gravity.CENTER_VERTICAL
                if (strength > 0) {
                    background = AppearanceTheme.panel(this@DownloadSettingsActivity, strength, 16)
                    setPadding(px(18), px(15), px(18), px(15))
                }
            }
            root.addView(row, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = px(14) })
            return row
        }
        val header = section(true)
        header.addView(storageChip("‹  Back") { finish() })
        header.addView(label("Movie downloads", if (narrow) 20 else 25, bold = true).apply {
            setPadding(px(14), 0, 0, 0)
        })
        (header.getChildAt(1).layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f }
        val openLibrary = storageChip("My Downloads", tint = 0xff3756c5.toInt()) {
            startActivity(android.content.Intent(this, MyDownloadsActivity::class.java))
        }
        if (narrow) section().addView(openLibrary) else header.addView(openLibrary)
        val current = section(strength = .68f)
        current.addView(label("SAVING MOVIES TO", 13, 0xffdce9ff.toInt(), true))
        destination = label("", if (narrow) 17 else 21, bold = true).apply { setPadding(0, px(6), 0, px(6)) }
        current.addView(destination)
        current.addView(label("Changing this folder affects new movie downloads only.", 15, 0xffe4ecff.toInt()))

        val choices = section(horizontal = !narrow)
        fun add(text: String, color: Int, action: RecordingSetup.() -> Unit): View {
            val button = storageChip(text, tint = color) {
                RecordingSetup(this@DownloadSettingsActivity, ::showFolder).action()
            }
            choices.addView(button, LinearLayout.LayoutParams(if (narrow) -1 else 0, -2, if (narrow) 0f else 1f).apply {
                if (choices.childCount != 0) {
                    if (narrow) topMargin = px(8) else marginStart = px(12)
                }
            })
            return button
        }
        val nas = add("Download to NAS", 0xff334ea3.toInt()) { start(false) }
        val usb = add("Download to USB", 0xff116659.toInt()) { start(true) }
        val device = add("Device storage", 0xff674092.toInt()) { device() }
        val folder = MovieFolder.current(this)
        primary = when {
            folder is MovieFolder.Nas -> nas
            folder is MovieFolder.Local && folder.usbRoot != null -> usb
            else -> device
        }

        val activity = section(strength = .19f)
        activity.addView(label("DOWNLOAD STATUS", 13, 0xff94cfff.toInt(), true))
        status = label("", 18, bold = true).apply { setPadding(0, px(6), 0, px(4)) }
        activity.addView(status)
        detail = label("", 15, 0xffdce5f6.toInt())
        activity.addView(detail)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressDrawable = AppearanceTheme.progressDrawable(this@DownloadSettingsActivity)
        }
        activity.addView(progress, LinearLayout.LayoutParams(-1, px(12)).apply { topMargin = px(10) })
        stop = storageChip("Stop download", tint = 0xffa12c4a.toInt()) {
            val job = MovieDownloads.current ?: return@storageChip
            AlertDialog.Builder(this).setTitle("Stop this download?").setMessage(job.name)
                .setNegativeButton("Keep downloading", null)
                .setPositiveButton("Stop download") { _, _ -> job.transfer.cancel() }.show()
        }
        activity.addView(stop, LinearLayout.LayoutParams(-2,-2).apply { topMargin = px(10) })
        if (!BuildConfig.PLAY_STORE_BUILD) root.addView(label(
            "For live TV and scheduled shows, choose Recordings in the main menu.", 15, 0xffafbed6.toInt()))
        showFolder()
        showStatus()
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xff090f1c.toInt())
            addView(root)
        })
        if (android.os.Build.VERSION.SDK_INT >= 26) primary.isFocusedByDefault = true
        primary.requestFocus()
        if (savedInstanceState == null && intent.getBooleanExtra("recording_network_setup", false))
            RecordingSetup(this, ::showFolder).start(false)
    }

    private fun showFolder() { destination.text = MovieFolder.current(this).label }

    private fun showStatus() {
        val info = MovieDownloads.status
        val busy = info?.busy == true
        val bytes = if (busy && info != null && info.bytes > 0)
            "  ·  " + Formatter.formatFileSize(this, info.bytes) + if (info.percent >= 0) "  ·  " + info.percent + "%" else ""
            else ""
        status.text = (info?.message ?: "No movie downloading") + bytes
        detail.text = if (info != null) info.title + "\n" + info.target
            else "Choose a movie and select Download. You can check its progress here."
        if (!busy && stop.hasFocus()) primary.requestFocus()
        stop.visibility = if (busy) View.VISIBLE else View.GONE
        progress.visibility = stop.visibility
        progress.isIndeterminate = busy && (info?.percent ?: -1) < 0
        progress.progress = info?.percent?.coerceAtLeast(0) ?: 0
    }

    private val refresh = object : Runnable {
        override fun run() {
            showStatus()
            if (MovieDownloads.status?.busy == true) status.postDelayed(this, 600)
        }
    }
    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refresh.run()
    }
    override fun onPause() {
        if (::status.isInitialized) status.removeCallbacks(refresh)
        super.onPause()
    }
}
