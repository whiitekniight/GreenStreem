package com.example.greenstreem

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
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
    private var recordingList: ListView?=null
    private data class Row(val local: RecordingSchedule.Job?=null,val remote: org.json.JSONObject?=null) {
        val id: String get()=local?.id ?: "pc:"+remote!!.getString("id")
    }
    private var rows=emptyList<Row>()
    private var remoteJobs=emptyList<org.json.JSONObject>()
    private var listAdapter: android.widget.BaseAdapter?=null
    private var refreshJob: kotlinx.coroutines.Job?=null
    private var remoteStatus: TextView?=null
    private var scheduleOnly=false
    private fun refreshRows() {
        val list=recordingList ?: return
        val oldPosition=list.firstVisiblePosition
        val oldId=rows.getOrNull(oldPosition)?.id
        val offset=list.getChildAt(0)?.top ?: 0
        val focusedId=rows.getOrNull(list.selectedItemPosition)?.id
        rows=(RecordingSchedule.jobs(this).map { Row(local=it) }+remoteJobs.map { Row(remote=it) })
            .filter { !scheduleOnly || if(it.local!=null) it.local.state in listOf("Scheduled","Recording") && it.local.state!="Cancelled" else it.remote!!.let { j -> j.optString("state") in listOf("Scheduled","Recording") } }
            .sortedByDescending { it.local?.start ?: it.remote!!.getLong("start") }
        listAdapter?.notifyDataSetChanged()
        if(focusedId!=null && list.hasFocus()) list.setSelection(rows.indexOfFirst { it.id==focusedId }.coerceAtLeast(0))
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
    private fun canDelete(job: RecordingSchedule.Job) = !job.weekly && job.state !in listOf("Scheduled","Recording") && !RecordingService.isRecording(job.id)
    private fun toggleSelection(job: RecordingSchedule.Job) {
        if(!canDelete(job)) { Toast.makeText(this,"Cancel this recording and wait for it to stop before deleting",Toast.LENGTH_LONG).show(); return }
        if(!selectedRecordingIds.add(job.id)) selectedRecordingIds.remove(job.id)
        showJobs()
    }
    override fun onCreate(state: Bundle?) { super.onCreate(state)
        if(!ProFeatureGate.require(this,"Scheduled recordings are available in GreenStreem Pro.")) return
        if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),802)
        onBackPressedDispatcher.addCallback(this, object: androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if(player!=null) { player?.release(); player=null; showJobs() }
                else if(selectedRecordingIds.isNotEmpty()) { selectedRecordingIds.clear(); showJobs() }
                else if(scheduleOnly) { scheduleOnly=false;showJobs() }
                else finish()
            }
        })
        showJobs() }
    override fun onResume() {
        super.onResume(); if(player==null) showJobs()
        refreshJob?.cancel()
        refreshJob=lifecycleScope.launch { while(true) {
            if(player==null && selectedRecordingIds.isEmpty()) refreshRemote()
            kotlinx.coroutines.delay(5000)
        } }
    }
    override fun onPause() { refreshJob?.cancel();super.onPause() }
    private fun showJobs() {
        val previousPosition=recordingList?.firstVisiblePosition ?: 0
        val previousOffset=recordingList?.getChildAt(0)?.top ?: 0
        val jobs=RecordingSchedule.jobs(this).sortedByDescending { it.start }
        selectedRecordingIds.retainAll(jobs.filter { canDelete(it) }.map { it.id }.toSet())
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(16,4,16,4); setBackgroundColor(0xff101820.toInt()) }
        val heading=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER_VERTICAL }
        heading.addView(ScreenBack.button(this).apply { tag="screen_back" })
        heading.addView(TextView(this).apply { setPadding((12*resources.displayMetrics.density).toInt(),0,0,0);text=if(scheduleOnly) "Scheduled recordings" else if(selectedRecordingIds.isEmpty()) "Recordings" else "Recordings (${selectedRecordingIds.size} selected)"; textSize=20f; setTextColor(android.graphics.Color.WHITE) },LinearLayout.LayoutParams(0,-2,1f))
        root.addView(heading)
        val prefs=getSharedPreferences(DownloadPrefs.PREFS_NAME,0)
        val tree=prefs.getString("recording_tree_uri", "").orEmpty()
        root.addView(TextView(this).apply {
            text=if(PcRecorder.enabled(this@RecordingsActivity)) "Schedules save on GreenStreem Server" else if(tree.isBlank()) "Saving to: Network folder" else if(RecordingLocalFolders.direct(tree)) "Saving to: ${RecordingLocalFolders.label(this@RecordingsActivity,tree)}" else "Saving to: Local / USB folder"
            setTextColor(android.graphics.Color.LTGRAY); textSize=16f; setPadding(0,2,0,2); maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
        })
        if(!PcRecorder.enabled(this) && !RecordingSchedule.alarmAllowed(this)) root.addView(TextView(this).apply {
            text="Scheduling needs permission for device recording - tap to enable Alarms & reminders. PC recordings do not need this permission."
            textSize=15f; setTextColor(android.graphics.Color.WHITE); setPadding(16,12,16,12)
            background=AppearanceTheme.buttonBackground(this@RecordingsActivity)
            isFocusable=true; isClickable=true
            setOnClickListener {
                runCatching { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
                    .onFailure { Toast.makeText(this@RecordingsActivity,"Enable Alarms & reminders in Android Settings",Toast.LENGTH_LONG).show() }
            }
        })
        val upcomingCount=(jobs.count { it.state in listOf("Scheduled","Recording") }+remoteJobs.count { it.optString("state") in listOf("Scheduled","Recording") })
        if(selectedRecordingIds.isEmpty()) root.addView(Button(this).apply {
            text=if(scheduleOnly) "All recordings" else "Manage scheduled recordings ($upcomingCount)";isAllCaps=false;textSize=16f;setTextColor(android.graphics.Color.WHITE);backgroundTintList=null
            background=AppearanceTheme.buttonBackground(this@RecordingsActivity);setOnClickListener { scheduleOnly=!scheduleOnly;showJobs() }
        },LinearLayout.LayoutParams(-1,android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin=4;bottomMargin=4 })
        val toolbar=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setPadding(0,0,0,2) }
        fun button(label: String, action: ()->Unit) {
            toolbar.addView(Button(this).apply {
                text=label; isAllCaps=false; textSize=16f; setTextColor(android.graphics.Color.WHITE)
                backgroundTintList=null; background=AppearanceTheme.buttonBackground(this@RecordingsActivity)
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0,android.view.ViewGroup.LayoutParams.WRAP_CONTENT,1f).apply { rightMargin=(12*resources.displayMetrics.density).toInt() })
        }
        if(selectedRecordingIds.isNotEmpty()) {
            button("Delete selected (${selectedRecordingIds.size})") { confirmDelete(jobs.filter { it.id in selectedRecordingIds }) }
            button("Cancel selection") { selectedRecordingIds.clear(); showJobs() }
        } else {
        button("Options") {
            val options=arrayOf("Recording storage","Shared recordings","GreenStreem Client","Help")
            AlertDialog.Builder(this).setTitle("Recording options").setItems(options) { _, index ->
                when(index) {
                    0 -> chooseRecordingStorage()
                    1 -> startActivity(Intent(this,SharedRecordingsActivity::class.java))
                    2 -> startActivity(Intent(this,PcRecorderActivity::class.java))
                    else -> AlertDialog.Builder(this).setTitle("Recording help").setMessage("Hold a program in the guide to record now or schedule it. Choose Recording storage for local, USB or network folders. A paired computer can record while this device is off; keep the computer running. Tap a saved recording to play or manage it, or hold device recordings to select several for deletion.").setPositiveButton("OK",null).show()
                }
            }.show()
        }
        button("Refresh") { lifecycleScope.launch { refreshRemote() };showJobs() }
        }
        root.addView(toolbar)
        val list=ListView(this)
        listAdapter=object: android.widget.BaseAdapter() {
            override fun getCount()=rows.size
            override fun getItem(position:Int)=rows[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getView(position:Int,convertView:android.view.View?,parent:android.view.ViewGroup):android.view.View {
                val row=rows[position]
                val itemTitle=row.local?.title ?: row.remote!!.optString("title","Recording")
                val channel=row.local?.channel ?: row.remote!!.optString("channel","")
                val start=row.local?.start ?: row.remote!!.optLong("start")
                val state=row.local?.state ?: row.remote!!.optString("state")
                val repeating=row.local?.let { it.repeating() } ?: (row.remote!!.optString("repeat_mode",if(row.remote!!.optInt("weekly")==1) "weekly" else "once")!="once")
                val mode=row.local?.repeatMode ?: row.remote!!.optString("repeat_mode","weekly")
                val before=row.local?.padBefore ?: row.remote!!.optInt("pad_before")
                val after=row.local?.padAfter ?: row.remote!!.optInt("pad_after")
                val holder=LinearLayout(this@RecordingsActivity).apply { orientation=LinearLayout.VERTICAL;setPadding(16,12,16,12);background=android.graphics.drawable.GradientDrawable().apply { setColor(0xff202b35.toInt());cornerRadius=12*resources.displayMetrics.density } }
                holder.addView(TextView(this@RecordingsActivity).apply { text=itemTitle;setTextColor(android.graphics.Color.WHITE);textSize=18f;setTypeface(null,android.graphics.Typeface.BOLD) })
                holder.addView(TextView(this@RecordingsActivity).apply {
                    val date=DateFormat.getDateTimeInstance(DateFormat.FULL,DateFormat.SHORT).format(Date(start))
                    text="$channel · $date\n${if(repeating) repeatLabel(mode) else "One time"} · ${before}m early · ${after}m late\n$state · ${if(row.local!=null) "This device" else "GreenStreem Server"}"
                    setTextColor(0xffc4d0dc.toInt());textSize=15f;setPadding(0,4,0,8)
                })
                if(scheduleOnly) {
                    val controls=LinearLayout(this@RecordingsActivity).apply { orientation=LinearLayout.HORIZONTAL }
                    fun control(label:String,action:()->Unit) { controls.addView(Button(this@RecordingsActivity).apply { text=label;isAllCaps=false;setTextColor(android.graphics.Color.WHITE);backgroundTintList=null;background=AppearanceTheme.buttonBackground(this@RecordingsActivity);setOnClickListener { action() } },LinearLayout.LayoutParams(0,-2,1f).apply { if(label=="Edit") rightMargin=(10*resources.displayMetrics.density).toInt() }) }
                    control("Edit") { if(row.local!=null) editLocalSchedule(row.local) else editRemoteSchedule(row.remote!!) }
                    control("Cancel") { confirmCancelSchedule(row) }
                } else {
                    holder.addView(TextView(this@RecordingsActivity).apply { text=row.local?.detail ?: row.remote!!.optString("detail");setTextColor(android.graphics.Color.LTGRAY);textSize=14f })
                }
                return holder
            }
        }
        list.adapter=listAdapter
        list.setOnItemClickListener { _,_,position,_ -> rows.getOrNull(position)?.let { row ->
            if(row.local!=null) { if(selectedRecordingIds.isNotEmpty()) toggleSelection(row.local) else showRecordingActions(row.local) }
            else remoteActions(row.remote!!)
        } }
        list.setOnItemLongClickListener { _,_,position,_ ->
            rows.getOrNull(position)?.local?.let { toggleSelection(it) }
                ?: Toast.makeText(this,"Tap a computer recording for play, stop or delete",Toast.LENGTH_SHORT).show()
            true
        }
        remoteStatus=TextView(this).apply { setTextColor(android.graphics.Color.LTGRAY);setPadding(0,2,0,2); maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
            text=if(PcRecorder.connected(this@RecordingsActivity)) "Loading GreenStreem Server..." else "" }
        root.addView(remoteStatus)
        val empty=TextView(this).apply {
            text=if(scheduleOnly) "No upcoming recordings. Schedule a program from the TV guide to see it here." else "No recordings yet. Hold a program in the TV guide, then choose Schedule recording."
            setTextColor(android.graphics.Color.LTGRAY); textSize=17f; setPadding(8,24,8,24)
        }
        root.addView(empty)
        list.emptyView=empty
        root.addView(list,LinearLayout.LayoutParams(-1,0,1f)); setContentView(root)
        recordingList=list
        refreshRows()
        lifecycleScope.launch { refreshRemote() }
        list.setSelectionFromTop(previousPosition.coerceAtMost((rows.size-1).coerceAtLeast(0)),previousOffset)
    }
    private fun chooseRecordingStorage() {
        val prefs=getSharedPreferences(DownloadPrefs.PREFS_NAME,0)
        val tree=prefs.getString("recording_tree_uri", "").orEmpty()
            val options=mutableListOf("Choose local / USB folder", "Use network folder", "Network folder settings")
            val previousFolders=contentResolver.persistedUriPermissions.filter { it.isReadPermission && it.isWritePermission }.map { it.uri }
            val savedFolders=previousFolders.map { uri -> "Use saved folder: " + runCatching {
                val documentId=android.provider.DocumentsContract.getTreeDocumentId(uri)
                val location=if(documentId.startsWith("primary:")) "Local" else "USB"
                "$location / ${documentId.substringAfter(':').ifBlank { "Drive folder" }}"
            }.getOrDefault("Local / USB folder") }
            options.addAll(savedFolders)
            if(!RecordingSchedule.alarmAllowed(this)) options.add("Allow scheduled recording alarms")
            AlertDialog.Builder(this).setTitle("Recording storage").setItems(options.toTypedArray()) { _, index ->
                when(options[index]) {
                    "Choose local / USB folder" -> runCatching {
                        folderPicker.launch(tree.takeIf { it.isNotBlank() && !RecordingLocalFolders.direct(it) }?.let(Uri::parse))
                    }.onFailure { chooseBuiltInStorage() }
                    "Use network folder" -> { prefs.edit().remove("recording_tree_uri").apply(); showJobs() }
                    "Network folder settings" -> startActivity(Intent(this,DownloadSettingsActivity::class.java))
                    "Allow scheduled recording alarms" -> startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))
                    else -> { prefs.edit().putString("recording_tree_uri",previousFolders[index-3].toString()).apply(); showJobs() }
                }
            }.show()
        }
    private fun remoteActions(job: org.json.JSONObject) {
        val active=job.getString("state") in listOf("Scheduled","Recording")
        val actions=mutableListOf<String>()
        if(job.optString("state")=="Scheduled") actions.add("Edit schedule")
        if(job.optLong("bytes")>0 && !active) actions.add("Play recording")
        if(active || job.optInt("weekly")==1) actions.add("Stop / cancel recording")
        if(!active && job.optInt("weekly")!=1) actions.add("Delete recording")
        actions.add("Recording details")
        AlertDialog.Builder(this).setTitle(job.getString("title"))
            .setItems(actions.toTypedArray()) { _,index ->
                if(actions[index]=="Recording details") AlertDialog.Builder(this).setTitle(job.getString("title"))
                    .setMessage("${job.optString("state")} · ${job.optLong("bytes")} bytes\n${job.optString("detail").ifBlank { "No recording errors reported" }}")
                    .setPositiveButton("OK",null).show()
                else if(actions[index]=="Play recording") playRemote(job)
                else if(actions[index]=="Edit schedule") editRemoteSchedule(job)
                else AlertDialog.Builder(this).setTitle(actions[index]+"?")
                    .setMessage(if(actions[index].startsWith("Stop")) "Stops this recording and future weekly repeats. Saved video is kept." else "Permanently deletes this file from GreenStreem Server storage.")
                    .setNegativeButton("Keep",null).setPositiveButton("Confirm") { _,_ -> lifecycleScope.launch {
                        runCatching { if(actions[index].startsWith("Stop")) PcRecorder.cancel(this@RecordingsActivity,job.getString("id")) else PcRecorder.delete(this@RecordingsActivity,job.getString("id")) }
                            .onSuccess { refreshRemote() }.onFailure { Toast.makeText(this@RecordingsActivity,it.message,Toast.LENGTH_LONG).show() }
                    } }.show()
            }.show()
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
        setContentView(casting.wrapPlayer(view,{ media.copy(position=CastSupport.position(player)) }) { player?.pause() });ScreenBack.install(this)
    }
    private fun chooseBuiltInStorage() {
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
        if(job.repeating() || job.state in listOf("Scheduled","Recording") || RecordingService.isRecording(job.id)) actions.add("Cancel recording")
        else actions.add("Delete recording")
        actions.add("Details")
        AlertDialog.Builder(this).setTitle(job.title).setItems(actions.toTypedArray()) { _,index ->
            when(actions[index]) {
                "Play recording" -> play(job)
                "Edit schedule" -> editLocalSchedule(job)
                "Cancel recording" -> { RecordingSchedule.cancel(this,job); showJobs() }
                "Delete recording" -> confirmDelete(listOf(job))
                else -> AlertDialog.Builder(this).setMessage("${job.state}\n${job.bytes} bytes\n${if(job.treeUri.isNotBlank()) job.outputUri else "${job.server}/${job.share}/${job.folder}/${job.file}"}\n${job.detail}").setPositiveButton("OK",null).show()
            }
        }.show()
    }

    private val paddingChoices=listOf(0,1,2,3,5,10,15,30)
    private val repeatChoices=listOf("One time","Every week","Weekdays (Mon–Fri)","Every day")
    private val repeatValues=listOf("once","weekly","weekdays","daily")
    private fun repeatLabel(mode:String)=when(mode) { "weekly"->"Every week";"weekdays"->"Weekdays (Mon–Fri)";"daily"->"Every day";else->"One time" }
    private fun confirmCancelSchedule(row: Row) {
        val title=row.local?.title ?: row.remote!!.optString("title","Recording")
        AlertDialog.Builder(this).setTitle("Cancel this schedule?").setMessage("$title will not record at the next scheduled time. Saved recordings are kept.")
            .setNegativeButton("Keep schedule",null).setPositiveButton("Cancel schedule") { _,_ ->
                lifecycleScope.launch { runCatching {
                    if(row.local!=null) RecordingSchedule.cancel(this@RecordingsActivity,row.local)
                    else PcRecorder.cancel(this@RecordingsActivity,row.remote!!.getString("id"))
                }.onSuccess { if(row.local!=null) showJobs() else refreshRemote() }.onFailure { Toast.makeText(this@RecordingsActivity,it.message,Toast.LENGTH_LONG).show() } }
            }.show()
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
        val label=if(jobs.size==1) jobs.single().title else "${jobs.size} selected recordings"
        AlertDialog.Builder(this).setTitle(if(jobs.size==1) "Delete recording?" else "Delete ${jobs.size} recordings?")
            .setMessage("Delete $label from their saved storage and remove them from Recordings? This cannot be undone.")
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
                        val deleted=results.count { it.second }
                        if(deleted==jobs.size) Toast.makeText(this@RecordingsActivity,"Deleted $deleted recording(s)",Toast.LENGTH_SHORT).show()
                        else AlertDialog.Builder(this@RecordingsActivity).setTitle("Some recordings could not be deleted")
                            .setMessage("Deleted $deleted of ${jobs.size}. Check that the remaining recordings' storage is connected and writable. They remain in your list so you can try again.")
                            .setPositiveButton("OK",null).show()
                    }
                }
            }.show()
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
