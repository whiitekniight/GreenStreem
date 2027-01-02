package com.example.greenstreem

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

internal fun AppCompatActivity.storageChip(label: String, selected: Boolean = false, tint: Int? = null, action: () -> Unit) = TextView(this).apply {
    val narrow = resources.configuration.screenWidthDp < 600
    fun px(n: Int) = (n * resources.displayMetrics.density).toInt()
    fun panel(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = px(radius).toFloat()
    }
    text = label
    textSize = if (narrow) 13f else 15f
    gravity = android.view.Gravity.CENTER
    setTextColor(Color.WHITE)
    isFocusable = true
    minimumHeight = px(44)
    val pad = px(if (narrow) 8 else 16)
    setPadding(pad, px(6), pad, px(6))
    val active = panel(0xff26445a.toInt(), 24).apply {
        AppearanceTheme.fade(this@storageChip)?.let {
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            colors = intArrayOf(it.start,it.end)
        }
        setStroke(px(2),Color.WHITE)
    }
    val rest = panel(tint ?: if (selected) 0xff35435a.toInt() else 0xff292e39.toInt(), 24)
    if (selected) rest.setStroke(px(1), AppearanceTheme.accentColor(this@storageChip))
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed),active)
        addState(intArrayOf(android.R.attr.state_focused),active)
        addState(intArrayOf(),rest)
    }
    setOnClickListener { action() }
}
