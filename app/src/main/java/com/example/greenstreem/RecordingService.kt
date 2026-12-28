package com.example.greenstreem

import android.app.*
import android.content.Intent
import android.os.*
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class RecordingService : Service() {
    companion object {
        @Volatile private var activeJobId: String? = null
        fun isRecording(id: String) = activeJobId == id
    }
    private val executor = Executors.newSingleThreadExecutor()
    private val stopped = AtomicBoolean(false)
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var active: String? = null
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra("id") ?: return START_NOT_STICKY
        if(intent.action=="stop") {
            if(active==id) { stopped.set(true); connection?.disconnect() }
            else if(active==null) stopSelf()
            return START_NOT_STICKY
        }
        if(active!=null) {
            if(active!=id) RecordingSchedule.jobs(this).find { it.id==id }?.let { overlapping ->
                RecordingSchedule.save(this,overlapping.copy(state="Failed",detail="Another recording was already running"))
                RecordingSchedule.advanceWeekly(this,overlapping)
            }
            return START_NOT_STICKY
        }
        val job = RecordingSchedule.jobs(this).find { it.id==id && it.state in listOf("Scheduled","Recording") } ?: run { stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=26) manager.createNotificationChannel(NotificationChannel("recording","Scheduled recordings",NotificationManager.IMPORTANCE_LOW))
        val notification = if(Build.VERSION.SDK_INT>=26) Notification.Builder(this,"recording") else Notification.Builder(this)
        startForeground(801,notification.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Recording ${job.title}")
            .setContentText("Saving to your chosen recording folder").setOngoing(true).build())
        active=id
        activeJobId=id
        executor.execute { record(job) }
        return START_NOT_STICKY
    }
    private fun record(originalJob: RecordingSchedule.Job) {
        var job=originalJob
        val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"GreenStreem:recording")
        val deadline = job.end
        var bytes = 0L
        val timer = Executors.newSingleThreadScheduledExecutor()
        try {
            require(deadline>System.currentTimeMillis()) { "Program already ended" }
            wake.acquire((deadline-System.currentTimeMillis()+60_000).coerceAtLeast(1000))
            RecordingSchedule.save(this,job.copy(state="Recording"))
            timer.schedule({ connection?.disconnect() },deadline-System.currentTimeMillis(),java.util.concurrent.TimeUnit.MILLISECONDS)
            val p = RecordingLocalFolders.network(this,job.nas)
            val user = p.getString(DownloadPrefs.KEY_SMB_USERNAME,"").orEmpty()
            val pass = p.getString(DownloadPrefs.KEY_SMB_PASSWORD,"").orEmpty()
            var updated=0L
            bytes=RecordingStream.copy(
                originalUrl=job.url,
                deadlineMs=deadline,
                cancelled={ stopped.get() },
                onConnection={ connection=it },
                onProgress={ total ->
                    bytes=total
                    if(System.currentTimeMillis()-updated>5000) {
                        RecordingSchedule.save(this,job.copy(state="Recording",bytes=bytes))
                        updated=System.currentTimeMillis()
                    }
                },
                openOutput={
                    if(RecordingLocalFolders.direct(job.treeUri)) {
                    val root=RecordingLocalFolders.directory(this,job.treeUri)
                    val folder=if(job.showFolder.isBlank()) root else RecordingLocalPaths.child(root,job.showFolder).also {
                        check(it.isDirectory || it.mkdir()) { "Cannot create show folder" }
                    }
                    var file=RecordingLocalPaths.child(folder,job.file)
                    if(file.exists() && job.showFolder.isNotBlank()) {
                        job=job.copy(file=RecordingNames.fallback(job.file,job.id))
                        file=RecordingLocalPaths.child(folder,job.file)
                    }
                    check(file.createNewFile()) { "A recording with this name already exists" }
                    job=job.copy(outputUri=android.net.Uri.fromFile(file).toString())
                    RecordingSchedule.save(this,job.copy(state="Recording"))
                    java.io.FileOutputStream(file)
                } else if(job.treeUri.isNotBlank()) {
                    val tree=android.net.Uri.parse(job.treeUri)
                    val parent=showDirectory(tree,job.showFolder)
                    val document=android.provider.DocumentsContract.createDocument(contentResolver,parent,"video/mp2t",job.file)
                        ?: throw java.io.IOException("Cannot create recording in selected folder")
                    job=job.copy(outputUri=document.toString())
                    RecordingSchedule.save(this,job.copy(state="Recording"))
                    contentResolver.openOutputStream(document,"w") ?: throw java.io.IOException("Cannot write recording")
                } else {
                    if(job.showFolder.isNotBlank()) {
                        val name=SmbBrowser.prepareEpisode(job,user,pass)
                        if(name!=job.file) {
                            job=job.copy(file=name)
                            RecordingSchedule.save(this,job.copy(state="Recording"))
                        }
                    }
                    SmbBrowser.openRecordingOutput(job.server,user,pass,job.share,job.folder,job.file,job.nas)
                }
                }
            )
            finish(job,bytes,null)
        } catch(e: Exception) { finish(job,bytes,e) }
        finally { timer.shutdownNow(); connection?.disconnect(); connection=null; if(wake.isHeld) wake.release(); active=null; activeJobId=null; stopForeground(true); stopSelf() }
    }
    private fun showDirectory(tree:android.net.Uri,name:String):android.net.Uri {
        val id=android.provider.DocumentsContract.getTreeDocumentId(tree)
        val root=android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,id)
        if(name.isBlank()) return root
        val children=android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree,id)
        val columns=arrayOf("document_id","_display_name","mime_type")
        contentResolver.query(children,columns,null,null,null)?.use { cursor ->
            while(cursor.moveToNext()) if(cursor.getString(1)==name && cursor.getString(2)==android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                return android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,cursor.getString(0))
        } ?: error("Cannot read recording folder")
        return android.provider.DocumentsContract.createDocument(contentResolver,root,
            android.provider.DocumentsContract.Document.MIME_TYPE_DIR,name) ?: error("Cannot create show folder")
    }

    private fun finish(job: RecordingSchedule.Job, bytes: Long, error: Exception?) {
        val cancelled=stopped.get() || RecordingSchedule.jobs(this).find { it.id==job.id }?.state=="Cancelled"
        val complete=error==null && System.currentTimeMillis()>=job.end && bytes>0
        RecordingSchedule.save(this,job.copy(bytes=bytes,state=when {cancelled -> "Cancelled";complete -> "Completed";bytes>0 -> "Partial";else -> "Failed"},
            detail=if(cancelled) "Stopped by user" else if(complete) "" else "Recording interrupted: check stream and recording storage"))
        if(!cancelled) RecordingSchedule.advanceWeekly(this,job)
    }
    override fun onTimeout(startId: Int, fgsType: Int) { stopped.set(true); connection?.disconnect(); stopSelf() }
    override fun onDestroy() { stopped.set(true); connection?.disconnect(); executor.shutdownNow(); super.onDestroy() }
}
