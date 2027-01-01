package com.example.greenstreem

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import android.view.View
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.MediaItem
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.PlayerView
import jcifs.smb.SmbRandomAccessFile
import java.text.DateFormat
import java.util.Date

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class RecordingsActivity : AppCompatActivity() {
    private fun recordingSourceFactory(data: androidx.media3.datasource.DataSource.Factory) =
        ProgressiveMediaSource.Factory(data,DefaultExtractorsFactory().setTsExtractorTimestampSearchBytes(1 shl 20))
    private val folderPicker=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if(uri!=null) runCatching {
            contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            getSharedPreferences(DownloadPrefs.PREFS_NAME,0).edit().putString("recording_tree_uri",uri.toString()).apply()
        }.onFailure { chooseBuiltInStorage() }
        showJobs()
    }
    private var player: ExoPlayer?=null
    private val casting by lazy { TvCastingController(this) }
    private val selectedRecordingIds=linkedSetOf<String>()
    private var updateChecks: () -> Unit = {}
    private var lastRowId: String? = null
    private var recordingList: ListView?=null
    private data class Row(val local: RecordingSchedule.Job?=null,val remote: org.json.JSONObject?=null) {
        val id: String get()=local?.id ?: "pc:"+remote!!.getString("id")
    }
    private var rows=emptyList<Row>()
    private var remoteJobs=emptyList<org.json.JSONObject>()
    private var listAdapter: android.widget.BaseAdapter?=null
    private var refreshJob: kotlinx.coroutines.Job?=null
    private var remoteStatus: TextView?=null
    private enum class Tab(val title: String) { SAVED("Saved"), SCHEDULE("Scheduled"), ALL("All activity") }
    private var tab = Tab.SAVED
    private val tabs = mutableMapOf<Tab, TextView>()
    private val narrow get() = resources.configuration.screenWidthDp < 600
    private fun px(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun panel(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = px(radius).toFloat()
    }
    internal fun chip(label: String, selected: Boolean = false, tint: Int? = null, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = if (narrow) 13f else 15f
        gravity = android.view.Gravity.CENTER
        setTextColor(Color.WHITE)
        isFocusable = true
        minimumHeight = px(44)
        val pad = px(if (narrow) 8 else 16)
        setPadding(pad, px(6), pad, px(6))
        val active = panel(0xff26445a.toInt(), 24).apply {
            AppearanceTheme.fade(this@RecordingsActivity)?.let {
                orientation = GradientDrawable.Orientation.LEFT_RIGHT
                colors = intArrayOf(it.start,it.end)
            }
            setStroke(px(2),Color.WHITE)
        }
        val rest = panel(tint ?: if (selected) 0xff35435a.toInt() else 0xff292e39.toInt(), 24)
        if (selected) rest.setStroke(px(1), AppearanceTheme.accentColor(this@RecordingsActivity))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed),active)
            addState(intArrayOf(android.R.attr.state_focused),active)
            addState(intArrayOf(),rest)
        }
        setOnClickListener { action() }
    }
    private fun Row.label() = (if (id in selectedRecordingIds) "✓  " else "") +
        (local?.title ?: remote!!.optString("title","Recording"))
    private fun Row.pending() = (local?.state ?: remote?.optString("state")) in listOf("Scheduled", "Recording")
    private fun Row.saved() = !pending() && (local?.bytes ?: remote?.optLong("bytes") ?: 0L) > 0
    private fun Row.startTime() = local?.start ?: remote!!.getLong("start")

    private fun refreshRows() {
        val list=recordingList ?: return
        val oldPosition=list.firstVisiblePosition
        val oldId=rows.getOrNull(oldPosition)?.id
        val offset=list.getChildAt(0)?.top ?: 0
        val selected = list.selectedItemPosition
        val focusedId=rows.getOrNull(selected)?.id
        val selectedTop=list.getChildAt(selected-oldPosition)?.top ?: 0
        val all = RecordingSchedule.jobs(this).map { Row(local=it) } + remoteJobs.map { Row(remote=it) }
        val saved = all.filter { it.saved() }
        val scheduled = all.filter { it.pending() }
        tabs[Tab.SAVED]?.text = "Saved (${saved.size})"
        tabs[Tab.SCHEDULE]?.text = "Scheduled (${scheduled.size})"
        val updated = when (tab) {
            Tab.SAVED -> saved.sortedByDescending { it.startTime() }
            Tab.SCHEDULE -> scheduled.sortedBy { it.startTime() }
            Tab.ALL -> all.sortedByDescending { it.startTime() }
        }
        if (rows == updated && list.childCount > 0) return
        rows = updated
        listAdapter?.notifyDataSetChanged()
        if(focusedId!=null && list.hasFocus()) list.setSelectionFromTop(rows.indexOfFirst { it.id==focusedId }.takeIf { it>=0 } ?: selected.coerceAtMost(rows.lastIndex),selectedTop)
        else list.setSelectionFromTop(rows.indexOfFirst { it.id==oldId }.takeIf { it>=0 } ?: oldPosition.coerceAtMost((rows.size-1).coerceAtLeast(0)),offset)
    }
    private suspend fun refreshRemote() {
        if(PcRecorder.connected(this)) runCatching { PcRecorder.jobs(this) }.onSuccess { result ->
            val array=result.getJSONArray("jobs")
            remoteJobs=(0 until array.length()).map { array.getJSONObject(it) }
            remoteStatus?.text="Computer: ${result.optString("folder")}"
        }.onFailure { remoteStatus?.text="GreenStreem Server unavailable. Keep it running on the same network. Previously loaded recordings remain listed." }
        else remoteJobs=emptyList()
        refreshRows()
    }
    private fun canDelete(job: RecordingSchedule.Job) = job.state !in listOf("Scheduled","Recording") && !RecordingService.isRecording(job.id)
    private fun toggleSelection(job: RecordingSchedule.Job) {
        if(!canDelete(job)) { Toast.makeText(this,"Cancel this recording and wait for it to stop before deleting",Toast.LENGTH_LONG).show(); return }
        if(!selectedRecordingIds.add(job.id)) selectedRecordingIds.remove(job.id)
        lastRowId = job.id
        updateChecks()
    }
    override fun onCreate(state: Bundle?) { super.onCreate(state)
        if(!ProFeatureGate.require(this,"Scheduled recordings are available in GreenStreem Pro.")) return
        if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),802)
        onBackPressedDispatcher.addCallback(this, object: androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if(player!=null) { player?.release(); player=null; showJobs() }
                else if(selectedRecordingIds.isNotEmpty()) { selectedRecordingIds.clear(); updateChecks() }
                else if(tab != Tab.SAVED) { tab = Tab.SAVED; showJobs() }
                else finish()
            }
        })
        showJobs()
        if (state == null && intent.getBooleanExtra("series",false)) seriesList()
        if (state == null && intent.getBooleanExtra("choose_storage", false)) chooseRecordingStorage()
    }
    override fun onResume() {
        super.onResume(); if(player==null) showJobs()
        refreshJob?.cancel()
        refreshJob=lifecycleScope.launch { while(true) {
            if(player==null && selectedRecordingIds.isEmpty()) refreshRemote()
            kotlinx.coroutines.delay(5000)
        } }
    }
    override fun onPause() { refreshJob?.cancel();super.onPause() }
    private data class LayoutState(val tab: Tab, val destination: String?, val connected: Boolean, val alarms: Boolean, val narrow: Boolean)
    private var layoutState: LayoutState? = null

    private fun showJobs() {
        val destination = RecordingLocalFolders.destination(this, detailed = true)
        val layout = LayoutState(tab, destination, PcRecorder.connected(this),
            !PcRecorder.enabled(this) && !RecordingSchedule.alarmAllowed(this), narrow)
        if (layout == layoutState && recordingList?.parent != null && recordingList?.rootView === window.decorView) {
            val list = recordingList ?: return
            val selecting = selectedRecordingIds.isNotEmpty()
            selectedRecordingIds.retainAll(RecordingSchedule.jobs(this).filter(::canDelete).map { it.id }.toSet())
            refreshRows()
            if (selecting && selectedRecordingIds.isEmpty() && !list.isInTouchMode) list.requestFocus()
            updateChecks()
            if (rows.isEmpty() && !list.isInTouchMode) tabs[tab]?.requestFocus()
            return
        }
        layoutState = layout
        val previousPosition=recordingList?.firstVisiblePosition ?: 0
        val previousSelection=recordingList?.selectedItemPosition ?: -1
        val selectedTop=recordingList?.getChildAt(previousSelection-previousPosition)?.top ?: 0
        val previousOffset=recordingList?.getChildAt(0)?.top ?: 0
        val jobs=RecordingSchedule.jobs(this).sortedByDescending { it.start }
        selectedRecordingIds.retainAll(jobs.filter { canDelete(it) }.map { it.id }.toSet())
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = px(if (narrow) 10 else 22)
            setPadding(pad, px(10), pad, px(8))
            setBackgroundColor(0xff14161d.toInt())
        }
        fun line() = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            root.addView(this, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = px(9) })
        }
        fun LinearLayout.place(view: View, weight: Float = 0f) {
            addView(view, LinearLayout.LayoutParams(if (weight > 0) 0 else -2,-2,weight).apply {
                if (childCount > 0) marginStart = px(if (narrow) 5 else 10)
            })
        }
        val heading = line()
        heading.place(chip("‹  Back") { onBackPressedDispatcher.onBackPressed() })
        heading.place(TextView(this).apply {
            text = "Recordings"
            setTypeface(null,android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            textSize = if(narrow) 20f else 24f
        },1f)
        val tools = if (narrow) line() else heading
        val toolWeight = if (narrow) 1f else 0f
        if(destination!=null) tools.place(chip("Storage") { chooseRecordingStorage() }, toolWeight)
        tools.place(chip("Advanced") { advancedOptions() }, toolWeight)
        val setup = line()
        setup.place(chip("Record to NAS", tint=0xff334ea3.toInt()) { RecordingSetup(this,::showJobs).start(false) },1f)
        setup.place(chip("Record to USB", tint=0xff116659.toInt()) { RecordingSetup(this,::showJobs).start(true) },1f)
        setup.place(chip("Series", tint=0xff674092.toInt()) { seriesList() },if(narrow) .65f else 1f)
        val toolbar = line()
        tabs.clear()
        Tab.values().forEach { item ->
            val button = chip(item.title, tab == item) {
                if (tab != item) {
                    tab = item
                    recordingList = null
                    showJobs()
                } else if (rows.isNotEmpty()) recordingList?.requestFocus()
            }
            tabs[item] = button
            toolbar.place(button, if (narrow) (if(item==Tab.SCHEDULE) 1.35f else 1f) else 0f)
        }
        val delete = chip("Delete selected", tint = 0xffac2945.toInt()) {
            confirmDelete(RecordingSchedule.jobs(this).filter { it.id in selectedRecordingIds && canDelete(it) })
        }
        val clear = chip("Clear selection") {
            recordingList?.requestFocus()
            selectedRecordingIds.clear()
            updateChecks()
        }
        delete.setTypeface(null, android.graphics.Typeface.BOLD)
        toolbar.place(delete, if (narrow) 1.4f else 0f)
        toolbar.place(clear, if (narrow) 1f else 0f)
        val shortcut = TextView(this).apply {
            text = "Press → on a recording to reach Delete selected"
            textSize = 14f
            setTextColor(0xffc4d0dc.toInt())
        }
        if (!narrow) toolbar.place(shortcut, 1f)
        // Keep the same ListView and selected child while switching selection mode.
        updateChecks = {
            val selecting = selectedRecordingIds.isNotEmpty()
            tabs.values.forEach { it.visibility = if (selecting) View.GONE else View.VISIBLE }
            delete.text = "Delete selected (${selectedRecordingIds.size})"
            delete.visibility = if (selecting) View.VISIBLE else View.GONE
            clear.visibility = delete.visibility
            shortcut.visibility = if (selecting && !toolbar.isInTouchMode) View.VISIBLE else View.GONE
            recordingList?.let { current ->
                for (i in 0 until current.childCount) {
                    val row = rows.getOrNull(current.firstVisiblePosition + i) ?: continue
                    current.getChildAt(i).findViewWithTag<TextView>("recording_title")?.text = row.label()
                }
            }
        }
        updateChecks()
        val status = line()
        val marker = if (destination == null) 0xffffcc82.toInt() else 0xff78edcf.toInt()
        val storage = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(px(if(narrow) 8 else 14), px(5), px(10), px(5))
            background = panel(if (destination == null) 0xff352c21.toInt() else 0xff153638.toInt(),12)
                .apply { setStroke(px(1), if (destination == null) 0xff885e31.toInt() else 0xff2b7469.toInt()) }
        }
        if (!narrow) storage.place(ImageView(this).apply {
            setImageResource(R.drawable.gs_folder_tree)
            setColorFilter(marker)
        })
        val location = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        location.addView(TextView(this).apply {
            text = if (destination == null) "RECORDING STORAGE" else "NEW RECORDINGS SAVE TO"
            textSize = if (narrow) 10f else 11f
            letterSpacing = .07f
            setTypeface(null,android.graphics.Typeface.BOLD)
            setTextColor(marker)
        })
        location.addView(TextView(this).apply {
            text = destination ?: "Choose a storage location"
            setTextColor(Color.WHITE)
            textSize = if(narrow) 13f else 16f
            setTypeface(null,android.graphics.Typeface.BOLD)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        storage.place(location,1f)
        status.place(storage,1f)
        status.place(chip(if (destination == null) "Other storage" else "TV guide") {
            if (destination == null) chooseRecordingStorage() else openGuide()
        })
        if (layout.alarms) {
            root.addView(chip("Allow alarms to schedule recordings") {
                runCatching { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
                    .onFailure { Toast.makeText(this,"Enable Alarms & reminders in Android Settings",Toast.LENGTH_LONG).show() }
            })
        }
        val list=ListView(this)
        listAdapter=object: android.widget.BaseAdapter() {
            override fun getCount()=rows.size
            override fun getItem(position:Int)=rows[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getView(position:Int,convertView:android.view.View?,parent:android.view.ViewGroup):android.view.View {
                val row=rows[position]
                val channel=row.local?.channel ?: row.remote!!.optString("channel","")
                val start=row.local?.start ?: row.remote!!.optLong("start")
                val state=row.local?.state ?: row.remote!!.optString("state")
                val repeating=row.local?.let { it.repeating() } ?: (row.remote!!.optString("repeat_mode",if(row.remote!!.optInt("weekly")==1) "weekly" else "once")!="once")
                val mode=row.local?.repeatMode ?: row.remote!!.optString("repeat_mode","weekly")
                val before=row.local?.padBefore ?: row.remote!!.optInt("pad_before")
                val after=row.local?.padAfter ?: row.remote!!.optInt("pad_after")
                val holder = LinearLayout(this@RecordingsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(px(16),px(11),px(16),px(11))
                    val highlight = panel(0xff334158.toInt(),12).apply { setStroke(px(2), Color.WHITE) }
                    background = StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_selected),highlight)
                        addState(intArrayOf(android.R.attr.state_pressed),highlight)
                        addState(intArrayOf(),panel(0xff212631.toInt(),12))
                    }
                }
                val summary = LinearLayout(this@RecordingsActivity).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
                summary.place(TextView(this@RecordingsActivity).apply {
                    tag = "recording_title"
                    text = row.label()
                    setTextColor(Color.WHITE)
                    textSize=18f
                    maxLines=2
                    ellipsize=android.text.TextUtils.TruncateAt.END
                    setTypeface(null,android.graphics.Typeface.BOLD)
                },1f)
                summary.place(TextView(this@RecordingsActivity).apply {
                    text = when { state=="Recording" -> "● Recording"; state=="Scheduled" -> "Scheduled"
                        state=="Failed" -> "Failed"; row.saved() -> "▶ Saved"; else -> state }
                    setTextColor(when (state) {
                        "Recording","Failed" -> 0xffff818a.toInt()
                        "Scheduled" -> 0xff9ec8ff.toInt()
                        else -> 0xff77e2bf.toInt()
                    })
                })
                holder.addView(summary)
                holder.addView(TextView(this@RecordingsActivity).apply {
                    val date=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(start))
                    val episode=row.local?.takeIf { it.showFolder.isNotBlank() }?.file?.removeSuffix(".ts")
                    text = (episode?.let { "$it\n" }.orEmpty()) + "$channel  ·  $date" + (if (RecordingSeries.owns(this@RecordingsActivity,row.id)) "  ·  Series" else "") + (if (repeating) "  ·  ${repeatLabel(mode)}" else "") +
                        (if (row.pending() && (before+after)>0) "  ·  ${before}m early / ${after}m late" else "") +
                        (if (state=="Failed") "\n"+(row.local?.detail ?: row.remote?.optString("detail")).orEmpty() else "")
                    setTextColor(0xffc4d0dc.toInt())
                    textSize=14f
                    setPadding(0,px(3),0,0)
                })
                return holder
            }
        }
        list.divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        list.dividerHeight = px(6)
        list.adapter=listAdapter
        list.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (recordingList === list && list.hasFocus()) lastRowId = rows.getOrNull(position)?.id
            }
        }
        list.setOnItemClickListener { _,_,position,_ -> rows.getOrNull(position)?.let { row ->
            lastRowId = row.id
            if(row.local!=null) { if(selectedRecordingIds.isNotEmpty()) toggleSelection(row.local) else showRecordingActions(row.local) }
            else remoteActions(row.remote!!)
        } }
        // Handle a remote hold once, including remotes that send repeating OK events.
        // Never let the matching key-up open the actions dialog or toggle a second time.
        var heldId: String? = null
        val hold = Runnable {
            val id = heldId ?: return@Runnable
            heldId = null
            val position = list.selectedItemPosition
            if (list.hasFocus() && list.hasWindowFocus() && rows.getOrNull(position)?.id == id)
                list.onItemLongClickListener?.onItemLongClick(list, list.selectedView, position, list.getItemIdAtPosition(position))
        }
        list.setOnFocusChangeListener { _, focused ->
            if (!focused) {
                heldId = null
                list.removeCallbacks(hold)
            }
        }
        for (button in listOf(delete, clear)) {
            button.setOnKeyListener { _, key, event ->
                if (key != android.view.KeyEvent.KEYCODE_DPAD_DOWN) return@setOnKeyListener false
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    list.requestFocus()
                    val index = rows.indexOfFirst { it.id == lastRowId }
                    if (index >= 0) list.setSelection(index)
                }
                true
            }
        }
        list.setOnKeyListener { _, key, event ->
            if (key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && selectedRecordingIds.isNotEmpty()) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    lastRowId = rows.getOrNull(list.selectedItemPosition)?.id
                    delete.requestFocus()
                }
                return@setOnKeyListener true
            }
            if (key != android.view.KeyEvent.KEYCODE_DPAD_CENTER && key != android.view.KeyEvent.KEYCODE_ENTER &&
                key != android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) return@setOnKeyListener false
            val pos = list.selectedItemPosition
            when (event.action) {
                android.view.KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    list.removeCallbacks(hold)
                    heldId = rows.getOrNull(pos)?.id
                    list.postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                } else if (event.isLongPress) {
                    list.removeCallbacks(hold)
                    hold.run()
                }
                android.view.KeyEvent.ACTION_UP -> {
                    list.removeCallbacks(hold)
                    val id = heldId
                    heldId = null
                    if (!event.isCanceled && id != null && rows.getOrNull(pos)?.id == id)
                        list.performItemClick(list.selectedView, pos, list.getItemIdAtPosition(pos))
                }
            }
            true
        }
        list.setOnItemLongClickListener { _,_,position,_ ->
            rows.getOrNull(position)?.local?.let { toggleSelection(it) }
                ?: Toast.makeText(this,"Tap a computer recording for play, stop or delete",Toast.LENGTH_SHORT).show()
            true
        }
        remoteStatus=TextView(this).apply { setTextColor(android.graphics.Color.LTGRAY);setPadding(0,2,0,2); maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
            text=if(PcRecorder.connected(this@RecordingsActivity)) "Loading GreenStreem Server..." else "" }
        if (PcRecorder.connected(this)) root.addView(remoteStatus)
        val empty = ScrollView(this)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = AppearanceTheme.panel(this@RecordingsActivity,.25f,16)
            setPadding(px(20),px(15),px(20),px(16))
        }
        empty.addView(card)
        card.addView(TextView(this).apply {
            text = when(tab) {
                Tab.SAVED -> "No saved recordings yet"
                Tab.SCHEDULE -> "Nothing scheduled"
                Tab.ALL -> "No recording activity yet"
            }
            setTypeface(null,android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            textSize = 20f
        })
        card.addView(TextView(this).apply {
            text = (if (destination == null) "Choose where to save, then open the TV guide." else "Open the TV guide.") +
                " Hold OK on a show or press and hold on a touchscreen.\n" +
                "Choose Record for one show or Record series to skip duplicate episodes on that channel." +
                (if (PcRecorder.enabled(this@RecordingsActivity)) "\nKeep your recording server on." else "\nKeep this device awake and connected while recording.")
            setTextColor(0xffe0e6f3.toInt())
            textSize = 15f
            setLineSpacing(px(3).toFloat(),1f)
            setPadding(0,px(6),0,px(10))
        })
        card.addView(chip(if(destination == null) "Open TV guide" else "How recording works") {
            if (destination == null) openGuide() else recordingHelp()
        })
        root.addView(empty,LinearLayout.LayoutParams(-1,0,1f))
        list.emptyView=empty
        root.addView(list,LinearLayout.LayoutParams(-1,0,1f)); setContentView(root)
        recordingList=list
        refreshRows()
        val target = rows.indexOfFirst { it.id == lastRowId }.takeIf { it >= 0 }
            ?: previousSelection.coerceIn(0, rows.lastIndex.coerceAtLeast(0))
        if (list.isInTouchMode) {
            list.setSelectionFromTop(previousPosition.coerceAtMost(rows.lastIndex.coerceAtLeast(0)), previousOffset)
        } else if (rows.isNotEmpty()) {
            list.requestFocus()
            list.setSelectionFromTop(target, if (target == previousSelection) selectedTop else 0)
        } else tabs[tab]?.requestFocus()
    }
    private fun openGuide() {
        setResult(RESULT_OK)
        finish()
    }

    private fun seriesList() {
        val rules=RecordingSeries.rules(this)
        val builder=AlertDialog.Builder(this).setTitle("Series").setNegativeButton("Close",null)
        if(rules.isEmpty()) {
            builder.setMessage("Hold OK on a show in the TV guide and choose Record series. GreenStreem checks the guide for episodes on the same channel and skips known repeats.")
                .setPositiveButton("Open TV guide") { _,_ -> openGuide() }
        } else builder.setNeutralButton("Review repeats") { _,_ -> reviewRepeats() }
            .setItems(rules.map { it.getString("title")+"  ·  "+it.getString("channel") }.toTypedArray()) { _,index ->
            val rule=rules[index]
            AlertDialog.Builder(this).setTitle(SeriesAirings.showTitle(rule.getString("title")))
                .setMessage("Following episodes on "+rule.getString("channel")+". Known repeats are skipped. Stopping the series cancels its upcoming recordings. Saved shows and recordings in progress are kept.")
                .setNegativeButton("Keep series",null).setPositiveButton("Stop series") { _,_ ->
                    lifecycleScope.launch {
                        runCatching { RecordingSeries.stop(this@RecordingsActivity,rule) }
                            .onSuccess { showJobs() }.onFailure { Toast.makeText(this@RecordingsActivity,"Could not stop the series. Check the recorder and try again.",Toast.LENGTH_LONG).show() }
                    }
                }.show()
        }
        builder.show()
    }

    private fun reviewRepeats(confirmed: List<RecordingSeries.Repeat>? = null) {
        lifecycleScope.launch {
            val matches = try {
                RecordingSeries.reviewRepeats(this@RecordingsActivity, confirmed)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Toast.makeText(this@RecordingsActivity, e.message ?: "Check the recorder and try again.", Toast.LENGTH_LONG).show()
                showJobs()
                return@launch
            }
            if (confirmed != null || matches.isEmpty()) {
                val message = if (confirmed == null) "No matching repeats on this recorder."
                    else if (matches.size == 1) "Skipped one repeat" else "Skipped ${matches.size} repeats"
                Toast.makeText(this@RecordingsActivity, message, Toast.LENGTH_LONG).show()
                if (confirmed != null) showJobs()
                return@launch
            }
            val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            val details = matches.groupBy { it.keep }.values.joinToString("\n\n") { group ->
                val first = group.first()
                "${first.title}  ·  ${first.channel}\nKeep  ${date.format(Date(first.keepStart))}\n" +
                    group.joinToString("\n") { "Skip    ${date.format(Date(it.start))}" }
            }
            AlertDialog.Builder(this@RecordingsActivity)
                .setTitle(if (matches.size == 1) "Skip one repeat?" else "Skip ${matches.size} repeats?")
                .setMessage("Keep the first airing of each episode. Saved files and series rules will stay in place.\n\n$details")
                .setNegativeButton("Keep all", null)
                .setPositiveButton("Skip repeats") { _,_ -> reviewRepeats(matches) }
                .show().getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
        }
    }

    private fun recordingHelp() {
        AlertDialog.Builder(this).setTitle("How recording works")
            .setMessage("Saved shows are ready to watch. Scheduled shows are waiting to start or recording now. All activity includes cancelled and failed recordings.\n\nHold OK on a show in the guide and choose Record. Record series follows the title on that channel. Repeat uses the same channel and time even when the show changes.\n\nDevice, USB and network recordings need this device awake. To record while it is off, pair an always-on computer under Advanced.")
            .setPositiveButton("Got it",null).show()
    }

    private fun advancedOptions() {
        AlertDialog.Builder(this).setTitle("Advanced")
            .setItems(arrayOf("Record with a computer", "Shared recordings", "Refresh now", "How recording works")) { _, i ->
                when(i) {
                    0 -> startActivity(Intent(this,PcRecorderActivity::class.java))
                    1 -> startActivity(Intent(this,SharedRecordingsActivity::class.java))
                    2 -> lifecycleScope.launch { refreshRemote() }
                    else -> recordingHelp()
                }
            }.show()
    }

    private fun chooseRecordingStorage() {
        if (PcRecorder.enabled(this)) {
            startActivity(Intent(this,PcRecorderActivity::class.java))
            return
        }
        val prefs=getSharedPreferences(DownloadPrefs.PREFS_NAME,0)
        val tree=prefs.getString("recording_tree_uri", "").orEmpty()
        val choices = linkedMapOf<String, () -> Unit>()
        choices["Record to NAS"] = { RecordingSetup(this,::showJobs).start(false) }
        choices["Record to USB"] = { RecordingSetup(this,::showJobs).start(true) }
        choices["Device storage or removable drive"] = { chooseBuiltInStorage() }
        val network = RecordingLocalFolders.network(this)
        if (!network.getString(DownloadPrefs.KEY_SMB_SERVER,null).isNullOrBlank() &&
            !network.getString(DownloadPrefs.KEY_SMB_SHARE,null).isNullOrBlank()) {
            choices["Use my saved network folder"] = {
                prefs.edit().remove("recording_tree_uri").apply()
                showJobs()
            }
        }
        if (RecordingLocalFolders.profile(this).isNotBlank() && !prefs.getString(DownloadPrefs.KEY_SMB_SHARE,null).isNullOrBlank()) {
            choices["Use original downloads folder"] = {
                prefs.edit().remove("recording_tree_uri").remove("recording_nas").apply()
                showJobs()
            }
        }
        choices["Browse other folders"] = {
            runCatching {
                folderPicker.launch(tree.takeIf { it.isNotBlank() && !RecordingLocalFolders.direct(it) }?.let(Uri::parse))
            }.onFailure { chooseBuiltInStorage() }
        }
        contentResolver.persistedUriPermissions.filter { it.isReadPermission && it.isWritePermission }.forEach { entry ->
            val name = runCatching { android.provider.DocumentsContract.getTreeDocumentId(entry.uri) }.getOrNull()
            if (name != null) choices["Use saved folder · $name"] = {
                prefs.edit().putString("recording_tree_uri",entry.uri.toString()).apply()
                showJobs()
            }
        }
        AlertDialog.Builder(this).setTitle("Where should recordings go?")
            .setItems(choices.keys.toTypedArray()) { _, index -> choices.values.elementAt(index)() }
            .setNegativeButton("Cancel",null).show()
    }

    private fun recordingLabel(title: String, start: Long): String =
        "$title\n" + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(java.util.Date(start))

    private fun remoteActions(job: org.json.JSONObject) {
        val active = job.getString("state") in listOf("Scheduled", "Recording")
        val repeating = job.optInt("weekly") == 1 || job.optString("repeat_mode","once") != "once"
        val actions = mutableListOf<String>()
        if (job.optString("state") == "Scheduled") actions.add("Edit schedule")
        if (job.optLong("bytes") > 0 && !active) actions.add("Play recording")
        if (!active) actions.add("Delete recording")
        if (active) actions.add("Stop / cancel recording")
        else if (repeating) actions.add("Cancel repeat schedule")
        actions.add("Recording details")
        AlertDialog.Builder(this).setTitle(job.getString("title"))
            .setItems(actions.toTypedArray()) { _, index ->
                when (actions[index]) {
                    "Recording details" -> AlertDialog.Builder(this).setTitle(job.getString("title"))
                        .setMessage("${job.optString("state")} · ${job.optLong("bytes")} bytes\n${job.optString("detail").ifBlank { "No recording errors reported" }}")
                        .setPositiveButton("OK", null).show()
                    "Play recording" -> playRemote(job)
                    "Edit schedule" -> editRemoteSchedule(job)
                    "Delete recording" -> confirmRemoteAction(job, delete = true)
                    "Cancel repeat schedule" -> confirmCancelSchedule(Row(remote = job))
                    "Stop / cancel recording" -> confirmRemoteAction(job, delete = false)
                }
            }.show()
    }

    private fun confirmRemoteAction(job: org.json.JSONObject, delete: Boolean) {
        val label = recordingLabel(job.getString("title"), job.getLong("start"))
        val id = job.getString("id")
        val server = PcRecorder.address(this)
        AlertDialog.Builder(this)
            .setTitle(if (delete) "Delete recording?" else "Stop / cancel recording?")
            .setMessage(if (delete) "Permanently delete $label from GreenStreem Server?\n\nFuture recordings will stay scheduled. This cannot be undone."
                else "Stop $label and cancel future repeats for this schedule? Saved video will be kept.")
            .setNegativeButton("Keep", null)
            .setPositiveButton(if (delete) "Delete" else "Confirm") { _, _ ->
                lifecycleScope.launch {
                    runCatching {
                        check(server == PcRecorder.address(this@RecordingsActivity)) { "Recorder changed. Reopen Recordings." }
                        if (delete) {
                            PcRecorder.delete(this@RecordingsActivity, id, job.optInt("weekly") == 1 ||
                                job.optString("repeat_mode", "once") != "once")
                            RecordingSeries.rememberDeletion(this@RecordingsActivity, id, job.getString("title"), job.getString("state"))
                            remoteJobs = remoteJobs.filterNot { it.optString("id") == id }
                            Toast.makeText(this@RecordingsActivity, "Recording deleted", Toast.LENGTH_SHORT).show()
                        } else PcRecorder.cancel(this@RecordingsActivity, id)
                    }.onSuccess { refreshRemote() }
                        .onFailure { Toast.makeText(this@RecordingsActivity, it.message, Toast.LENGTH_LONG).show() }
                }
            }.show().getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
    }
    private fun playRemote(job: org.json.JSONObject) {
        val view=PlayerView(this)
        val http=androidx.media3.datasource.DefaultHttpDataSource.Factory().setDefaultRequestProperties(mapOf("Authorization" to "Bearer ${PcRecorder.token(this)}"))
        player=ExoPlayer.Builder(this).build().also {
            view.player=it
            it.setSeekBackIncrementMs(10_000);it.setSeekForwardIncrementMs(30_000)
            it.addListener(object: androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { Toast.makeText(this@RecordingsActivity,"Cannot replay: check GreenStreem Server and its drive",Toast.LENGTH_LONG).show() }
            })
            it.setSeekBackIncrementMs(10_000);it.setSeekForwardIncrementMs(30_000)
            it.setMediaSource(recordingSourceFactory(http).createMediaSource(MediaItem.fromUri("${PcRecorder.address(this)}/v1/jobs/${job.getString("id")}/content")))
            it.prepare();it.play()
        }
        val media=CastSupport.Media("",job.optString("title","Recording"),relay=CastSupport.Relay("recording.ts",job.optLong("bytes"),remoteUrl="${PcRecorder.address(this)}/v1/jobs/${job.getString("id")}/content",headers=mapOf("Authorization" to "Bearer ${PcRecorder.token(this)}")))
        setContentView(casting.wrapPlayer(view,{ media.copy(position=CastSupport.position(player),
            durationMs=CastSupport.duration(player)) }) { player?.pause() });ScreenBack.install(this)
    }
    internal fun chooseBuiltInStorage() {
        lifecycleScope.launch {
            val targets=withContext(Dispatchers.IO) { RecordingLocalFolders.available(this@RecordingsActivity) }
            if(isFinishing)return@launch
            val root=LinearLayout(this@RecordingsActivity).apply { orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16) }
            root.addView(TextView(this@RecordingsActivity).apply {
                text="Choose where to save recordings. GreenStreem uses its own folder on that drive. Removing the app may remove these files."+
                    if(targets.none { it.removable }) "\nUSB storage appears here when the device makes it available." else ""
                setTextColor(android.graphics.Color.LTGRAY);textSize=16f;setPadding(0,0,0,2)
            })
            val dialog=AlertDialog.Builder(this@RecordingsActivity).setTitle("Choose recording storage").setView(root).setNegativeButton("Cancel",null).create()
            targets.forEach { target ->
                root.addView(Button(this@RecordingsActivity).apply {
                    text=target.label;isAllCaps=false;setTextColor(android.graphics.Color.WHITE);backgroundTintList=null
                    background=AppearanceTheme.buttonBackground(this@RecordingsActivity)
                    setOnClickListener {
                        isEnabled=false
                        lifecycleScope.launch {
                            val result=withContext(Dispatchers.IO) { runCatching { RecordingLocalFolders.prepare(this@RecordingsActivity,target) } }
                            if(isFinishing)return@launch
                            result.onSuccess { uri ->
                                getSharedPreferences(DownloadPrefs.PREFS_NAME,0).edit().putString("recording_tree_uri",uri).apply()
                                dialog.dismiss();showJobs()
                            }.onFailure { Toast.makeText(this@RecordingsActivity,it.message ?: "Storage is unavailable",Toast.LENGTH_LONG).show();isEnabled=true }
                        }
                    }
                },LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=(12*resources.displayMetrics.density).toInt() })
            }
            dialog.show()
        }
    }
    private fun showRecordingActions(job: RecordingSchedule.Job) {
        val actions=mutableListOf<String>()
        if(job.state=="Scheduled") actions.add("Edit schedule")
        if(job.bytes>0) actions.add("Play recording")
        if(canDelete(job)) actions.add("Delete recording")
        if(!canDelete(job)) actions.add("Cancel recording")
        else if(job.repeating()) actions.add("Cancel repeat schedule")
        actions.add("Details")
        AlertDialog.Builder(this).setTitle(job.title).setItems(actions.toTypedArray()) { _,index ->
            when(actions[index]) {
                "Play recording" -> play(job)
                "Edit schedule" -> editLocalSchedule(job)
                "Cancel recording", "Cancel repeat schedule" -> confirmCancelSchedule(Row(local=job))
                "Delete recording" -> confirmDelete(listOf(job))
                else -> {
                    val location = if (job.treeUri.isBlank()) RecordingLocalPaths.nasLabel(job.server,job.share,job.folder)
                        else RecordingLocalFolders.treeLabel(this,job.treeUri)
                    val file = if (job.treeUri.isNotBlank()) job.outputUri.ifBlank { job.file } else job.file
                    AlertDialog.Builder(this).setTitle("Recording details")
                        .setMessage("$location\n$file\n\n${job.state}  ·  ${android.text.format.Formatter.formatFileSize(this,job.bytes)}\n${job.detail}")
                        .setPositiveButton("OK",null).show()
                }
            }
        }.show()
    }

    private val paddingChoices=listOf(0,1,2,3,5,10,15,30)
    private val repeatChoices=listOf("One time","Every week","Weekdays (Mon–Fri)","Every day")
    private val repeatValues=listOf("once","weekly","weekdays","daily")
    private fun repeatLabel(mode:String)=when(mode) { "weekly"->"Every week";"weekdays"->"Weekdays (Mon–Fri)";"daily"->"Every day";else->"One time" }
    private fun confirmCancelSchedule(row: Row) {
        val title=row.local?.title ?: row.remote!!.optString("title","Recording")
        val active = (row.local?.state ?: row.remote?.optString("state")) == "Recording"
        AlertDialog.Builder(this).setTitle(if (active) "Stop recording?" else "Cancel this schedule?")
            .setMessage(if (active) "Stop recording $title now and cancel any repeats?" else "$title will not record at the next scheduled time. Saved recordings are kept.")
            .setNegativeButton(if (active) "Keep recording" else "Keep schedule",null).setPositiveButton(if (active) "Stop recording" else "Cancel schedule") { _,_ ->
                lifecycleScope.launch { runCatching {
                    if(row.local!=null) RecordingSchedule.cancel(this@RecordingsActivity,row.local)
                    else PcRecorder.cancel(this@RecordingsActivity,row.remote!!.getString("id"))
                }.onSuccess { if(row.local!=null) showJobs() else refreshRemote() }.onFailure { Toast.makeText(this@RecordingsActivity,it.message,Toast.LENGTH_LONG).show() } }
            }.show().getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
    }
    private fun scheduleEditor(title: String,mode: String,beforeValue: Int,afterValue: Int,onSave:(String,Int,Int)->Unit) {
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(24,8,24,8) }
        fun spinner(label:String,values:List<String>,selected:Int):Spinner {
            root.addView(TextView(this).apply { text=label;setPadding(0,12,0,4) })
            return Spinner(this).also { it.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,values);it.setSelection(selected.coerceIn(values.indices));root.addView(it) }
        }
        val repeat=spinner("Repeat",repeatChoices,repeatValues.indexOf(mode).coerceAtLeast(0))
        val before=spinner("Start early",paddingChoices.map { "$it minutes" },paddingChoices.indexOf(beforeValue).coerceAtLeast(0))
        val after=spinner("Finish late",paddingChoices.map { "$it minutes" },paddingChoices.indexOf(afterValue).coerceAtLeast(0))
        AlertDialog.Builder(this).setTitle("Edit schedule").setMessage(title).setView(root).setNegativeButton("Keep",null)
            .setPositiveButton("Save changes") { _,_ -> onSave(repeatValues[repeat.selectedItemPosition],paddingChoices[before.selectedItemPosition],paddingChoices[after.selectedItemPosition]) }.show()
    }
    private fun editLocalSchedule(job: RecordingSchedule.Job) = scheduleEditor(job.title,job.repeatMode,job.padBefore,job.padAfter) { mode,before,after ->
        runCatching { RecordingSchedule.edit(this,job,mode,before,after) }.onSuccess { showJobs();Toast.makeText(this,"Schedule updated",Toast.LENGTH_SHORT).show() }.onFailure { Toast.makeText(this,it.message,Toast.LENGTH_LONG).show() }
    }
    private fun editRemoteSchedule(job: org.json.JSONObject) = scheduleEditor(job.optString("title","Recording"),job.optString("repeat_mode",if(job.optInt("weekly")==1) "weekly" else "once"),job.optInt("pad_before"),job.optInt("pad_after")) { mode,before,after ->
        lifecycleScope.launch { runCatching { PcRecorder.edit(this@RecordingsActivity,job.getString("id"),mode,before,after) }.onSuccess { refreshRemote();Toast.makeText(this@RecordingsActivity,"Schedule updated",Toast.LENGTH_SHORT).show() }.onFailure { Toast.makeText(this@RecordingsActivity,it.message,Toast.LENGTH_LONG).show() } }
    }
    private fun confirmDelete(jobs: List<RecordingSchedule.Job>) {
        if(jobs.isEmpty()) return
        val label=if(jobs.size==1) recordingLabel(jobs.single().title, jobs.single().start) else "${jobs.size} selected recordings"
        AlertDialog.Builder(this).setTitle(if(jobs.size==1) "Delete recording?" else "Delete ${jobs.size} recordings?")
            .setMessage("Permanently delete $label?\n\nFuture recordings will stay scheduled. This cannot be undone.")
            .setNegativeButton("Keep",null)
            .setPositiveButton("Delete") { _, _ ->
                val progress=AlertDialog.Builder(this).setMessage("Deleting ${jobs.size} recording(s)...").setCancelable(false).create()
                progress.show()
                lifecycleScope.launch {
                    val results=withContext(Dispatchers.IO) {
                        jobs.map { job -> job.id to runCatching { RecordingSchedule.delete(this@RecordingsActivity,job.id) }.isSuccess }
                    }
                    selectedRecordingIds.removeAll(results.filter { it.second }.map { it.first }.toSet())
                    if(!isFinishing) {
                        progress.dismiss()
                        showJobs()
                        if (rows.isNotEmpty() && recordingList?.isInTouchMode == false) recordingList?.requestFocus()
                        val deleted=results.count { it.second }
                        if(deleted==jobs.size) Toast.makeText(this@RecordingsActivity,"Deleted $deleted recording(s)",Toast.LENGTH_SHORT).show()
                        else AlertDialog.Builder(this@RecordingsActivity).setTitle("Some recordings could not be deleted")
                            .setMessage("Deleted $deleted of ${jobs.size}. Check that the remaining recordings' storage is connected and writable. They remain in your list so you can try again.")
                            .setPositiveButton("OK",null).show()
                    }
                }
            }.show().getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
    }

    private fun play(job: RecordingSchedule.Job) {
        val view=PlayerView(this)
        val factory=if(job.outputUri.isNotBlank()) androidx.media3.datasource.DefaultDataSource.Factory(this) else androidx.media3.datasource.DataSource.Factory {
            object : BaseDataSource(false) {
                var file: SmbRandomAccessFile?=null
                var remaining=0L
                override fun getUri()=Uri.parse("smb://${job.server}/${job.share}/${job.file}")
                override fun open(spec: DataSpec): Long {
                    transferInitializing(spec)
                    file=SmbBrowser.openRandomAccess(this@RecordingsActivity,job)
                    file!!.seek(spec.position)
                    remaining=if(spec.length>=0) minOf(spec.length,file!!.length()-spec.position) else file!!.length()-spec.position
                    transferStarted(spec); return remaining
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if(length==0) return 0
                    if(remaining<=0) return -1
                    val n=file!!.read(buffer,offset,minOf(length.toLong(),remaining).toInt())
                    if(n>0) { remaining-=n; bytesTransferred(n) }; return n
                }
                override fun close() { file?.close(); file=null; transferEnded() }
            }
        }
        player=ExoPlayer.Builder(this).build().also {
            view.player=it
            it.setSeekBackIncrementMs(10_000);it.setSeekForwardIncrementMs(30_000)
            it.addListener(object: androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { Toast.makeText(this@RecordingsActivity,"Cannot replay: check recording storage",Toast.LENGTH_LONG).show() }
            })
            it.setMediaSource(recordingSourceFactory(factory).createMediaSource(MediaItem.fromUri(if(job.outputUri.isNotBlank()) job.outputUri else "smb://recording/${job.id}.ts")))
            it.prepare(); it.play()
        }
        setContentView(casting.wrapPlayer(view,{ CastSupport.recording(applicationContext,job).copy(position=CastSupport.position(player)) }) { player?.pause() });ScreenBack.install(this)
    }
    override fun onStop() { player?.release(); player=null; super.onStop() }
}
