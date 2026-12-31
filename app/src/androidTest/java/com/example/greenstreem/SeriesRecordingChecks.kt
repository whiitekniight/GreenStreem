package com.example.greenstreem

import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.KeyEvent
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/** Companion to tests/fire_series_check.py. Only touches the isolated QA package and loopback fixture. */
internal class SeriesRecordingChecks(private val i: Instrumentation) {
    private val c = i.targetContext
    private fun until(message: String, block: () -> Boolean) {
        val start = SystemClock.uptimeMillis()
        while (!block()) {
            check(SystemClock.uptimeMillis() - start < 10000) { message }
            Thread.sleep(120)
        }
    }
    private fun node(text: String) = i.uiAutomation.rootInActiveWindow
        ?.findAccessibilityNodeInfosByText(text)?.firstOrNull { it.text?.toString().equals(text, true) }
    private fun tap(label: String) {
        until("No action $label") {
            var target = node(label)
            while (target != null && !target.isClickable) target = target.parent
            target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        Thread.sleep(300)
    }
    private fun screenshot(name: String) {
        i.waitForIdleSync()
        Thread.sleep(350)
        val shot = i.uiAutomation.takeScreenshot() ?: return
        File(c.cacheDir, "$name.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        shot.recycle()
    }
    private fun confirm(title: String, delete: Boolean) {
        tap(title)
        until("Missing Delete for $title") { node("Delete recording") != null }
        check(node("Cancel repeat schedule") != null)
        if (!delete && title=="Server episode") screenshot("recording-menu")
        tap("Delete recording")
        until("Keep must have focus") { node("Keep")?.isFocused == true }
        if (!delete && title=="Server episode") screenshot("recording-confirm")
        if (delete) tap("Delete") else i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        until("Dialog did not close") { node("Keep") == null }
    }

    fun run(code: String) = runBlocking {
        check(c.packageName == "com.example.greenstreem.feedbackcheck")
        check(code.matches(Regex("[0-9]{6}")))
        for (key in listOf("recordings","guide_series_v1","guide_episodes_v1")) {
            c.getSharedPreferences(key,0).edit().clear().commit()
        }
        c.getSharedPreferences("iptv_prefs",0).edit().putString("ui_mode","tv")
            .putBoolean("pro_unlocked",true).putBoolean("updater_auto_check",false).commit()
        PcRecorder.forget(c)
        PcRecorder.connect(c,"127.0.0.1:28791",code)
        val now = System.currentTimeMillis()
        val folder = RecordingLocalFolders.available(c).first { !it.removable }.folder
        folder.mkdirs()
        val file = File.createTempFile("test-recording-", ".ts", folder).apply { writeText("fixture") }
        val id = UUID.randomUUID().toString()
        val local = RecordingSchedule.Job(id,"Local episode","Test","http://127.0.0.1:1/test.ts",
            now-60000,now-30000,"","","",file.name,"Completed",file.length(),
            outputUri=Uri.fromFile(file).toString(),weekly=true,series=id,repeatMode="weekly")
        RecordingSchedule.save(c,local)
        RecordingSchedule.advanceWeekly(c,local)
        var activity: RecordingsActivity? = null
        try {
            val base=now/1000 + 7200
            val channel=Channel(321,"Discovery Test","Fixture",streamUrl="http://127.0.0.1:1/test.ts")
            fun slot(hour: Long, title: String, code: String): XtreamEpgListing {
                val time=base+hour*3600
                return XtreamEpgListing(time.toString(),"fixture","Gold Rush : $title",code,"","",time,time+1700)
            }
            val guide=listOf(slot(1,"Rocky's Rally Cry","S17E11"),slot(2,"Drill, Tony, Drill","S17E12"),
                slot(3,"Foremen of Fortune","S17E13"),slot(4,"Rocky's Rally Cry","S17E11"),
                slot(5,"Rocky's Rally Cry","S17E11"))
            val added=RecordingSeries.schedule(c,channel,channel.streamUrl,guide,"Gold Rush",base*1000)
            check(added.added==3) { "Expected three unique episodes, got $added" }
            val next=guide + slot(6,"Rocky's Rally Cry","S17E11")
            check(RecordingSeries.schedule(c,channel,channel.streamUrl,next).added==0)
            // The first chance to record episode 14 conflicts with an existing slot.
            val later=listOf(slot(1,"After the Storm","S17E14"),slot(7,"After the Storm","S17E14"))
            check(RecordingSeries.schedule(c,channel,channel.streamUrl,later).added==1)
            // A previous app version queued every airing with an identical title
            // and no episode key. Leave a manual booking alongside those old jobs.
            val rule = RecordingSeries.rules(c).single().getString("id")
            val old = (9..12).map { hour ->
                val start = (base + hour * 3600) * 1000
                val job = PcRecorder.schedule(c,"Gold Rush : Rocky's Rally Cry",channel.name,
                    channel.streamUrl,start,start+1700000)
                val key = job.getString("id")
                if (hour != 12) c.getSharedPreferences("guide_episodes_v1",0).edit().putString("episode_$key",rule).commit()
                key
            }
            check(RecordingSeries.reviewRepeats(c).map { it.id } == old.slice(1..2))
            val page = i.startActivitySync(Intent(c,RecordingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as RecordingsActivity
            activity = page
            until("Waiting for initial server list") { node("Server episode") != null }
            for (skip in listOf(false,true)) {
                tap("Series")
                until("Missing Review repeats") { node("Review repeats") != null }
                if (!skip) screenshot("recording-series")
                tap("Review repeats")
                until("Keep all must have focus") { node("Keep all")?.isFocused == true }
                check(node("Skip 2 repeats?") != null)
                if (skip) {
                    i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
                    until("Cannot focus Skip repeats") { node("Skip repeats")?.isFocused == true }
                } else screenshot("recording-repeats")
                i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                until("Review dialog did not close") { node("Keep all") == null }
                val expected = if (skip) 0 else 2
                until("Unexpected number of repeat timers") { runBlocking { RecordingSeries.reviewRepeats(c).size == expected } }
            }
            val title = "Server episode"
            confirm(title,false)
            check(PcRecorder.jobs(c).getJSONArray("jobs").toString().contains(title))
            confirm(title,true)
            until("Deleted server recording still visible") { node(title) == null }
            confirm(local.title,false)
            check(file.isFile)
            confirm(local.title,true)
            until("Local file survived confirmation") { !file.exists() }
            val jobs=RecordingSchedule.jobs(c)
            check(jobs.none { it.id==id } && jobs.count { it.series==id && it.state=="Scheduled" }==1)
            check(runCatching { RecordingSchedule.delete(c,jobs.single { it.series==id }.id) }.isFailure)
            i.runOnMainSync { page.finish() }
            activity = null
            PcRecorder.setEnabled(c, false)
            c.getSharedPreferences(DownloadPrefs.PREFS_NAME,0).edit()
                .putString("recording_tree_uri",Uri.fromFile(folder).toString()).commit()
            val first = guide.first()
            check(RecordingSeries.schedule(c,channel,channel.streamUrl,guide,"Gold Rush",base*1000).added==3)
            val deviceRule = RecordingSeries.rules(c).single { it.getString("pc").isEmpty() }.getString("id")
            val original = RecordingSchedule.jobs(c).single { it.guideStart==first.startTimestamp*1000 }
            val repeatJob = original.copy(id=UUID.randomUUID().toString(),start=original.start+10800000L,
                end=original.end+10800000L, guideStart=original.guideStart+10800000L,guideEnd=original.guideEnd+10800000L)
            RecordingSchedule.save(c,repeatJob)
            c.getSharedPreferences("guide_episodes_v1",0).edit().putString("episode_"+repeatJob.id,deviceRule).commit()
            val repeats = RecordingSeries.reviewRepeats(c)
            check(repeats.single().id == repeatJob.id)
            RecordingSeries.reviewRepeats(c, repeats)
            check(RecordingSchedule.jobs(c).single { it.id==repeatJob.id }.state=="Cancelled")
            val watched = File.createTempFile("watched-", ".ts", folder).apply { writeText("saved") }
            RecordingSchedule.cancel(c, original)
            RecordingSchedule.save(c, original.copy(state="Completed", bytes=watched.length(), outputUri=Uri.fromFile(watched).toString()))
            RecordingSchedule.delete(c,original.id)
            check(!watched.exists())
            check(RecordingSeries.schedule(c,channel,channel.streamUrl,next).added==0) {
                "Deleted episode was booked again by the active rule"
            }
        } finally {
            i.runOnMainSync { activity?.finish() }
            RecordingSchedule.jobs(c).filter { it.state=="Scheduled" }.forEach { RecordingSchedule.cancel(c,it) }
            file.delete()
            PcRecorder.forget(c)
        }
    }
}
