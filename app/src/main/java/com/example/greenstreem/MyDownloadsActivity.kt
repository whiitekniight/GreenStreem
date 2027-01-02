package com.example.greenstreem

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MyDownloadsActivity : AppCompatActivity() {
    private val library by lazy { DownloadLibrary(applicationContext) }
    private val narrow get() = resources.configuration.screenWidthDp < 600
    private val compact get() = resources.configuration.screenHeightDp < 410
    private val columns get() = if (resources.configuration.screenWidthDp >= 920) 2 else 1
    private val tv get() = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
    private val accent by lazy { AppearanceTheme.accentColor(this) }
    private val muted = 0xffb4c5df.toInt()
    private val folders by lazy {
        listOfNotNull(MovieFolder.savedNas(this), MovieFolder.savedUsb(this), MovieFolder.device(this))
    }
    private lateinit var folder: MovieFolder
    private lateinit var root: FrameLayout
    private lateinit var page: LinearLayout
    private lateinit var location: TextView
    private lateinit var counter: TextView
    private lateinit var notice: TextView
    private lateinit var list: RecyclerView
    private lateinit var refresh: TextView
    private val tabs = mutableListOf<TextView>()
    private val cards = Cards()
    private var files: List<SavedMovie> = emptyList()
    private var loading: Job? = null
    private var catalog: Map<String, List<XtreamVodStream>>? = null
    private var returnKey: String? = null
    private var reopen = false
    private var playing: SavedMovie? = null
    private var player: ExoPlayer? = null
    private var video: PlayerView? = null
    private var ticker: Job? = null
    private var ready = false

    private fun px(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun row(vertical: Boolean = false) = LinearLayout(this).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun text(value: String, size: Int, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun LinearLayout.place(view: View, width: Int = -2, height: Int = -2, weight: Float = 0f,
                                   left: Int = 0, top: Int = 0) {
        addView(view, LinearLayout.LayoutParams(width, height, weight).apply {
            marginStart = px(left)
            topMargin = px(top)
        })
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!ProFeatureGate.require(this, "My Downloads is available in GreenStreem Pro.")) return
        catalog = MainActivity.downloadHost.get()?.takeUnless { it.isDestroyed }?.enterDownloads()
        val source = state?.getString("source") ?: MovieFolder.current(this).typeLabel
        folder = folders.firstOrNull { it.typeLabel == source } ?: folders.first()
        returnKey = state?.getString("selection")
        reopen = state?.getBoolean("watching") == true
        root = FrameLayout(this).apply { setBackgroundColor(0xff080f1d.toInt()) }
        page = row(true).apply {
            val pad = px(if (narrow) 13 else 28)
            setPadding(pad, px(if (compact) 6 else 16), pad, 0)
        }
        val heading = row()
        heading.place(storageChip("‹  Back") { finish() })
        heading.place(text("My Downloads", if (narrow) 19 else 25, bold = true), 0, weight = 1f, left = 14)
        refresh = storageChip("Refresh", tint = 0xff233854.toInt()) { load() }
        heading.place(refresh)
        page.place(heading, -1)

        val toolbar = row()
        folders.forEachIndexed { index, sourceFolder ->
            val button = storageChip(sourceFolder.typeLabel) {
                if (folder !== sourceFolder) {
                    folder = sourceFolder
                    returnKey = null
                }
                load()
            }
            button.setOnFocusChangeListener { _, focused ->
                button.setTextColor(if (focused) Color.WHITE else if (button.isSelected) accent else muted)
            }
            tabs.add(button)
            toolbar.place(button, left = if (index == 0) 0 else 8)
        }
        counter = text("", 14, accent, true).apply { gravity = Gravity.END }
        toolbar.place(counter, 0, weight = 1f)
        page.place(toolbar, -1, top = if (compact) 2 else 10)
        location = text("", if (narrow) 12 else 14, muted).apply {
            maxLines = if (narrow) 2 else 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        page.place(location, -1, top = 6)
        list = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MyDownloadsActivity, columns)
            adapter = cards
            itemAnimator = null
            clipToPadding = false
            setPadding(0, 0, 0, px(12))
        }
        notice = text("", 17, muted).apply { gravity = Gravity.CENTER }
        val body = FrameLayout(this).apply {
            addView(list)
            addView(notice)
        }
        page.place(body, -1, 0, 1f, top = if (compact) 4 else 14)
        root.addView(page)
        setContentView(root)
        onBackPressedDispatcher.addCallback(this) {
            val controls = video
            if (controls == null) finish()
            else if (controls.isControllerFullyVisible) controls.hideController()
            else closePlayer()
        }
        load()
    }

    private fun load() {
        loading?.cancel()
        val chosen = folder
        tabs.forEachIndexed { i, tab ->
            tab.isSelected = folders[i] === chosen
            tab.background = AppearanceTheme.categoryBackground(this)
            tab.setTextColor(if (tab.isFocused) Color.WHITE else if (tab.isSelected) accent else muted)
            tab.text = if (tab.isSelected) "✓  " + folders[i].typeLabel else folders[i].typeLabel
        }
        location.text = chosen.label.substringAfter("·").trim()
        counter.text = ""
        notice.visibility = View.VISIBLE
        notice.text = "Looking for saved movies…"
        list.visibility = View.INVISIBLE
        loading = lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { library.scan(chosen) } }
            if (folder !== chosen) return@launch
            files = found.getOrDefault(emptyList())
            cards.notifyDataSetChanged()
            if (files.isEmpty()) {
                notice.text = when {
                    found.isFailure -> "Can’t open this folder. Check the drive or network and choose Refresh."
                    MovieDownloads.current != null -> "Your movie will appear here after it finishes downloading. Choose Refresh to check again."
                    else -> "No movies here yet. Open a movie and choose Download."
                }
                refresh.requestFocus()
                return@launch
            }
            counter.text = if (files.size == 1) "1 movie" else files.size.toString() + " movies"
            notice.visibility = View.GONE
            list.visibility = View.VISIBLE
            val index = files.indexOfFirst { it.key == returnKey }.coerceAtLeast(0)
            focusMovie(index)
            if (reopen && files[index].key == returnKey) play(files[index], library.position(files[index]))
            reopen = false
            // Index previously downloaded files without fetching a catalog or contacting a video server.
            val source = catalog
            withContext(Dispatchers.IO) { DownloadPosters.fill(applicationContext, found.getOrThrow(), source) }
            for (i in 0 until list.childCount) {
                (list.getChildViewHolder(list.getChildAt(i)) as? Card)?.reloadCover()
            }
        }
    }

    private fun focusMovie(index: Int) {
        if (index !in files.indices) return
        fun select() {
            if (player != null || isDestroyed || isFinishing) return
            val card = list.findViewHolderForAdapterPosition(index) as? Card ?: return
            val primary = card.primary()
            if (tv && primary.isInTouchMode) primary.requestFocusFromTouch() else primary.requestFocus()
        }
        if (list.isLayoutRequested || list.hasPendingAdapterUpdates() || list.findViewHolderForAdapterPosition(index) == null) {
            list.doOnNextLayout { list.post { select() } }
            list.scrollToPosition(index)
        } else select()
    }

    private inner class Cards : RecyclerView.Adapter<Card>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Card()
        override fun getItemCount() = files.size
        override fun onBindViewHolder(holder: Card, position: Int) = holder.bind(files[position])
        override fun onViewRecycled(holder: Card) { Glide.with(applicationContext).clear(holder.image) }
    }

    private inner class Card : RecyclerView.ViewHolder(row(true)) {
        val image = ImageView(this@MyDownloadsActivity)
        private val placeholder = text("", 18, Color.WHITE, true)
        private val heading = text("", if (narrow || compact) 17 else 19, bold = true)
        private val metadata = text("", 13, muted)
        private val marker = text("", 11, accent, true)
        private val time = text("", 13, muted)
        private val progress = ProgressBar(this@MyDownloadsActivity, null, android.R.attr.progressBarStyleHorizontal)
        private val resume = storageChip("Resume", tint = 0xff2856b8.toInt()) { play(item, library.position(item)) }
        private val start = storageChip("Play", tint = 0xff13665d.toInt()) { play(item, 0) }
        private val delete = storageChip("Delete", tint = 0xff882744.toInt()) { confirmRemoval(item) }
        private lateinit var item: SavedMovie

        init {
            val card = itemView as LinearLayout
            val padding = if (narrow || compact) 10 else 13
            card.layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                bottomMargin = px(12)
                if (columns > 1) marginEnd = px(10)
            }
            card.setPadding(px(padding), px(padding), px(padding), px(padding))
            card.background = AppearanceTheme.panel(this@MyDownloadsActivity, .2f, 18).apply {
                setStroke(px(1), 0xff27395a.toInt())
            }
            val body = row()
            val poster = FrameLayout(this@MyDownloadsActivity).apply {
                background = AppearanceTheme.panel(this@MyDownloadsActivity, .64f, 12)
                clipToOutline = true
                placeholder.gravity = Gravity.CENTER
                placeholder.setPadding(px(6), 0, px(6), 0)
                placeholder.maxLines = 4
                placeholder.ellipsize = TextUtils.TruncateAt.END
                addView(placeholder)
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                addView(image)
            }
            val width = if (narrow) 86 else if (compact) 94 else 116
            body.place(poster, px(width), px(width * 3 / 2))
            val info = row(true)
            heading.maxLines = if (compact) 1 else 2
            heading.ellipsize = TextUtils.TruncateAt.END
            info.place(marker, -1)
            info.place(heading, -1, top = if (compact) 2 else 8)
            info.place(metadata, -1, top = 5)
            info.place(time, -1, top = if (compact) 3 else 7)
            progress.progressDrawable = AppearanceTheme.progressDrawable(this@MyDownloadsActivity)
            progress.max = 1000
            info.place(progress, -1, px(7), top = 6)
            body.place(info, 0, weight = 1f, left = if (narrow) 12 else 16)
            card.place(body, -1)
            val actions = row()
            listOf(resume, start, delete).forEach { button ->
                button.textSize = 13f
                button.setPadding(px(10), px(4), px(10), px(4))
                button.minimumHeight = px(if (tv) 38 else 46)
                actions.place(button, if (narrow) 0 else -2, weight = if (narrow) 1f else 0f,
                    left = if (button === delete) 10 else 0)
                if (button === resume) (button.layoutParams as LinearLayout.LayoutParams).marginEnd = px(10)
                button.setOnFocusChangeListener { _, focused -> if (focused) returnKey = item.key }
            }
            (if (narrow) card else info).place(actions, -1, top = if (compact) 6 else 12)
        }

        fun primary() = if (resume.visibility == View.VISIBLE) resume else start

        fun bind(movie: SavedMovie) {
            item = movie
            placeholder.text = movie.title
            heading.text = movie.title
            metadata.text = movie.folder.typeLabel + "    •    " + movie.name.substringAfterLast('.').uppercase() +
                "    •    " + Formatter.formatFileSize(this@MyDownloadsActivity, movie.size)
            reloadCover()
            updateButtons()
        }

        fun reloadCover() {
            val file = DownloadPosters.cover(applicationContext, item.address)
            placeholder.visibility = if (file.isFile) View.GONE else View.VISIBLE
            Glide.with(this@MyDownloadsActivity).load(file.takeIf { it.isFile }).dontAnimate().into(image)
        }

        fun updateButtons() {
            val pos = library.position(item)
            val total = library.duration(item)
            marker.text = if (pos > 0) "CONTINUE WATCHING" else "SAVED MOVIE"
            time.text = if (pos > 0) "Resume at " + DownloadRules.clock(pos) +
                if (total > 0) "  /  " + DownloadRules.clock(total) else ""
                else if (total > 0) DownloadRules.clock(total) else ""
            time.visibility = if (time.text.isEmpty()) View.GONE else View.VISIBLE
            progress.visibility = if (pos > 0 && total > 0) View.VISIBLE else View.GONE
            if (total > 0) progress.progress = (pos * 1000 / total).toInt()
            resume.visibility = if (pos > 0) View.VISIBLE else View.GONE
            start.text = if (pos > 0) "Restart" else "Play"
            start.contentDescription = if (pos > 0) "Play from start" else "Play"
        }
    }

    private var removing = false

    private fun confirmRemoval(movie: SavedMovie) {
        if (removing) return
        val dialog = AlertDialog.Builder(this)
            .setTitle("Delete this download?")
            .setMessage(movie.name + "\n\n" + movie.folder.label + "\n\nThis removes the saved file from this folder.")
            .setNegativeButton("Keep", null)
            .setPositiveButton("Delete") { _, _ ->
                removing = true
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { library.remove(movie) } }
                    removing = false
                    if (result.isFailure) {
                        Toast.makeText(this@MyDownloadsActivity, "Couldn’t delete the file. Refresh and check storage access.", Toast.LENGTH_LONG).show()
                    } else {
                        val i = files.indexOfFirst { it.key == movie.key }
                        if (i >= 0) {
                            files = files.filterIndexed { index, _ -> index != i }
                            cards.notifyItemRemoved(i)
                            if (files.isEmpty()) load() else {
                                counter.text = if (files.size == 1) "1 movie" else files.size.toString() + " movies"
                                focusMovie(i.coerceAtMost(files.lastIndex))
                            }
                        }
                        Toast.makeText(this@MyDownloadsActivity, "Download deleted", Toast.LENGTH_SHORT).show()
                    }
                }
            }.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
    }

    private fun play(movie: SavedMovie, position: Long) {
        if (player != null || removing) return
        returnKey = movie.key
        val view = PlayerView(this).apply {
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            keepScreenOn = true
            controllerShowTimeoutMs = 3500
            setBackgroundColor(Color.BLACK)
        }
        video = view
        playing = movie
        page.visibility = View.GONE
        root.addView(view)
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val p = ExoPlayer.Builder(this, renderers)
            .setSeekBackIncrementMs(10_000L).setSeekForwardIncrementMs(30_000L).build()
        player = p
        ready = false
        view.player = p
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (player !== p) return
                if (state == Player.STATE_READY) {
                    ready = true
                    android.util.Log.i("SavedPlayback", "Ready source=" + movie.folder.typeLabel + " positionMs=" + p.currentPosition + " durationMs=" + p.duration)
                }
                if (state == Player.STATE_ENDED) closePlayer(ended = true)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (player !== p) return
                if (!isPlaying) checkpoint()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== p) return
                android.util.Log.w("SavedPlayback", "Playback error " + error.errorCodeName)
                closePlayer()
                Toast.makeText(this@MyDownloadsActivity, "Can’t play this saved file. Check the drive or network and try again.", Toast.LENGTH_LONG).show()
            }
        })
        p.setMediaSource(movie.mediaSource(this), position)
        p.prepare()
        p.play()
        view.requestFocus()
        ticker = lifecycleScope.launch {
            while (player === p) {
                delay(3000)
                checkpoint()
            }
        }
    }

    private fun checkpoint(ended: Boolean = false) {
        val movie = playing ?: return
        val p = player ?: return
        if (ready && (p.playbackState == Player.STATE_READY || ended))
            library.remember(movie, p.currentPosition, p.duration, ended)
    }

    private fun closePlayer(ended: Boolean = false) {
        val p = player ?: return
        checkpoint(ended)
        ticker?.cancel()
        player = null
        playbackRelease(p)
        val index = files.indexOfFirst { it.key == playing?.key }
        playing = null
        page.visibility = View.VISIBLE
        (list.findViewHolderForAdapterPosition(index) as? Card)?.updateButtons()
        focusMovie(index)
    }

    private fun playbackRelease(p: ExoPlayer) {
        video?.let {
            it.player = null
            root.removeView(it)
        }
        video = null
        p.release()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val p = player
        if (p != null && event.keyCode in listOf(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) p.seekForward() else p.seekBack()
                video?.showController()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        checkpoint()
        if (::folder.isInitialized) outState.putString("source", folder.typeLabel)
        outState.putString("selection", returnKey)
        outState.putBoolean("watching", player != null)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        checkpoint()
        player?.pause()
        super.onPause()
    }

    override fun onStop() {
        closePlayer()
        super.onStop()
    }

    override fun onDestroy() {
        closePlayer()
        super.onDestroy()
    }
}
