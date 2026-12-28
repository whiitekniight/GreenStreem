package com.example.greenstreem

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

internal object ColorPicker {
    fun show(context: Context, names: List<String>, current: Int, select: (Int) -> Unit) {
        val dialog = Dialog(context)
        fun dp(n: Int) = (context.resources.displayMetrics.density * n).toInt()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12),dp(10),dp(12),dp(10))
            setBackgroundColor(0xff101929.toInt())
        }
        val wide = context.resources.configuration.screenWidthDp >= 600
        var selected: View? = null
        fun group(title: String, indices: IntRange, columns: Int) {
            box.addView(TextView(context).apply {
                text = title
                textSize = 14f
                setTextColor(0xffb4c8ef.toInt())
                setPadding(dp(6),dp(6),0,dp(5))
            })
            indices.chunked(columns).forEach { line ->
                val row = LinearLayout(context)
                box.addView(row)
                repeat(columns) { col ->
                    val i = line.getOrNull(col)
                    val params = LinearLayout.LayoutParams(0,dp(43),1f).apply { setMargins(dp(3),dp(3),dp(3),dp(3)) }
                    if (i == null) row.addView(View(context),params)
                    else row.addView(TextView(context).apply {
                        if (i == current) selected = this
                        text = (if (i == current) "✓  " else "") + names[i]
                        gravity = Gravity.CENTER
                        textSize = if (wide) 14f else 13f
                        setTextColor(Color.WHITE)
                        isFocusable = true
                        val tile = AppearanceTheme.fades.getOrNull(i - AppearanceTheme.FIRST_GRADIENT)?.let {
                            AppearanceTheme.panel(context,1f,8,it)
                        } ?: GradientDrawable().apply {
                            cornerRadius = dp(8).toFloat()
                            val solid = listOf("#4CAF50","#2196F3","#FF9800","#E91E63","#9C27B0","#00E5FF","#76FF03","#FFD600","#FF1744","#00BFA5","#B388FF")[i]
                            setColor(androidx.core.graphics.ColorUtils.blendARGB(Color.BLACK,Color.parseColor(solid),.51f))
                        }
                        background = tile
                        setOnFocusChangeListener { _, focus -> tile.setStroke(if (focus) dp(3) else 0,Color.WHITE) }
                        setOnClickListener { dialog.dismiss(); select(i) }
                    },params)
                }
            }
        }
        group("GRADIENT THEMES",AppearanceTheme.FIRST_GRADIENT until names.size, if (wide) 2 else 1)
        group("SOLID ACCENTS",0 until AppearanceTheme.FIRST_GRADIENT, if (wide) 4 else 2)
        dialog.setContentView(ScrollView(context).apply { addView(box) })
        dialog.show()
        dialog.window?.setLayout(minOf(dp(660),(context.resources.displayMetrics.widthPixels*.94).toInt()),-2)
        selected?.requestFocus()
    }
}
