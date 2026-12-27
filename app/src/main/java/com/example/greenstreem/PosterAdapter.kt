package com.example.greenstreem

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.text.TextUtils
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions

class PosterAdapter(
    private val tvMode: () -> Boolean,
    private val onClick: (Any, Int) -> Unit,
    private val onFocus: (Any, Int) -> Unit,
    private val onLongClick: (Any) -> Unit,
    private val onResolveMoviePoster: (XtreamVodStream) -> Unit = {}
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    private var items: List<Any> = emptyList()
    private val moviePosterOverrides = mutableMapOf<Int, String>()
    private val requestedMoviePosterIds = mutableSetOf<Int>()

    private val posterOptions = RequestOptions()
        .format(DecodeFormat.PREFER_ARGB_8888)
        .diskCacheStrategy(DiskCacheStrategy.ALL)
        .override(320, 480)
        .centerCrop()
        .dontAnimate()
    private val touchPosterOptions = RequestOptions()
        .format(DecodeFormat.PREFER_ARGB_8888)
        .diskCacheStrategy(DiskCacheStrategy.ALL)
        .override(320, 480)
        .dontTransform()
        .dontAnimate()

    class VH(v: View, val phoneGrid: Boolean, val tv: Boolean) : RecyclerView.ViewHolder(v) {
        val ivPoster: ImageView = v.findViewById(R.id.ivPoster)
        val tvTitle: TextView = v.findViewById(R.id.tvPosterTitle)
        private var ticker: android.animation.ValueAnimator? = null
        private val startTitle = Runnable {
            if (!itemView.hasFocus() || !itemView.isAttachedToWindow) return@Runnable
            val line = tvTitle.layout ?: return@Runnable
            if (line.lineCount == 0) return@Runnable
            val visible = tvTitle.width - tvTitle.paddingLeft - tvTitle.paddingRight
            val overflow = kotlin.math.ceil(line.getLineWidth(0)).toInt() - visible
            if (visible <= 0 || overflow <= 0) return@Runnable
            val density = tvTitle.resources.displayMetrics.density
            // Centered single-line TextViews lay out against a wide virtual canvas.
            val left = line.getLineLeft(0).toInt()
            val startX = if (line.getParagraphDirection(0) < 0) left + overflow else left
            val end = startX + overflow * line.getParagraphDirection(0)
            ticker = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                val travel = (overflow * 1000f / (density * 28f)).toLong().coerceAtLeast(800L)
                duration = 2 * (travel + 950L)
                interpolator = android.view.animation.LinearInterpolator()
                repeatCount = android.animation.ValueAnimator.INFINITE
                addUpdateListener {
                    val elapsed = it.animatedFraction * duration
                    val fraction = minOf(elapsed, duration - elapsed - 950f).coerceIn(0f, travel.toFloat()) / travel
                    tvTitle.scrollTo(startX + ((end - startX) * fraction).toInt(), 0)
                }
                start()
            }
        }

        fun scrollTitle(active: Boolean) {
            if (!tv) return
            tvTitle.removeCallbacks(startTitle)
            ticker?.cancel()
            ticker = null
            tvTitle.layout?.takeIf { it.lineCount > 0 }?.let { line ->
                val visible = tvTitle.width - tvTitle.paddingLeft - tvTitle.paddingRight
                val extra = line.getLineWidth(0) - visible
                val left = line.getLineLeft(0)
                val origin = when {
                    extra <= 0 -> left + extra / 2f
                    line.getParagraphDirection(0) < 0 -> left + extra
                    else -> left
                }
                tvTitle.scrollTo(origin.toInt(), 0)
            }
            if (active) tvTitle.postDelayed(startTitle, 650L)
        }
    }

    fun submitList(newItems: List<Any>) {
        items = newItems
        requestedMoviePosterIds.retainAll(
            newItems.filterIsInstance<XtreamVodStream>()
                .map { it.streamId }
                .toSet()
        )
        notifyDataSetChanged()
    }

    fun getItemAt(position: Int): Any? = items.getOrNull(position)

    fun refreshForConfigurationChange() {
        notifyDataSetChanged()
    }

    fun updateVodPoster(streamId: Int, imageUrl: String?) {
        val cleanUrl = imageUrl?.takeIf { it.isNotBlank() } ?: return
        moviePosterOverrides[streamId] = cleanUrl
        val index = items.indexOfFirst { it is XtreamVodStream && it.streamId == streamId }
        if (index >= 0) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        val touchDevice = parent.context.packageManager.hasSystemFeature("android.hardware.touchscreen") &&
            !parent.context.packageManager.hasSystemFeature("android.software.leanback")
        val gridLayout = (parent as? RecyclerView)?.layoutManager is GridLayoutManager
        if (!gridLayout) {
            v.layoutParams.width = (124 * parent.resources.displayMetrics.density).toInt()
        }
        val tv = tvMode()
        if (tv && gridLayout) v.layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT
        return VH(v, touchDevice && gridLayout, tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val touchDevice = holder.itemView.context.packageManager.hasSystemFeature("android.hardware.touchscreen") &&
            !holder.itemView.context.packageManager.hasSystemFeature("android.software.leanback")
        if (holder.phoneGrid) {
            val resources = holder.itemView.resources
            val density = resources.displayMetrics.density
            val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val cardHeightDp = if (landscape) 142 else 185
            holder.itemView.layoutParams = holder.itemView.layoutParams.apply {
                height = (cardHeightDp * density).toInt()
            }
            val titleParams = holder.tvTitle.layoutParams as ConstraintLayout.LayoutParams
            val imageTopMargin = (holder.ivPoster.layoutParams as ConstraintLayout.LayoutParams).topMargin
            val coverHeight = holder.itemView.layoutParams.height - titleParams.height -
                titleParams.bottomMargin - imageTopMargin
            holder.tvTitle.layoutParams = titleParams.apply {
                width = 0
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
                matchConstraintMaxWidth = coverHeight * 2 / 3
            }
        }

        val title: String
        val imageUrl: String?
        
        when (item) {
            is XtreamVodStream -> {
                title = item.name
                imageUrl = item.streamIcon?.takeIf { it.isNotBlank() }
                    ?: moviePosterOverrides[item.streamId]
                if (imageUrl.isNullOrBlank() && requestedMoviePosterIds.add(item.streamId)) {
                    onResolveMoviePoster(item)
                }
            }
            is XtreamSeries -> {
                title = item.name
                imageUrl = item.cover
            }
            else -> {
                title = "Unknown"
                imageUrl = null
            }
        }

        holder.tvTitle.apply {
            text = title
            isSingleLine = true
            ellipsize = if (holder.tv) null else TextUtils.TruncateAt.MARQUEE
            if (holder.tv) {
                gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.CENTER_HORIZONTAL
                setBackgroundColor(android.graphics.Color.BLACK)
            }
            marqueeRepeatLimit = -1
            setHorizontallyScrolling(true)
            if (touchDevice) textSize = 10f
            isSelected = touchDevice || holder.itemView.hasFocus()
        }
        holder.scrollTitle(holder.itemView.hasFocus())
        holder.ivPoster.scaleType =
            if (touchDevice) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        Glide.with(holder.itemView.context)
            .load(imageUrl)
            .placeholder(android.R.drawable.ic_menu_report_image)
            .apply(if (touchDevice) touchPosterOptions else posterOptions)
            .into(holder.ivPoster)

        holder.itemView.isFocusable = true
        holder.itemView.isLongClickable = true
        holder.itemView.background = null
        holder.itemView.foreground = AppearanceTheme.posterBackground(holder.itemView.context)
        
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                getItemAt(pos)?.let { currentItem -> onClick(currentItem, pos) }
            }
        }
        holder.itemView.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                getItemAt(pos)?.let(onLongClick)
                true
            } else {
                false
            }
        }
        holder.itemView.setOnFocusChangeListener { _, hasFocus ->
            holder.scrollTitle(hasFocus)
            if (hasFocus) {
                holder.tvTitle.isSelected = true
                holder.itemView.alpha = 1f
                holder.itemView.animate().cancel()
                holder.itemView.scaleX = 1f
                holder.itemView.scaleY = 1f
                holder.itemView.translationZ = 12f
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    getItemAt(pos)?.let { currentItem -> onFocus(currentItem, pos) }
                }
            } else {
                holder.tvTitle.isSelected = touchDevice
                holder.itemView.alpha = 0.92f
                holder.itemView.animate().cancel()
                holder.itemView.scaleX = 1f
                holder.itemView.scaleY = 1f
                holder.itemView.translationZ = 0f
            }
        }
    }

    override fun onViewDetachedFromWindow(holder: VH) {
        holder.scrollTitle(false)
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewRecycled(holder: VH) {
        holder.scrollTitle(false)
        Glide.with(holder.itemView).clear(holder.ivPoster)
        holder.ivPoster.setImageDrawable(null)
        holder.tvTitle.text = ""
        holder.tvTitle.isSelected = false
        super.onViewRecycled(holder)
    }

    override fun getItemCount() = items.size
}
