package com.example.greenstreem

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils

internal fun Context.searchDp(dp: Int) = (dp * resources.displayMetrics.density + .5f).toInt()

internal class SearchStyle(private val context: Context) {
    private val accent = AppearanceTheme.accentColor(context)
    private val palette = AppearanceTheme.fade(context)
        ?: AppearanceTheme.Fade("Accent", accent, accent, accent)
    val highlight = ColorUtils.blendARGB(accent, Color.WHITE, .25f)
    private fun shade(color: Int, weight: Float) = ColorUtils.blendARGB(0xff080f1c.toInt(), color, weight)

    fun panel(weight: Float, radius: Int = 10) = AppearanceTheme.panel(context, weight, radius, palette)

    fun control(input: Boolean = false, selected: Boolean = false): StateListDrawable {
        val base = if (input) .04f else if (selected) .76f else .17f
        val focused = panel(if (input) .1f else .82f, 9).apply {
            setStroke(context.searchDp(2), Color.WHITE)
        }
        val normal = panel(base, 9).apply {
            setStroke(context.searchDp(1), if (selected) highlight else shade(accent, .32f))
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), focused)
            addState(intArrayOf(), normal)
        }
    }

    fun color(type: SearchType?) = when (type) {
        SearchType.LIVE -> 0xff66edcd.toInt()
        SearchType.PROGRAMS -> 0xffffc27d.toInt()
        SearchType.MOVIES -> 0xff86ccff.toInt()
        SearchType.SERIES -> 0xffe0acff.toInt()
        null -> highlight
    }

    fun posterPlaceholder(series: Boolean): LayerDrawable {
        val type = if (series) SearchType.SERIES else SearchType.MOVIES
        val icon = context.getDrawable(if (series) R.drawable.gs_layers else R.drawable.gs_search_film)!!.mutate()
        icon.setTint(color(type))
        return LayerDrawable(arrayOf(panel(.34f, 6), icon)).apply {
            setLayerGravity(1, Gravity.CENTER)
            setLayerSize(1, context.searchDp(40), context.searchDp(40))
        }
    }

    fun decorate(view: TextView, type: SearchType?, size: Int) {
        val icon = when (type) {
            SearchType.LIVE -> R.drawable.gs_search_tv
            SearchType.PROGRAMS -> R.drawable.gs_calendar_days
            SearchType.MOVIES -> R.drawable.gs_search_film
            SearchType.SERIES -> R.drawable.gs_layers
            null -> R.drawable.gs_search
        }
        val drawable = context.getDrawable(icon)!!.mutate()
        drawable.setTint(color(type))
        drawable.setBounds(0, 0, context.searchDp(size), context.searchDp(size))
        view.compoundDrawablePadding = context.searchDp(7)
        view.setCompoundDrawablesRelative(drawable, null, null, null)
    }

    fun header() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.searchDp(4), context.searchDp(6), context.searchDp(4), context.searchDp(5))
        addView(TextView(context).apply {
            id = android.R.id.text1
            textSize = 17f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        addView(android.view.View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(shade(palette.start, .85f), shade(palette.end, .45f)))
        }, LinearLayout.LayoutParams(0, context.searchDp(1), 1f).apply {
            marginStart = context.searchDp(12)
            marginEnd = context.searchDp(10)
        })
        addView(TextView(context).apply {
            id = android.R.id.text2
            textSize = 13f
            setTextColor(highlight)
        })
    }
}
