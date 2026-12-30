package com.example.greenstreem

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

data class RecordingMarker(val channel: String,val start: Long,val end: Long,val active: Boolean)

class EpgRowAdapter(
    private val pxPerMinute: Int,
    private val sync: ScrollSync,
    private val tvGuide: Boolean,
    private val channelWidth: Int,
    private val rowHeight: Int,
    private val restoreProgramFocus: (LinearLayout) -> View?,
    private val onProgramFocus: (Channel, XtreamEpgListing?) -> Unit,
    private val onProgramClick: (Channel, XtreamEpgListing?) -> Unit,
    private val onProgramLongClick: (Channel, XtreamEpgListing?) -> Unit,
    private val onVisibilityToggleClick: (Channel) -> Unit
) : RecyclerView.Adapter<EpgRowAdapter.VH>() {

    private var recordingMarkers: List<RecordingMarker> = emptyList()
    fun setRecordingMarkers(value: List<RecordingMarker>) {
        if(recordingMarkers==value) return
        recordingMarkers=value
        notifyItemRangeChanged(0,itemCount,"RECORDINGS")
    }
    private var positionByStreamId = emptyMap<Int, Int>()
    private var channels: List<Channel> = emptyList()
    private val channelPrograms = mutableMapOf<Int, List<XtreamEpgListing>>()
    private val deferredFocusedRowUpdates = mutableSetOf<Int>()
    private var currentPlayingChannelId: Long? = null
    private var visibilityEditMode = false
    private var hiddenChannelIds: Set<Long> = emptySet()
    private var timelineStartSeconds: Long = currentTimelineStartTimestamp()
    var suppressPlayingIndicatorUpdatesUntilMs: Long = 0L

    private data class DisplayBlock(
        val title: String,
        val durationSec: Long,
        val listing: XtreamEpgListing?
    )

    var focusedRowPosition: Int = RecyclerView.NO_POSITION
        set(value) {
            val normalized = if (value in channels.indices) value else RecyclerView.NO_POSITION
            if (field == normalized) return
            val previous = field
            field = normalized
            notifyRowFocusChanged(previous)
            notifyRowFocusChanged(normalized)
            if (previous != RecyclerView.NO_POSITION &&
                previous != normalized &&
                deferredFocusedRowUpdates.remove(previous)
            ) {
                notifyItemChanged(previous, "EPG_UPDATE")
            }
        }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val ivLogo: ImageView = v.findViewById(R.id.ivChannelLogo)
        val ivNowPlayingIndicator: ImageView = v.findViewById(R.id.ivNowPlayingIndicator)
        val ivCatchupIndicator: ImageView = v.findViewById(R.id.ivCatchupIndicator)
        val ivVisibilityEye: ImageView = v.findViewById(R.id.ivVisibilityEye)
        val tvName: TextView = v.findViewById(R.id.tvChannelName)
        val tvNumber: TextView = v.findViewById(R.id.tvEpgChannelNumber)
        val channelInfo: View = v.findViewById(R.id.channelInfoContainer)
        val hsv: HorizontalScrollView = v.findViewById(R.id.hsvRow)
        val container: LinearLayout = v.findViewById(R.id.programsContainer)
        var boundChannelId: Long? = null

        init {
            tvName.isSingleLine = true
        }
    }

    fun setData(
        newChannels: List<Channel>,
        cachedPrograms: Map<Int, List<XtreamEpgListing>> = emptyMap()
    ) {
        val previouslyFocusedChannelId = channels.getOrNull(focusedRowPosition)?.id
        val previousFocusedPosition = focusedRowPosition
        channelPrograms.clear()
        newChannels.forEach { channel ->
            cachedPrograms[channel.id.toInt()]?.let { channelPrograms[channel.id.toInt()] = it }
        }
        deferredFocusedRowUpdates.clear()
        this.channels = newChannels
        positionByStreamId = newChannels.indices.reversed().associateBy { newChannels[it].id.toInt() }
        focusedRowPosition = previouslyFocusedChannelId
            ?.let { channelId -> newChannels.indexOfFirst { it.id == channelId } }
            ?.takeIf { it != RecyclerView.NO_POSITION }
            ?: previousFocusedPosition.takeIf { it in newChannels.indices }
            ?: RecyclerView.NO_POSITION
        notifyDataSetChanged()
    }

    fun getChannelAt(position: Int): Channel? = channels.getOrNull(position)

    fun getPositionForChannelId(channelId: Long): Int =
        channels.indexOfFirst { it.id == channelId }

    fun restoreFocusedProgramAppearance(view: View) {
        val parent = view.parent as? View ?: return
        if (parent.id != R.id.programsContainer || !view.isFocused) return
        applyProgramFocusStyle(view, true)
    }

    fun getNowPlayingIndex(channelId: Int): Int {
        val now = System.currentTimeMillis() / 1000
        val programs = channelPrograms[channelId] ?: return 0
        val idx = programs.indexOfFirst { it.startTimestamp <= now && now < it.stopTimestamp }
        return if (idx == -1) 0 else idx
    }

    fun setCurrentPlayingChannelId(channelId: Long?) {
        if (currentPlayingChannelId == channelId) return
        val oldPos = currentPlayingChannelId?.let { id -> channels.indexOfFirst { it.id == id } } ?: -1
        currentPlayingChannelId = channelId
        val newPos = channelId?.let { id -> channels.indexOfFirst { it.id == id } } ?: -1
        if (System.currentTimeMillis() < suppressPlayingIndicatorUpdatesUntilMs) return
        if (oldPos != -1) notifyItemChanged(oldPos, "PLAYING_CHANGED")
        if (newPos != -1) notifyItemChanged(newPos, "PLAYING_CHANGED")
    }

    fun refreshPlayingIndicatorRows(vararg channelIds: Long?) {
        channelIds.filterNotNull().distinct().forEach { id ->
            val pos = channels.indexOfFirst { it.id == id }
            if (pos != -1) notifyItemChanged(pos, "PLAYING_CHANGED")
        }
    }

    fun refreshGuideClock() {
        if (channels.isEmpty()) return
        notifyItemRangeChanged(0, channels.size, "EPG_CLOCK")
    }

    fun setTimelineStartTimestamp(startSeconds: Long) {
        if (timelineStartSeconds == startSeconds) return
        timelineStartSeconds = startSeconds
        if (channels.isNotEmpty()) notifyItemRangeChanged(0, channels.size, "EPG_WINDOW")
    }

    fun setChannelVisibilityEditMode(enabled: Boolean) {
        if (visibilityEditMode == enabled) return
        visibilityEditMode = enabled
        notifyDataSetChanged()
    }

    fun setHiddenChannelIds(hiddenIds: Set<Long>) {
        val previous = hiddenChannelIds.toSet()
        hiddenChannelIds = hiddenIds.toSet()
        if (!visibilityEditMode) return

        if (previous.isEmpty() || hiddenIds.isEmpty()) {
            notifyDataSetChanged()
            return
        }

        val changedIds = (previous - hiddenIds) + (hiddenIds - previous)
        if (changedIds.isEmpty()) return
        changedIds.forEach { id ->
            val pos = channels.indexOfFirst { it.id == id }
            if (pos != -1) notifyItemChanged(pos, "VISIBILITY_CHANGED")
        }
    }

    fun setEpgData(streamId: Int, listings: List<XtreamEpgListing>) {
        val existing = channelPrograms[streamId]
        if (existing == listings) return

        channelPrograms[streamId] = listings
        val pos = positionByStreamId[streamId] ?: -1
        if (pos != -1) {
            // Do not leave the focused/playing row on its initial placeholder.
            // Later changes still wait until focus moves so live refreshes cannot
            // rebuild the selected card underneath the remote cursor.
            if (pos == focusedRowPosition && !existing.isNullOrEmpty()) {
                deferredFocusedRowUpdates.add(pos)
            } else {
                notifyItemChanged(pos, "EPG_UPDATE")
            }
        }
    }

    fun clearEpgData() {
        if (channelPrograms.isEmpty()) return
        channelPrograms.clear()
        deferredFocusedRowUpdates.clear()
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_epg_row, parent, false)
        val holder = VH(v)
        if (tvGuide) {
            (holder.hsv as GuideRowScrollView).guideSync = sync
            holder.hsv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVisibleCards(holder) }
            holder.container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVisibleCards(holder) }
            v.layoutParams.height = rowHeight
            v.setBackgroundColor(0xff091220.toInt())
            holder.channelInfo.layoutParams.width = channelWidth
            holder.tvName.apply {
                maxLines = 2
                includeFontPadding = false
                typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            }
            holder.tvNumber.apply {
                minWidth = context.dp(29)
                textSize = 11f
                setTextColor(0xff98b8de.toInt())
            }
        }
        return holder
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        bindInternal(holder, position, false)
    }

    override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
        if(payloads.contains("RECORDINGS")) {
            val channel=channels.getOrNull(position)
            if(channel!=null && holder.boundChannelId==channel.id) {
                for(index in 0 until holder.container.childCount) {
                    val view=holder.container.getChildAt(index)
                    val binding=view.tag as? Pair<*,*> ?: continue
                    bindRecordingMarker(view,view.findViewById(R.id.tvProgramTitle),binding.first as String,channel,binding.second as? XtreamEpgListing)
                }
            }
        } else if (payloads.contains("EPG_WINDOW")) {
            bindInternal(holder, position, false)
        } else if (payloads.contains("EPG_UPDATE") || payloads.contains("EPG_CLOCK")) {
            updateProgramBlocks(holder, position, true)
        } else if (payloads.contains("PLAYING_CHANGED")) {
            updatePlayingIndicator(holder, position)
        } else if (payloads.contains("ROW_FOCUS_CHANGED")) {
            val channel = channels.getOrNull(position)
            if (channel == null || holder.boundChannelId != channel.id) {
                bindInternal(holder, position, false)
            } else {
                updateChannelFocusStyle(holder, position)
            }
        } else if (payloads.contains("VISIBILITY_CHANGED")) {
            channels.getOrNull(position)?.let { updateVisibilityIndicator(holder, it) }
        } else {
            bindInternal(holder, position, false)
        }
    }

    private fun bindInternal(holder: VH, position: Int, isEpgUpdateOnly: Boolean) {
        val channel = channels[position]
        if (isEpgUpdateOnly && holder.boundChannelId != channel.id) {
            bindInternal(holder, position, false)
            return
        }
        if (!isEpgUpdateOnly) {
            holder.boundChannelId = channel.id
            holder.tvName.text = ChannelNameFormatter.format(holder.itemView.context, channel.name)
            val prefs = holder.itemView.context.getSharedPreferences("iptv_prefs", android.content.Context.MODE_PRIVATE)
            val showNumber = prefs.getBoolean("general_show_channel_numbers", true) && channel.number > 0
            holder.tvNumber.text = if (showNumber) channel.number.toString() else ""
            holder.tvNumber.visibility = if (showNumber) View.VISIBLE else View.GONE
            updatePlayingIndicator(holder, position)
            updateCatchupIndicator(holder, channel)
            updateVisibilityIndicator(holder, channel)
            updateLogoAppearance(holder)

            Glide.with(holder.itemView.context)
                .load(channel.logoUrl)
                .placeholder(android.R.drawable.ic_menu_report_image)
                .into(holder.ivLogo)

            sync.register(holder.hsv)
            holder.hsv.post {
                holder.hsv.scrollTo(sync.getCurrentX(), 0)
                if (tvGuide) fitVisibleCards(holder)
            }

            holder.hsv.setOnScrollChangeListener { _, scrollX, _, _, _ ->
                sync.notifyRowScrolled(holder.hsv, scrollX)
                if (tvGuide) fitVisibleCards(holder)
            }
            val showOptions = View.OnLongClickListener {
                if (!visibilityEditMode) onProgramLongClick(channel, null)
                true
            }
            holder.itemView.setOnLongClickListener(showOptions)
            if (tvGuide) {
                holder.channelInfo.isFocusable = true
                holder.channelInfo.setOnFocusChangeListener { _, selected ->
                    updateChannelFocusStyle(holder, holder.bindingAdapterPosition)
                    if (selected) {
                        val now = System.currentTimeMillis() / 1000L
                        val live = channelPrograms[channel.id.toInt()]?.firstOrNull {
                            it.startTimestamp <= now && now < it.stopTimestamp
                        }
                        onProgramFocus(channel, live)
                    }
                }
                holder.channelInfo.setOnClickListener {
                    if (visibilityEditMode) onVisibilityToggleClick(channel) else onProgramClick(channel, null)
                }
            }
            holder.channelInfo.setOnLongClickListener(showOptions)
            holder.tvName.setOnLongClickListener(showOptions)
            holder.ivLogo.setOnLongClickListener(showOptions)
        }
        updateProgramBlocks(holder, position, isEpgUpdateOnly)
        updateChannelFocusStyle(holder, position)
    }

    private fun updateVisibilityIndicator(holder: VH, channel: Channel) {
        if (!visibilityEditMode) {
            holder.ivVisibilityEye.visibility = View.GONE
            holder.tvName.alpha = 1f
            return
        }
        val hidden = channel.id in hiddenChannelIds
        holder.ivVisibilityEye.visibility = View.VISIBLE
        holder.ivVisibilityEye.setImageResource(
            if (hidden) R.drawable.ic_visibility_off_eye else R.drawable.ic_visibility_on_eye
        )
        holder.ivVisibilityEye.setOnClickListener { onVisibilityToggleClick(channel) }
        holder.tvName.alpha = if (hidden) 0.65f else 1f
    }

    private fun updateLogoAppearance(holder: VH) {
        val prefs = holder.itemView.context.getSharedPreferences("iptv_prefs", android.content.Context.MODE_PRIVATE)
        val showLogos = prefs.getBoolean("appearance_show_logos", true)
        holder.ivLogo.visibility = if (showLogos) View.VISIBLE else View.GONE
        if (!showLogos) return

        val sizeDp = when (prefs.getInt("appearance_logo_size", 1).coerceIn(0, 2)) {
            0 -> 26
            2 -> 42
            else -> 34
        }
        // A large logo must not exceed the guide row or its focus outline is clipped.
        val rowHeight = holder.itemView.layoutParams.height.takeIf { it > 0 }
            ?: holder.itemView.context.dp(34)
        val maxLogoSize = (rowHeight - holder.itemView.context.dp(4)).coerceAtLeast(holder.itemView.context.dp(8))
        val sizePx = holder.itemView.context.dp(sizeDp).coerceAtMost(maxLogoSize)
        holder.ivLogo.layoutParams = holder.ivLogo.layoutParams.apply {
            width = sizePx
            height = sizePx
        }
    }

    private fun updatePlayingIndicator(holder: VH, position: Int) {
        val channel = channels[position]
        holder.ivNowPlayingIndicator.visibility =
            if (channel.id == currentPlayingChannelId) View.VISIBLE else View.GONE
        updateChannelFocusStyle(holder, position)
        holder.container.children.forEach { applyProgramFocusStyle(it, it.isFocused) }
    }

    private fun updateCatchupIndicator(holder: VH, channel: Channel) {
        holder.ivCatchupIndicator.visibility = if (channel.hasCatchup) View.VISIBLE else View.GONE
    }

    private fun updateChannelFocusStyle(holder: VH, position: Int) {
        val channel = channels.getOrNull(position)
        val focused = channel != null && holder.boundChannelId == channel.id && position == focusedRowPosition
        applyChannelFocusStyle(holder, focused)
    }

    private fun applyChannelFocusStyle(holder: VH, focused: Boolean) {
        val accent = AppearanceTheme.accentColor(holder.itemView.context)
        holder.tvName.setTextColor(Color.WHITE)
        holder.tvName.ellipsize = if (focused && !tvGuide) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
        holder.tvName.marqueeRepeatLimit = if (focused) -1 else 0
        holder.tvName.isSelected = focused
        holder.itemView.isSelected = focused
        if (tvGuide) {
            val base = 0xff122137.toInt()
            holder.channelInfo.background = if (holder.channelInfo.isFocused) {
                val context = holder.itemView.context
                AppearanceTheme.panel(context, 0.85f, 5).apply { setStroke(context.dp(2), Color.WHITE) }
            } else android.graphics.drawable.ColorDrawable(if (focused)
                androidx.core.graphics.ColorUtils.blendARGB(base, accent, 0.24f) else base)
        } else holder.channelInfo.background = null

        val pad = if (focused) holder.itemView.context.dp(2) else 0
        holder.ivLogo.setPadding(pad, pad, pad, pad)
        holder.ivLogo.background = if (focused) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = holder.itemView.context.dp(4).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(holder.itemView.context.dp(2), accent)
            }
        } else {
            null
        }
    }

    private fun updateProgramBlocks(holder: VH, position: Int, isEpgUpdateOnly: Boolean) {
        val channel = channels[position]
        val programs = channelPrograms[channel.id.toInt()] ?: emptyList()

        var restoreFocusAfterPlaceholder = false
        if (isEpgUpdateOnly) {
            val focused = holder.itemView.rootView.findFocus()
            if (focused != null && isDescendantOf(holder.itemView, focused)) {
                val isPlaceholderOnly = holder.container.childCount > 0 &&
                    (0 until holder.container.childCount).all { index ->
                        holder.container.getChildAt(index)
                            ?.findViewById<TextView>(R.id.tvProgramTitle)
                            ?.text
                            ?.toString()
                            ?.equals("No Information", ignoreCase = true) == true
                    }
                if (!isPlaceholderOnly || programs.isEmpty()) return
                restoreFocusAfterPlaceholder = true
            }
        }

        val inflater = LayoutInflater.from(holder.itemView.context)

        // Never relabel expired/current programs as future listings in a later window.
        val displayBlocks = blocksForDisplay(programs)

        if (displayBlocks.isEmpty()) {
            bindProgramBlock(inflater, holder.container, 0, "No Information", guideWindowMinutes * 60L, channel, null)
        } else {
            displayBlocks.forEachIndexed { index, block ->
                bindProgramBlock(inflater, holder.container, index, block.title, block.durationSec, channel, block.listing)
            }
        }
        val blockCount = displayBlocks.size.coerceAtLeast(1)
        if (holder.container.childCount > blockCount) {
            holder.container.removeViews(blockCount, holder.container.childCount - blockCount)
        }
        if (tvGuide && isEpgUpdateOnly) holder.container.post { fitVisibleCards(holder) }
        if (restoreFocusAfterPlaceholder) {
            // Binding can happen while RecyclerView is computing its layout. A
            // synchronous focus request fires the row-focus listener, which
            // notifies the adapter and crashes RecyclerView. Restore focus on
            // the next UI pass, after the current layout has completed.
            val boundChannelId = holder.boundChannelId
            holder.container.post {
                if (holder.boundChannelId == boundChannelId && holder.itemView.isAttachedToWindow &&
                    holder.container.hasFocus()
                ) {
                    restoreProgramFocus(holder.container)?.requestFocus()
                }
            }
        }
    }

    private fun blocksForDisplay(programs: List<XtreamEpgListing>): List<DisplayBlock> {
        if (programs.isEmpty()) return emptyList()
        val windowStart = timelineStartSeconds
        val windowEnd = windowStart + (guideWindowMinutes * 60L)
        var cursor = windowStart
        val blocks = mutableListOf<DisplayBlock>()

        programs
            .asSequence()
            .filter { it.stopTimestamp > windowStart && it.startTimestamp < windowEnd }
            .sortedBy { it.startTimestamp }
            .forEach { prog ->
                val clippedStart = max(prog.startTimestamp, windowStart)
                val clippedEnd = min(prog.stopTimestamp, windowEnd)
                if (clippedEnd <= clippedStart) return@forEach

                if (clippedStart > cursor) {
                    blocks.add(DisplayBlock("No Information", clippedStart - cursor, null))
                }
                val displayStart = max(clippedStart, cursor)
                if (clippedEnd <= displayStart) return@forEach
                blocks.add(
                    DisplayBlock(
                        DataUtils.decodeBase64(prog.title).ifBlank { "No Information" },
                        clippedEnd - displayStart,
                        prog
                    )
                )
                cursor = clippedEnd
            }

        if (blocks.isNotEmpty() && cursor < windowEnd) {
            blocks.add(DisplayBlock("No Information", windowEnd - cursor, null))
        }
        return blocks
    }

    private fun holdoverBlocks(programs: List<XtreamEpgListing>): List<DisplayBlock> {
        if (programs.isEmpty()) return emptyList()
        val sorted = programs.sortedBy { it.startTimestamp }
        val now = System.currentTimeMillis() / 1000L
        val startIndex = sorted.indexOfFirst { it.stopTimestamp > now }.takeIf { it >= 0 } ?: 0
        val source = sorted.drop(startIndex).ifEmpty { sorted }
        val windowEnd = timelineStartSeconds + (guideWindowMinutes * 60L)
        val blocks = mutableListOf<DisplayBlock>()
        var cursor = timelineStartSeconds

        for (prog in source) {
            if (cursor >= windowEnd) break
            val title = DataUtils.decodeBase64(prog.title).ifBlank { "No Information" }
            val duration = (prog.stopTimestamp - prog.startTimestamp).coerceAtLeast(30L * 60L)
            val blockEnd = min(windowEnd, cursor + duration)
            blocks.add(DisplayBlock(title, blockEnd - cursor, prog))
            cursor = blockEnd
        }
        return blocks
    }

    private fun currentTimelineStartTimestamp(): Long {
        val cal = Calendar.getInstance().apply {
            val minute = get(Calendar.MINUTE)
            set(Calendar.MINUTE, minute - (minute % 30))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis / 1000L
    }

    private fun isDescendantOf(parent: View, child: View): Boolean {
        var current: View? = child
        while (current != null) {
            if (current === parent) return true
            current = current.parent as? View
        }
        return false
    }

    private fun bindRecordingMarker(view: View,tvTitle: TextView,title: String,channel: Channel,listing: XtreamEpgListing?) {
        val marker=listing?.let { program -> recordingMarkers.firstOrNull { it.channel==channel.name && it.start<program.stopTimestamp*1000 && it.end>program.startTimestamp*1000 } }
        // A clipped half-hour show may still have a short name that fits.
        val width = view.layoutParams.width
        val label = when {
            !tvGuide || width >= view.context.dp(65) -> title
            width < view.context.dp(24) || listing == null -> "\u2022"
            else -> {
                val markerWidth = if (marker == null) 0f else tvTitle.paint.measureText("\u25cf ")
                val available = width - view.paddingLeft - view.paddingRight - markerWidth
                val minutes = ((listing.stopTimestamp - listing.startTimestamp) / 60).coerceAtLeast(1)
                when {
                    tvTitle.paint.measureText(title) <= available -> title
                    tvTitle.paint.measureText("${minutes}m") <= available -> "${minutes}m"
                    else -> "\u2022"
                }
            }
        }
        tvTitle.text = if(marker==null) label else android.text.SpannableString("\u25cf $label").apply {
            setSpan(android.text.style.ForegroundColorSpan(Color.rgb(255,76,76)),0,1,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.contentDescription=title + if(marker==null) "" else if(marker.active) ", recording" else ", recording scheduled"
    }

    private fun bindProgramBlock(inflater: LayoutInflater, container: LinearLayout, index: Int, title: String, durationSec: Long, channel: Channel, listing: XtreamEpgListing?) {
        // Reuse the row's cards as RecyclerView rebinds channels instead of
        // inflating the entire four-hour guide again on each vertical step.
        val view = container.getChildAt(index)
            ?: inflater.inflate(R.layout.item_epg_program, container, false)
        view.animate().cancel()
        view.scaleX = 1f
        view.scaleY = 1f
        view.elevation = if (view.isFocused) 6f else 0f
        val tvTitle = view.findViewById<TextView>(R.id.tvProgramTitle)
        view.tag=title to listing
        view.setTag(R.id.ivNowPlayingIndicator, channel.id)
        applyProgramFocusStyle(view, view.isFocused)
        if (!tvGuide) {
            tvTitle.setTextColor(Color.WHITE)
            tvTitle.setTypeface(null, android.graphics.Typeface.NORMAL)
        }

        val width = ((durationSec / 60f) * pxPerMinute).toInt().coerceAtLeast(1)
        if (view.layoutParams.width != width) {
            view.layoutParams = LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        if (tvGuide) {
            tvTitle.includeFontPadding = false
            tvTitle.maxLines = 2
            tvTitle.textSize = if (width < view.context.dp(90)) 12f else 14f
            tvTitle.gravity = if (width < view.context.dp(65)) android.view.Gravity.CENTER
                else android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            applyCardPadding(tvTitle)
        }
        bindRecordingMarker(view,tvTitle,title,channel,listing)
        // Keep clipped timeline slivers visible, but do not make the remote stop
        // on a card too narrow to identify or select reliably.
        view.isFocusable = width >= view.context.dp(24)
        view.isFocusableInTouchMode = view.isFocusable
        view.isLongClickable = true
        
        view.setOnClickListener {
            if (visibilityEditMode) onVisibilityToggleClick(channel) else onProgramClick(channel, listing)
        }
        
        // Some remotes send a long-press key flag before the normal View timer expires.
        var held = false
        view.setOnKeyListener { v, key, event ->
            if (key != android.view.KeyEvent.KEYCODE_DPAD_CENTER && key != android.view.KeyEvent.KEYCODE_ENTER) return@setOnKeyListener false
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) held=false
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.isLongPress && !held) {
                v.cancelLongPress()
                v.isPressed=false
                v.performLongClick()
            }
            held
        }
        view.setOnLongClickListener {
            held=true
            if (!visibilityEditMode) onProgramLongClick(channel, listing)
            true 
        }

        view.setOnFocusChangeListener { _, hasFocus ->
            applyProgramFocusStyle(view, hasFocus)
            if (hasFocus) {
                view.animate().cancel()
                view.elevation = 6f
                val rv = container.parent?.parent?.parent as? RecyclerView
                val rowView = container.parent?.parent as? View
                if (rv != null && rowView != null) {
                    val pos = rv.getChildAdapterPosition(rowView)
                    if (pos != RecyclerView.NO_POSITION) {
                        focusedRowPosition = pos
                    }
                }
                onProgramFocus(channel, listing)
            } else {
                view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                view.elevation = 0f
            }
        }
        if (view.parent == null) container.addView(view)
    }

    // Keep the full time slot for focus navigation. Only inset its paint and text.
    private fun fitVisibleCards(holder: VH) {
        val viewport = holder.hsv
        if (viewport.width <= 0) return
        for (i in 0 until holder.container.childCount) {
            val card = holder.container.getChildAt(i)
            if (card.right > viewport.scrollX && card.left < viewport.scrollX + viewport.width) {
                applyCardPadding(card)
            }
        }
    }

    private fun applyCardPadding(view: View, newCard: GradientDrawable? = null) {
        val viewport = view.parent?.parent as? HorizontalScrollView
        // Initial binding precedes the assignment of the time slot's pixel width.
        val full = view.layoutParams.width.coerceAtLeast(1)
        val scroll = viewport?.scrollX ?: 0
        val extent = viewport?.width ?: 0
        val left = (scroll - view.left).coerceIn(0, full)
        val right = (view.left + full - scroll - extent).coerceIn(0, full)
        val visible = extent > 0 && left + right < full
        val cutStart = if (visible) left else 0
        val cutEnd = if (visible) right else 0
        val width = full - cutStart - cutEnd
        val pad = view.context.dp(when {
            width < view.context.dp(36) -> 2
            width < view.context.dp(65) -> 4
            width < view.context.dp(90) -> 5
            else -> 10
        })
        if (newCard == null && view.paddingLeft == pad + cutStart && view.paddingRight == pad + cutEnd) return
        val card = newCard ?: (view.background as? android.graphics.drawable.InsetDrawable)?.drawable ?: return
        val gap = view.context.dp(1)
        view.background = android.graphics.drawable.InsetDrawable(card, cutStart + gap, gap, cutEnd + gap, gap)
        view.setPadding(cutStart + pad, 0, cutEnd + pad, 0)
    }

    private fun applyProgramFocusStyle(view: View, focused: Boolean) {
        view.isSelected = focused
        if (tvGuide) {
            val context = view.context
            val listing = (view.tag as? Pair<*, *>)?.second as? XtreamEpgListing
            val now = System.currentTimeMillis() / 1000
            val live = listing != null && now >= listing.startTimestamp && now < listing.stopTimestamp
            val accent = AppearanceTheme.accentColor(context)
            val color = when {
                focused -> androidx.core.graphics.ColorUtils.blendARGB(0xff122040.toInt(), accent, 0.35f)
                live -> 0xff203955.toInt()
                listing == null -> 0xff101a29.toInt()
                else -> 0xff162338.toInt()
            }
            val card = if (focused && AppearanceTheme.fade(context) != null)
                AppearanceTheme.panel(context, 0.78f, 5)
            else GradientDrawable().apply {
                setColor(color)
                cornerRadius = context.dp(5).toFloat()
            }
            if (focused) card.setStroke(context.dp(2), Color.WHITE)
            applyCardPadding(view, card)
            (view as TextView).setTextColor(when {
                focused || live -> Color.WHITE
                listing == null -> 0xff91a5be.toInt()
                else -> 0xffd8e4f6.toInt()
            })
            return
        }
        if (!focused) {
            view.background = AppearanceTheme.epgProgramBackground(view.context)
            return
        }
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = view.context.dp(4).toFloat()
            setColor(Color.parseColor("#242424"))
            setStroke(view.context.dp(2), AppearanceTheme.accentColor(view.context))
        }
    }

    override fun onViewRecycled(holder: VH) {
        super.onViewRecycled(holder)
        sync.unregister(holder.hsv)
        holder.boundChannelId = null
        holder.itemView.animate().cancel()
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.itemView.elevation = 0f
        applyChannelFocusStyle(holder, false)
        holder.container.children.forEach { card ->
            card.animate().cancel()
            card.setOnClickListener(null)
            card.setOnLongClickListener(null)
            card.setOnKeyListener(null)
            card.onFocusChangeListener = null
        }
        Glide.with(holder.itemView.context).clear(holder.ivLogo)
    }

    override fun getItemCount() = channels.size

    private fun notifyRowFocusChanged(position: Int) {
        if (position in channels.indices) notifyItemChanged(position, "ROW_FOCUS_CHANGED")
    }

    private fun android.content.Context.dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val guideWindowMinutes = EpgGuideRange.WINDOW_MINUTES
    }
}
