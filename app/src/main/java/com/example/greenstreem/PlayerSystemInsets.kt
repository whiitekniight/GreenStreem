package com.example.greenstreem

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Video uses the whole window; only interactive overlays avoid bars and the camera cutout. */
internal fun MainActivity.applyPlayerSystemInsets() {
    val content = findViewById<ViewGroup>(android.R.id.content) ?: return
    val root = content.getChildAt(0) as? ViewGroup ?: return
    if (content.getTag(R.id.safe_insets_applied) == true) return
    content.setTag(R.id.safe_insets_applied, true)
    content.setPadding(0, 0, 0, 0)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
    val overlays = (0 until root.childCount).map { root.getChildAt(it) }
        .filter { it.id != R.id.playerContainer }
        .mapNotNull { view ->
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
                val left = if (it.isMarginRelative) { if (rtl) it.marginEnd else it.marginStart } else it.leftMargin
                val right = if (it.isMarginRelative) { if (rtl) it.marginStart else it.marginEnd } else it.rightMargin
                OverlayInsets(view, left, it.topMargin, right, it.bottomMargin)
            }
        }
    ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
        val safe = insets.getInsetsIgnoringVisibility(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        overlays.forEach { base ->
            val params = base.view.layoutParams as ViewGroup.MarginLayoutParams
            params.setMargins(base.left + safe.left, base.top + safe.top,
                base.right + safe.right, base.bottom + safe.bottom)
            // XML start/end margins otherwise override the updated absolute margins.
            params.marginStart = if (base.view.layoutDirection == View.LAYOUT_DIRECTION_RTL) params.rightMargin else params.leftMargin
            params.marginEnd = if (base.view.layoutDirection == View.LAYOUT_DIRECTION_RTL) params.leftMargin else params.rightMargin
            base.view.layoutParams = params
        }
        insets
    }
    ViewCompat.requestApplyInsets(content)
}

private data class OverlayInsets(val view: View, val left: Int, val top: Int, val right: Int, val bottom: Int)
