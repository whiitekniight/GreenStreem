package com.example.greenstreem

import android.app.*
import android.content.*
import android.os.Build
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Durable jobs; credentials remain in private app preferences, never notifications. */
object RecordingSchedule {
    data class Job(val id: String, val title: String, val channel: String, val url: String,
        val start: Long, val end: Long, val server: String, val share: String, val folder: String,
        val file: String, val state: String = "Scheduled", val bytes: Long = 0, val detail: String = "", val treeUri: String = "", val outputUri: String = "", val weekly: Boolean = false, val series: String = "", val zone: String = java.util.TimeZone.getDefault().id, val guideStart: Long = start, val guideEnd: Long = end, val repeatMode: String = if(weekly) "weekly" else "once", val padBefore: Int = 0, val padAfter: Int = 0, val nas: String = "", val showFolder: String = "") {
        fun repeating() = repeatMode != "once" || weekly
        fun json() = JSONObject().apply {
            put("showFolder",showFolder); put("nas",nas); put("guideStart",guideStart); put("guideEnd",guideEnd); put("weekly",repeating()); put("repeatMode",repeatMode); put("padBefore",padBefore); put("padAfter",padAfter); put("series",series); put("zone",zone); put("id",id); put("title",title); put("channel",channel); put("url",url)
            put("start",start); put("end",end); put("server",server); put("share",share)
            put("treeUri",treeUri); put("outputUri",outputUri); put("folder",folder); put("file",file); put("state",state); put("bytes",bytes); put("detail",detail)
        }
    }
    @Synchronized fun jobs(c: Context): List<Job> {
        val array = JSONArray(c.getSharedPreferences("recordings",0).getString("jobs","[]"))
        return (0 until array.length()).map { n -> array.getJSONObject(n).let {
            Job(it.getString("id"),it.getString("title"),it.getString("channel"),it.getString("url"),
                it.getLong("start"),it.getLong("end"),it.getString("server"),it.getString("share"),
                it.getString("folder"),it.getString("file"),it.optString("state","Scheduled"),
                it.optLong("bytes"),it.optString("detail"),it.optString("treeUri"),it.optString("outputUri"),it.optBoolean("weekly"),it.optString("series"),it.optString("zone",java.util.TimeZone.getDefault().id),it.optLong("guideStart",it.getLong("start")),it.optLong("guideEnd",it.getLong("end")),it.optString("repeatMode",if(it.optBoolean("weekly")) "weekly" else "once"),it.optInt("padBefore"),it.optInt("padAfter"),it.optString("nas"),it.optString("showFolder"))
        }}
    }
    @Synchronized fun save(c: Context, job: Job) {
        val all = jobs(c).filter { it.id != job.id } + job
        check(c.getSharedPreferences("recordings",0).edit().putString("jobs",JSONArray(all.map { it.json() }).toString()).commit())
    }
    fun alarmAllowed(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    private fun pending(c: Context, id: String) = PendingIntent.getBroadcast(c,0,
        Intent(c, RecordingAlarm::class.java).setAction("record").setData(Uri.parse("greenstreem://record/$id")),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun arm(c: Context, job: Job) {
        check(alarmAllowed(c)) { "Allow Alarms & reminders first" }
        c.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
            maxOf(System.currentTimeMillis()+1000,job.start),pending(c,job.id))
    }
    @Synchronized internal fun add(c: Context, title: String, channel: String, url: String, start: Long, end: Long, weekly: Boolean = false, guideStart: Long = start, guideEnd: Long = end, repeatMode: String = if(weekly) "weekly" else "once", padBefore: Int = 0, padAfter: Int = 0, jobId: String = UUID.randomUUID().toString(), episode: RecordingNames.Name? = null): Job {
        require(android.net.Uri.parse(url).scheme in listOf("http", "https")) { "This channel has no supported recording URL" }
        require(!android.net.Uri.parse(url).path.orEmpty().endsWith(".m3u8",true)) { "HLS-only channel recording is not supported yet; choose a transport-stream channel" }
        require(end>start && end-maxOf(start,System.currentTimeMillis())<=24*3600000L) { "Choose a recording of up to 24 hours" }
        require(end > System.currentTimeMillis()) { "This program has already ended" }
        require(alarmAllowed(c)) { "Allow Alarms & reminders first" }
        require(repeatMode in listOf("once","weekly","weekdays","daily")) { "Choose once, weekly, weekdays, or daily" }
        var firstStart=start;var firstEnd=end;var firstGuideStart=guideStart;var firstGuideEnd=guideEnd
        if(repeatMode=="weekdays") {
            val cal=java.util.Calendar.getInstance().apply { timeInMillis=start }
            if(cal.get(java.util.Calendar.DAY_OF_WEEK) in listOf(java.util.Calendar.SATURDAY,java.util.Calendar.SUNDAY)) {
                val days=if(cal.get(java.util.Calendar.DAY_OF_WEEK)==java.util.Calendar.SATURDAY) 2 else 1
                cal.add(java.util.Calendar.DATE,days);firstStart=cal.timeInMillis
                java.util.Calendar.getInstance().apply { timeInMillis=end;add(java.util.Calendar.DATE,days);firstEnd=timeInMillis }
                java.util.Calendar.getInstance().apply { timeInMillis=guideStart;add(java.util.Calendar.DATE,days);firstGuideStart=timeInMillis }
                java.util.Calendar.getInstance().apply { timeInMillis=guideEnd;add(java.util.Calendar.DATE,days);firstGuideEnd=timeInMillis }
            }
        }
        require(jobs(c).none { (it.repeating() || it.state in listOf("Scheduled","Recording")) && overlaps(firstStart,firstEnd,repeatMode,java.util.TimeZone.getDefault().id,it) }) {
            "Another recording overlaps this program. Only one recording at a time is supported."
        }
        val profile = RecordingLocalFolders.profile(c)
        val p = RecordingLocalFolders.network(c,profile)
        val server = p.getString(DownloadPrefs.KEY_SMB_SERVER,"").orEmpty()
        val share = p.getString(DownloadPrefs.KEY_SMB_SHARE,"").orEmpty()
        val tree = c.getSharedPreferences(DownloadPrefs.PREFS_NAME,0).getString("recording_tree_uri", "").orEmpty()
        require(tree.isNotBlank() || (server.isNotBlank() && share.isNotBlank())) { "Choose a recording folder first" }
        if(tree.isNotBlank()) {
            if(RecordingLocalFolders.direct(tree)) require(RecordingLocalFolders.directory(c,tree).canWrite()) { "Recording storage is unavailable" }
            else require(c.contentResolver.persistedUriPermissions.any { it.uri.toString()==tree && it.isWritePermission }) { "Select your local or USB recording folder again" }
        }
        val folder = p.getString(DownloadPrefs.KEY_SMB_FOLDER,"").orEmpty()
        val id = jobId
        check(jobs(c).none { it.id == id }) { "Already scheduled" }
        val show=episode?.folder.orEmpty()
        val destFolder=if(tree.isBlank() && show.isNotBlank()) DownloadPrefs.joinPath(folder,show) else folder
        val name=episode?.file?.let { file ->
            if(jobs(c).any { it.showFolder==show && it.file==file }) RecordingNames.fallback(file,id) else file
        }
        val job = Job(id,title,channel,url,firstStart,firstEnd,server,share,destFolder,
            name ?: "${DownloadPrefs.cleanPathSegment(title)}-${firstStart}-${id.take(8)}.ts", treeUri=tree, nas=profile, showFolder=show, weekly=repeatMode!="once", series=if(repeatMode!="once") id else "",guideStart=firstGuideStart,guideEnd=firstGuideEnd,repeatMode=repeatMode,padBefore=padBefore,padAfter=padAfter)
        save(c,job)
        try { arm(c,job) } catch(e: Exception) { save(c,job.copy(state="Failed",detail="Could not schedule alarm")); throw e }
        return job
    }
    private fun overlaps(start: Long,end: Long,repeatMode: String,zone: String,job: Job): Boolean {
        if (repeatMode=="once" && !job.repeating()) return start<job.end && end>job.start
        val horizon=maxOf(start,job.start)+370L*86400000
        val floor=maxOf(start,job.start)-86400000
        fun slots(a: Long,b: Long,mode: String,tz: String)=sequence {
            val first=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(tz)).apply { timeInMillis=a }
            val last=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(tz)).apply { timeInMillis=b }
            fun step() { val days=if(mode in listOf("daily","weekdays")) 1 else 7;first.add(java.util.Calendar.DATE,days);last.add(java.util.Calendar.DATE,days);if(mode=="weekdays" && first.get(java.util.Calendar.DAY_OF_WEEK) in listOf(java.util.Calendar.SATURDAY,java.util.Calendar.SUNDAY)){first.add(java.util.Calendar.DATE,if(first.get(java.util.Calendar.DAY_OF_WEEK)==java.util.Calendar.SATURDAY) 2 else 1);last.add(java.util.Calendar.DATE,if(last.get(java.util.Calendar.DAY_OF_WEEK)==java.util.Calendar.SATURDAY) 2 else 1)} }
            while(mode!="once" && last.timeInMillis<floor) step()
            while(first.timeInMillis<horizon) {
                if(mode!="weekdays" || first.get(java.util.Calendar.DAY_OF_WEEK) !in listOf(java.util.Calendar.SATURDAY,java.util.Calendar.SUNDAY)) yield(first.timeInMillis to last.timeInMillis)
                if(mode=="once") break
                step()
            }
        }
        val left=slots(start,end,repeatMode,zone).iterator()
        val right=slots(job.start,job.end,if(job.repeating()) job.repeatMode else "once",job.zone).iterator()
        var a=if(left.hasNext()) left.next() else null
        var b=if(right.hasNext()) right.next() else null
        while(a!=null && b!=null) {
            if(a.first<b.second && a.second>b.first) return true
            if(a.second<=b.first) a=if(left.hasNext()) left.next() else null
            else b=if(right.hasNext()) right.next() else null
        }
        return false
    }
    @Synchronized fun advanceWeekly(c: Context, job: Job) {
        val saved=jobs(c).find { it.id==job.id } ?: return
        if(!saved.repeating() || saved.state=="Cancelled") return
        val start=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(job.zone)).apply { timeInMillis=job.start }
        val end=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(job.zone)).apply { timeInMillis=job.end }
        fun advance() { val days=if(job.repeatMode in listOf("daily","weekdays")) 1 else 7;start.add(java.util.Calendar.DATE,days);end.add(java.util.Calendar.DATE,days);if(job.repeatMode=="weekdays" && start.get(java.util.Calendar.DAY_OF_WEEK) in listOf(java.util.Calendar.SATURDAY,java.util.Calendar.SUNDAY)){val skip=if(start.get(java.util.Calendar.DAY_OF_WEEK)==java.util.Calendar.SATURDAY) 2 else 1;start.add(java.util.Calendar.DATE,skip);end.add(java.util.Calendar.DATE,skip)} }
        do { advance() } while(end.timeInMillis<=System.currentTimeMillis())
        val id=UUID.nameUUIDFromBytes((job.series+":"+start.timeInMillis).toByteArray()).toString()
        if(jobs(c).any { it.id==id }) return
        val next=job.copy(id=id,start=start.timeInMillis,end=end.timeInMillis,guideStart=start.timeInMillis+(job.guideStart-job.start),guideEnd=end.timeInMillis-(job.end-job.guideEnd),state="Scheduled",bytes=0,detail="${job.repeatMode} · same local time",outputUri="",
            file="${DownloadPrefs.cleanPathSegment(job.title)}-${start.timeInMillis}-${id.take(8)}.ts")
        save(c,next)
        runCatching { arm(c,next) }.onFailure { save(c,next.copy(state="Failed",detail="Allow Alarms & reminders to resume weekly recording")) }
    }
    fun restore(c: Context) {
        jobs(c).filter { it.repeating() && it.end<=System.currentTimeMillis() && it.state!="Cancelled" }.forEach { advanceWeekly(c,it) }
        jobs(c).filter { it.state in listOf("Scheduled","Recording") }.forEach {
            if(it.state=="Recording") save(c,it.copy(state=if(it.bytes>0) "Partial" else "Failed",detail="Recording was interrupted by a device or app restart"))
            else if(it.end <= System.currentTimeMillis()) save(c,it.copy(state=if(it.bytes>0) "Partial" else "Missed",detail="Device was unavailable"))
            else if(alarmAllowed(c)) runCatching { arm(c,it) }.onFailure { _ ->
                save(c,it.copy(state="Failed",detail="Could not restore recording alarm"))
            }
        }
    }
    /** Runs on IO; remove the row only after its saved file has been deleted. */
    fun delete(c: Context, id: String) {
        val job=jobs(c).firstOrNull { it.id==id } ?: return
        check(job.state !in listOf("Scheduled","Recording") && !RecordingService.isRecording(id)) { "Cancel the recording and wait for it to stop first" }
        if (job.repeating()) {
            // Do not remove the only source of a repeating alarm before its next
            // occurrence exists, including after a process restart.
            fun hasSuccessor() = jobs(c).any { it.series == job.series && it.start > job.start &&
                it.state in listOf("Scheduled", "Recording") }
            check(job.series.isNotBlank()) { "No repeat schedule found" }
            if (!hasSuccessor()) advanceWeekly(c, job)
            check(hasSuccessor()) { "The next recording is not scheduled yet. Check alarms and try again." }
        }
        if(job.outputUri.isNotBlank()) {
            if(RecordingLocalFolders.direct(job.outputUri)) {
                val file=RecordingLocalFolders.file(c,job.outputUri)
                check(file.delete()) { "Could not delete the saved recording" }
            } else check(android.provider.DocumentsContract.deleteDocument(c.contentResolver,Uri.parse(job.outputUri))) { "Could not delete the saved recording" }
        } else if(job.treeUri.isBlank()) {
            SmbBrowser.deleteRecording(c,job)
        }
        synchronized(this) {
            val remaining=jobs(c).filter { it.id!=id }
            check(c.getSharedPreferences("recordings",0).edit().putString("jobs",JSONArray(remaining.map { it.json() }).toString()).commit())
        }
        RecordingSeries.rememberDeletion(c,job.id,job.title,job.state,job.file)
    }

    @Synchronized fun cancel(c: Context, job: Job) {
        if(job.series.isNotBlank()) jobs(c).filter { it.series==job.series }.forEach {
            c.getSystemService(AlarmManager::class.java).cancel(pending(c,it.id))
            save(c,it.copy(weekly=false,repeatMode="once",state=if(it.state in listOf("Scheduled","Recording")) "Cancelled" else it.state))
            if(it.state=="Recording") c.startService(Intent(c,RecordingService::class.java).setAction("stop").putExtra("id",it.id))
        }
        c.getSystemService(AlarmManager::class.java).cancel(pending(c,job.id))
        save(c,job.copy(state=if(job.state in listOf("Scheduled","Recording")) "Cancelled" else job.state,weekly=false,repeatMode="once"))
        if(job.state=="Recording" || RecordingService.isRecording(job.id)) c.startService(Intent(c,RecordingService::class.java).setAction("stop").putExtra("id",job.id))
    }

    @Synchronized fun edit(c: Context, job: Job, repeatMode: String, before: Int, after: Int): Job {
        require(job.state=="Scheduled") { "Only upcoming recordings can be changed" }
        require(repeatMode in listOf("once","weekly","weekdays","daily"))
        var guideStart=job.guideStart;var guideEnd=job.guideEnd
        if(repeatMode=="weekdays") {
            val calendar=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(job.zone)).apply { timeInMillis=guideStart }
            if(calendar.get(java.util.Calendar.DAY_OF_WEEK) in listOf(java.util.Calendar.SATURDAY,java.util.Calendar.SUNDAY)) {
                val days=if(calendar.get(java.util.Calendar.DAY_OF_WEEK)==java.util.Calendar.SATURDAY) 2 else 1
                calendar.add(java.util.Calendar.DATE,days);guideStart=calendar.timeInMillis
                java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(job.zone)).apply { timeInMillis=guideEnd;add(java.util.Calendar.DATE,days);guideEnd=timeInMillis }
            }
        }
        val start=guideStart-before*60000L;val end=guideEnd+after*60000L
        require(start>System.currentTimeMillis()) { "The updated recording must still start in the future" }
        require(jobs(c).filter { it.id!=job.id && (job.series.isBlank() || it.series!=job.series) && (it.repeating() || it.state in listOf("Scheduled","Recording")) }.none { overlaps(start,end,repeatMode,job.zone,it) }) { "Another recording overlaps this time" }
        if(job.series.isNotBlank()) jobs(c).filter { it.series==job.series && it.id!=job.id && it.state=="Scheduled" }.forEach {
            c.getSystemService(AlarmManager::class.java).cancel(pending(c,it.id));save(c,it.copy(state="Cancelled",weekly=false,repeatMode="once"))
        }
        val revised=job.copy(start=start,end=end,weekly=repeatMode!="once",repeatMode=repeatMode,padBefore=before,padAfter=after,guideStart=guideStart,guideEnd=guideEnd,series=if(repeatMode=="once") "" else job.series.ifBlank { job.id })
        c.getSystemService(AlarmManager::class.java).cancel(pending(c,job.id))
        save(c,revised)
        try { arm(c,revised) } catch(e: Exception) { save(c,job);runCatching { arm(c,job) };throw e }
        return revised
    }
}

class RecordingAlarm : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if(intent.action != "record") {
            RecordingSchedule.restore(c)
            if(RecordingShareService.enabled(c)) runCatching { RecordingShareService.start(c) }
            return
        }
        val id = intent.data?.lastPathSegment ?: return
        val job = RecordingSchedule.jobs(c).find { it.id==id && it.state in listOf("Scheduled","Recording") } ?: return
        try {
            val service = Intent(c,RecordingService::class.java).putExtra("id",id)
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(service) else c.startService(service)
        } catch(e: Exception) { RecordingSchedule.save(c,job.copy(state="Failed",detail="Android blocked background recording; open the app and check permissions")) }
    }
}
