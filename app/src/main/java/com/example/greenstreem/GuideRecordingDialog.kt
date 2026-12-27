package com.example.greenstreem

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.*
import com.bumptech.glide.Glide
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class GuideRecordingDialog(private val host: Activity) : Dialog(host) {
    private fun px(n: Int) = (n * host.resources.displayMetrics.density).toInt()
    private val compact = host.resources.configuration.screenWidthDp < 740
    private val accent = AppearanceTheme.accentColor(host)
    private val red = 0xffff535c.toInt()
    private fun shape(fill: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = px(radius).toFloat()
    }
    private fun label(value: String, size: Int, ink: Int = Color.WHITE) = TextView(host).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(ink)
    }
    private val body = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private val controls = LinearLayout(host)
    private val extras = LinearLayout(host)
    private var first: View? = null

    fun program(channel: Channel, listing: XtreamEpgListing?, status: String, recording: Boolean) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(host).apply {
            orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(px(20), px(22), px(20), px(22))
            background = AppearanceTheme.panel(host,.32f,18)
        }
        val now = System.currentTimeMillis()
        val start = (listing?.startTimestamp ?: 0L) * 1000
        val end = (listing?.stopTimestamp ?: 0L) * 1000
        val live = now in start until end
        val art = FrameLayout(host).apply {
            background = shape(0xff1d1d21.toInt(), 12)
            clipToOutline = true
        }
        val logo = ImageView(host).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(px(10), px(10), px(10), px(10))
        }
        art.addView(logo)
        Glide.with(host).load(channel.logoUrl).fitCenter().error(R.drawable.gs_circle_play).into(logo)
        if (live) {
            val meter = LinearLayout(host)
            meter.addView(View(host).apply { setBackgroundColor(if (recording) red else accent) },
                LinearLayout.LayoutParams(0, -1, (now-start).toFloat()/(end-start)))
            meter.weightSum = 1f
            art.addView(meter, FrameLayout.LayoutParams(-1, px(4), Gravity.BOTTOM))
        }
        val width = (host.resources.configuration.screenWidthDp * .93).toInt().coerceAtMost(1080)
        val artWidth = (width * .29).toInt()
        root.addView(art, LinearLayout.LayoutParams(if (compact) -1 else px(artWidth),
            px(if (compact) 98 else artWidth * 9 / 16)).apply {
            if (compact) bottomMargin = px(14) else marginEnd = px(22)
        })
        root.addView(body, LinearLayout.LayoutParams(if (compact) -1 else 0, -2, if (compact) 0f else 1f))
        val head = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = DataUtils.decodeBase64(listing?.title).ifBlank { channel.name }
        head.addView(label(title, if (compact) 21 else 25).apply { setTypeface(null,Typeface.BOLD) },
            LinearLayout.LayoutParams(0,-2,1f))
        body.addView(head)
        val time = DateFormat.getTimeFormat(host)
        val date = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
        val slot = if (end > start) "${date.format(Date(start))}   ${time.format(Date(start))} – ${time.format(Date(end))}    ·    " else ""
        body.addView(label(slot + channel.name, 14, 0xffd4d4da.toInt()))
        if (status.isNotEmpty()) body.addView(label(status, 14, if (recording) red else accent).apply {
            setPadding(0,px(6),0,0)
        })
        body.addView(controls)
        val summary = DataUtils.decodeBase64(listing?.description)
        if (summary.isNotBlank()) body.addView(label(summary, 15, 0xffededf0.toInt()).apply {
            setLineSpacing(px(3).toFloat(),1f)
            setPadding(0,px(14),0,px(5))
        })
        body.addView(extras)
        setContentView(ScrollView(host).apply { addView(root) })
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.72f)
            setLayout(px(width), -2)
        }
        setCanceledOnTouchOutside(true)
        pill(head, "×", "Close") { }
    }

    fun note(text:String) {
        body.addView(label(text,15).apply { setPadding(0,px(10),0,px(5)) },1)
    }

    fun action(icon: String, name: String, more: Boolean = false, danger: Boolean = false, run: () -> Unit) {
        val row = if (more) extras else controls
        val button = pill(row, icon, name, danger, run)
        if (first == null) first = button
    }

    private fun pill(row: LinearLayout, icon: String, name: String, danger: Boolean = false, run: () -> Unit): View {
        val close = name == "Close"
        val normal = shape(when {
            danger -> 0xff812943.toInt()
            name.contains("series",true) -> 0xff674092.toInt()
            icon == "●" -> 0xff76263e.toInt()
            icon == "▶" -> 0xff155f56.toInt()
            name == "Recordings" -> 0xff334ea3.toInt()
            else -> 0xff374057.toInt()
        }, 26)
        val focus = shape(0xff343440.toInt(), 26).apply {
            AppearanceTheme.fade(host)?.let { orientation = GradientDrawable.Orientation.LEFT_RIGHT; colors = intArrayOf(it.start,it.end) }
            setStroke(px(2),if (AppearanceTheme.fade(host) == null) accent else Color.WHITE)
        }
        val button = LinearLayout(host).apply {
            gravity = Gravity.CENTER
            isFocusable = true
            contentDescription = name
            setPadding(px(if (close) 0 else 12),px(6),px(if (close) 0 else 12),px(6))
            minimumHeight = px(44)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), focus)
                addState(intArrayOf(android.R.attr.state_focused), focus)
                addState(intArrayOf(), normal)
            }
            addView(label(icon, if (close) 23 else 17, if (danger || icon == "●") red else Color.WHITE))
            if (!close) addView(label(name, 14).apply { setPadding(px(7),0,0,0) })
            setOnClickListener { dismiss(); run() }
        }
        if ((compact && row.childCount >= 2) || (row.childCount >= 3 && host.resources.configuration.screenWidthDp < 950)) row.orientation = LinearLayout.VERTICAL
        row.addView(button, LinearLayout.LayoutParams(if (close) px(44) else -2,-2).apply {
            if (!close) { topMargin = px(12); marginEnd = px(8) }
        })
        return button
    }

    override fun show() {
        super.show()
        first?.requestFocus()
    }
}
