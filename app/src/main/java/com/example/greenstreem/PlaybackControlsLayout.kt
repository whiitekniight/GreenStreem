package com.example.greenstreem

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import kotlin.math.ceil
import kotlin.math.max

/** Fits every playback action into balanced rows with space around each outline. */
class PlaybackControlsLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    var wrapButtons = false
        set(value) { field = value; requestLayout() }
    var compact = false
        set(value) { field = value; requestLayout() }
    var tvStrip = false
        set(value) { field = value; requestLayout() }
    private var columns = 1
    private var cellWidth = 0
    private var cellHeight = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!wrapButtons) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
        val available = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(1)
        val visible = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != View.GONE }
        val density = resources.displayMetrics.density
        // Keep normal TV movie controls on one line. Allow wrapping for extra live
        // actions or a larger system font without clipping individual labels.
        val minCellWidth = if (tvStrip) {
            val widest = visible.filterIsInstance<android.widget.TextView>().maxOfOrNull {
                it.paint.measureText(it.text.toString()) + it.paddingLeft + it.paddingRight
            } ?: 0f
            max(80f * density, widest + 12f * density)
        } else (if (compact) 60 else 112) * density
        val maxColumns = (available / ceil(minCellWidth).toInt()).coerceIn(1, max(1, visible.size))
        val rows = ceil(visible.size.toDouble() / maxColumns).toInt().coerceAtLeast(1)
        columns = ceil(visible.size.toDouble() / rows).toInt().coerceAtLeast(1)
        cellWidth = available / columns
        cellHeight = if (tvStrip) {
            val line = visible.filterIsInstance<android.widget.TextView>().maxOfOrNull { it.lineHeight } ?: 0
            max((40 * density).toInt(), line + (18 * density).toInt())
        } else max(((if (compact) 52 else 60) * resources.displayMetrics.density).toInt(),
            ((if (compact) 30 else 36) * resources.displayMetrics.scaledDensity + (if (compact) 8 else 12) * resources.displayMetrics.density).toInt())
        visible.forEach { child ->
            val p = child.layoutParams as LayoutParams
            child.measure(MeasureSpec.makeMeasureSpec((cellWidth - p.leftMargin - p.rightMargin).coerceAtLeast(1), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((cellHeight - p.topMargin - p.bottomMargin).coerceAtLeast(1), MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(paddingTop + paddingBottom + rows * cellHeight, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (!wrapButtons) { super.onLayout(changed, left, top, right, bottom); return }
        var index = 0
        for (n in 0 until childCount) {
            val child = getChildAt(n)
            if (child.visibility == View.GONE) continue
            val p = child.layoutParams as LayoutParams
            val column = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) columns - 1 - index % columns else index % columns
            val x = paddingLeft + column * cellWidth + p.leftMargin
            val y = paddingTop + index / columns * cellHeight + p.topMargin
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            index++
        }
    }
}
