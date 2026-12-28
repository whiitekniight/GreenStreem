package com.example.greenstreem

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import androidx.appcompat.widget.SwitchCompat

object AppearanceTheme {
    private const val KEY_ACCENT = "appearance_accent"

    const val FIRST_GRADIENT = 11
    val DEFAULT_ACCENT = if (BuildConfig.BRANDED_SERVER_LOCKED) FIRST_GRADIENT else 0

    fun applyLaunchThemeOnce(context: Context) {
        if (!BuildConfig.BRANDED_SERVER_LOCKED) return
        val prefs = context.getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
        val key = "greenstreem_gradient_applied_v1"
        if (!prefs.getBoolean(key, false)) {
            prefs.edit().putInt(KEY_ACCENT, FIRST_GRADIENT).putBoolean(key, true).apply()
        }
    }

    data class Fade(val name: String, val start: Int, val end: Int, val accent: Int)
    val fades = listOf(
        Fade("GreenStreem · Blue to purple", 0xff2055dd.toInt(), 0xff843bd3.toInt(), 0xff8ac6ff.toInt()),
        Fade("Lagoon · Teal to blue", 0xff007e77.toInt(), 0xff2148c5.toInt(), 0xff61e7e3.toInt()),
        Fade("Sunset · Orange to pink", 0xffbe501a.toInt(), 0xffb51e72.toInt(), 0xffffb985.toInt()),
        Fade("Orchid · Purple to rose", 0xff6431cc.toInt(), 0xffbc287c.toInt(), 0xffe6a7ff.toInt()),
        Fade("Forest · Green to teal", 0xff187d3e.toInt(), 0xff006779.toInt(), 0xff69f9ad.toInt())
    )
    fun fade(context: Context) = fades.getOrNull(context.getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE).getInt(KEY_ACCENT, DEFAULT_ACCENT) - FIRST_GRADIENT)
    fun panel(context: Context, intensity: Float = 1f, radius: Int = 0, palette: Fade = fade(context) ?: fades.first()): GradientDrawable {
        fun shade(color: Int) = androidx.core.graphics.ColorUtils.blendARGB(0xff080f1c.toInt(), color, intensity)
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(shade(palette.start), shade(palette.end))).apply {
            cornerRadius = context.dp(radius).toFloat()
        }
    }

    fun accentColor(context: Context): Int {
        fade(context)?.let { return it.accent }
        return when (context.getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE).getInt(KEY_ACCENT, DEFAULT_ACCENT)) {
            1 -> Color.parseColor("#2196F3")
            2 -> Color.parseColor("#FF9800")
            3 -> Color.parseColor("#E91E63")
            4 -> Color.parseColor("#9C27B0")
            5 -> Color.parseColor("#00E5FF")
            6 -> Color.parseColor("#76FF03")
            7 -> Color.parseColor("#FFD600")
            8 -> Color.parseColor("#FF1744")
            9 -> Color.parseColor("#00BFA5")
            10 -> Color.parseColor("#B388FF")
            else -> Color.parseColor("#4CAF50")
        }
    }

    fun buttonBackground(context: Context): StateListDrawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(4).toFloat()
            setColor(Color.parseColor("#101820"))
            setStroke(context.dp(3), accentColor(context))
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(4).toFloat()
            setColor(Color.parseColor("#101820"))
            setStroke(context.dp(1), accentColor(context))
        }
        fade(context)?.let {
            focused.orientation = GradientDrawable.Orientation.LEFT_RIGHT
            focused.colors = intArrayOf(it.start, it.end)
            focused.setStroke(context.dp(2), Color.WHITE)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), focused)
            addState(intArrayOf(android.R.attr.state_selected), focused)
            addState(intArrayOf(), normal)
        }
    }

    fun settingsCardBackground(context: Context): StateListDrawable {
        val accent = accentColor(context)
        val active = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(8).toFloat()
            setColor(Color.parseColor("#1C252E"))
            setStroke(context.dp(2), accent)
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(8).toFloat()
            setColor(Color.parseColor("#1C252E"))
            setStroke(context.dp(1), Color.parseColor("#46535F"))
        }
        fade(context)?.let {
            active.orientation = GradientDrawable.Orientation.LEFT_RIGHT
            active.colors = intArrayOf(it.start, it.end)
            active.setStroke(context.dp(2), Color.WHITE)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), active)
            addState(intArrayOf(android.R.attr.state_pressed), active)
            addState(intArrayOf(android.R.attr.state_selected), active)
            addState(intArrayOf(), normal)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun settingsCardTextColor(context: Context, selected: Boolean): Int {
        return Color.WHITE
    }

    fun selectedPosterCardBackground(context: Context, selected: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(8).toFloat()
            setColor(Color.parseColor("#1F262F"))
            if (selected) setStroke(context.dp(2), accentColor(context))
            else setStroke(context.dp(1), Color.TRANSPARENT)
        }
    }

    fun tintSwitch(switch: SwitchCompat) {
        val accent = accentColor(switch.context)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        switch.thumbTintList = ColorStateList(states, intArrayOf(accent, Color.LTGRAY))
        switch.trackTintList = ColorStateList(
            states,
            intArrayOf(Color.argb(112, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.DKGRAY)
        )
    }

    fun epgProgramBackground(context: Context): StateListDrawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(2).toFloat()
            setColor(Color.parseColor("#242424"))
            setStroke(context.dp(2), accentColor(context))
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(2).toFloat()
            setColor(Color.parseColor("#242424"))
            setStroke(context.dp(1), Color.parseColor("#303030"))
        }
        fade(context)?.let {
            focused.orientation = GradientDrawable.Orientation.LEFT_RIGHT
            focused.colors = intArrayOf(it.start, it.end)
            focused.setStroke(context.dp(2), Color.WHITE)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
    }

    fun posterBackground(context: Context): StateListDrawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(4).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(context.dp(5), accentColor(context))
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(8).toFloat()
            setColor(Color.TRANSPARENT)
        }
        fade(context)?.let {
            focused.orientation = GradientDrawable.Orientation.LEFT_RIGHT
            focused.setStroke(context.dp(2), Color.WHITE)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
    }

    fun categoryBackground(context: Context): StateListDrawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(4).toFloat()
            setColor(Color.parseColor("#CC111923"))
            setStroke(context.dp(3), accentColor(context))
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(4).toFloat()
            setColor(Color.parseColor("#CC111923"))
            setStroke(context.dp(1), Color.parseColor("#33414F"))
        }
        fade(context)?.let {
            focused.orientation = GradientDrawable.Orientation.LEFT_RIGHT
            focused.colors = intArrayOf(it.start, it.end)
            focused.setStroke(context.dp(2), Color.WHITE)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
    }

    fun categoryHeaderBackground(context: Context): StateListDrawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(5).toFloat()
            setColor(Color.parseColor("#101820"))
            setStroke(context.dp(3), accentColor(context))
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(5).toFloat()
            setColor(Color.parseColor("#101820"))
            setStroke(context.dp(1), Color.parseColor("#283441"))
        }
        fade(context)?.let {
            focused.orientation = GradientDrawable.Orientation.LEFT_RIGHT
            focused.colors = intArrayOf(it.start, it.end)
            focused.setStroke(context.dp(2), Color.WHITE)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
    }

    fun progressDrawable(context: Context): LayerDrawable {
        val background = GradientDrawable().apply {
            setColor(Color.parseColor("#33FFFFFF"))
        }
        val progress = ClipDrawable(
            fade(context)?.let { panel(context) } ?: GradientDrawable().apply { setColor(accentColor(context)) },
            Gravity.START,
            ClipDrawable.HORIZONTAL
        )
        return LayerDrawable(arrayOf(background, progress)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
