package com.example.greenstreem

import android.widget.HorizontalScrollView

// A focused program may span more than one screen. During vertical navigation
// Android must not pan just that row to reveal the entire focused child.
class GuideRowScrollView(context: android.content.Context, attrs: android.util.AttributeSet) :
    HorizontalScrollView(context, attrs) {
    internal var guideSync: ScrollSync? = null

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect): Int {
        if (guideSync?.heldOffset != null) return 0
        return super.computeScrollDeltaToGetChildRectOnScreen(rect)
    }

    override fun scrollTo(x: Int, y: Int) {
        super.scrollTo(guideSync?.heldOffset ?: x, y)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        alignToGuide()
    }

    private fun alignToGuide() {
        val sync = guideSync ?: return
        val offset = sync.heldOffset ?: if (!hasFocus() && !isInTouchMode) sync.getCurrentX() else return
        if (scrollX != offset) super.scrollTo(offset, 0)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        guideSync?.register(this)
        post { alignToGuide() }
    }
}

class ScrollSync {
    private val rows = mutableSetOf<HorizontalScrollView>()
    var onAnyRowScrolled: ((Int) -> Unit)? = null
    private var currentX = 0
    private var heldX: Int? = null
    private var synchronizing = false

    internal val heldOffset get() = heldX
    fun getCurrentX() = currentX

    fun register(row: HorizontalScrollView) { rows.add(row) }
    fun unregister(row: HorizontalScrollView) { rows.remove(row) }

    fun holdLiveOrigin() {
        heldX = 0
        if (currentX != 0) synchronizeTo(0)
    }

    fun holdHorizontalPosition() { heldX = currentX }
    fun releaseHorizontalPosition() { heldX = null }

    fun scrollAllTo(x: Int) {
        synchronizeTo(heldX ?: x)
    }

    fun notifyRowScrolled(source: HorizontalScrollView, x: Int) {
        if (synchronizing) return
        // Recycled rows cannot drive the timeline when focus is in another row.
        if (source is GuideRowScrollView && source.guideSync != null &&
            !source.hasFocus() && !source.isInTouchMode && heldX == null) return
        // Up/Down must not let HorizontalScrollView's focus/layout corrections
        // drag every row to a different time. Left/Right releases this hold.
        synchronizeTo(heldX ?: x)
    }

    private fun synchronizeTo(x: Int) {
        if (synchronizing) return
        synchronizing = true
        try {
            currentX = x.coerceAtLeast(0)
            for (row in rows) {
                if (row.scrollX != currentX) row.scrollTo(currentX, 0)
            }
            onAnyRowScrolled?.invoke(currentX)
        } finally {
            synchronizing = false
        }
    }
}
