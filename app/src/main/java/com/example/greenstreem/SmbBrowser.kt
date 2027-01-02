package com.example.greenstreem

import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import java.io.OutputStream
import java.util.Properties

object SmbBrowser {
    init { jcifs.util.Crypto.initProvider(SmbDigestProvider()) }
    // Keep downloads and previously saved recording profiles on their original connection settings.
    enum class Mode(val prefix: String) {
        LEGACY(""), AUTO("smb3-"), SIGNED_21("smb21-");

        companion object {
            fun forProfile(id: String) = when {
                id.startsWith(SIGNED_21.prefix) -> SIGNED_21
                id.startsWith(AUTO.prefix) -> AUTO
                else -> LEGACY
            }
        }
    }
    data class Entry(val name: String, val isDirectory: Boolean)
    data class RecordingFile(val name: String, val size: Long, val modified: Long)

    fun listRecordings(c: android.content.Context, server: String, share: String, folder: String, profile: String): List<RecordingFile> {
        val p=RecordingLocalFolders.network(c,profile)
        val directory=SmbFile(directoryUrl(server,share,folder),context(
            p.getString(DownloadPrefs.KEY_SMB_USERNAME,"").orEmpty(),p.getString(DownloadPrefs.KEY_SMB_PASSWORD,"").orEmpty(),Mode.forProfile(profile)))
        return directory.use { dir -> dir.listFiles().orEmpty().mapNotNull { child -> child.use {
            if(it.isDirectory || !SharedRecordingLibrary.supported(it.name) || it.length()<=0) null
            else RecordingFile(it.name,it.length(),it.lastModified())
        } } }
    }

    fun listFolders(server: String, username: String, password: String, share: String?, folder: String, mode:Mode=Mode.LEGACY): List<Entry> {
        val file = SmbFile(directoryUrl(server, share, folder), context(username, password, mode))
        return file.use { it.listFiles() }
            .orEmpty()
            .filter { it.isDirectory }
            .map { Entry(it.name.trimEnd('/'), true) }
            .filter { it.name.isNotBlank() && it.name != "." && it.name != ".." && !it.name.endsWith("$") }
            .sortedBy { it.name.lowercase() }
    }

    fun checkShare(server:String,user:String,password:String,share:String,folder:String, mode: Mode) {
        SmbFile(directoryUrl(server,share,folder),context(user,password,mode)).use {
            it.connect()
            require(it.exists() && it.isDirectory)
        }
    }

    fun ensureRecordingFolder(server:String,user:String,password:String,share:String,parent:String,name:String, mode: Mode) {
        require(NasStep.validFolder(name))
        val ctx=context(user,password,mode)
        val path=directoryUrl(server,share,join(parent,name))
        SmbFile(path,ctx).use { target ->
            if (!target.exists()) target.mkdir() else check(target.isDirectory)
        }
    }

    private fun movieSmb(target: MovieFolder.Nas, name: String): SmbFile {
        if (name.isNotEmpty()) require(DownloadRules.video(name, 1, true))
        return SmbFile(directoryUrl(target.host, target.share, target.folder) + name,
            context(target.user, target.password, target.mode))
    }

    internal fun savedMovies(folder: MovieFolder.Nas) = movieSmb(folder, "").use { dir ->
        check(dir.isDirectory)
        checkNotNull(dir.listFiles()).mapNotNull { child ->
            child.use {
                if (!DownloadRules.video(it.name, 1, true) || !it.isFile) null
                else SavedMovie(folder, it.name, it.length(), it.lastModified())
            }
        }
    }

    internal fun removeMovie(folder: MovieFolder.Nas, movie: SavedMovie) {
        movieSmb(folder, movie.name).use { file ->
            check(file.isFile && file.length() == movie.size && file.lastModified() == movie.modified)
            file.delete()
        }
    }

    internal fun movieFile(movie: SavedMovie) = movieSmb(movie.folder as MovieFolder.Nas, movie.name)

    internal fun writeMovie(target: MovieFolder.Nas, name: String, copy: (OutputStream) -> Unit) {
        val ctx = context(target.user, target.password, target.mode)
        val dir = directoryUrl(target.host, target.share, target.folder)
        SmbFile(dir, ctx).use {
            if (!it.exists()) it.mkdirs()
            check(it.isDirectory)
        }
        SmbFile(dir + name, ctx).use { destination ->
            if (destination.exists()) throw MovieExists()
            SmbFile(dir + "gs-" + java.util.UUID.randomUUID() + ".part", ctx).use { partial ->
                partial.createNewFile()
                try {
                    partial.outputStream.use(copy)
                    partial.renameTo(destination, false)
                } catch (error: Throwable) {
                    runCatching { partial.delete() }
                    throw error
                }
            }
        }
    }

    fun testRecordingFolder(server: String, user: String, password: String, share: String, folder: String, mode: Mode) {
        val name = "GreenStreem-test-${java.util.UUID.randomUUID()}.tmp"
        SmbFile(fileUrl(server,share,folder,name),context(user,password,mode)).use { probe ->
            probe.createNewFile()
            try { probe.outputStream.use { it.write(0) } }
            finally { probe.delete() }
        }
    }

    fun prepareEpisode(job:RecordingSchedule.Job,user:String,password:String):String {
        val ctx=context(user,password,Mode.forProfile(job.nas))
        require(job.folder.substringAfterLast('/')==job.showFolder && RecordingNames.segment(job.showFolder)==job.showFolder)
        SmbFile(directoryUrl(job.server,job.share,job.folder),ctx).use { dir ->
            if(!dir.exists()) dir.mkdir()
            require(dir.isDirectory)
        }
        return SmbFile(fileUrl(job.server,job.share,job.folder,job.file),ctx).use {
            if(it.exists()) RecordingNames.fallback(job.file,job.id) else job.file
        }
    }

    fun openRecordingOutput(server: String, username: String, password: String, share: String, folder: String, fileName: String, profile:String=""): OutputStream {
        val ctx = context(username, password,Mode.forProfile(profile))
        val directory = SmbFile(directoryUrl(server, share, folder), ctx)
        require(directory.exists() && directory.isDirectory) { "Selected recording folder does not exist" }
        val target = SmbFile(fileUrl(server, share, folder, fileName), ctx)
        require(!target.exists()) { "Recording file already exists" }
        return target.outputStream
    }

    fun targetUrl(server: String, share: String, folder: String): String {
        return directoryUrl(server, share, folder).trimEnd('/')
    }

    fun deleteRecording(c: android.content.Context, job: RecordingSchedule.Job) {
        require(job.file.isNotBlank() && '/' !in job.file && '\\' !in job.file) { "Invalid recording filename" }
        val p=RecordingLocalFolders.network(c,job.nas)
        val target=SmbFile(fileUrl(job.server,job.share,job.folder,job.file),
            context(p.getString(DownloadPrefs.KEY_SMB_USERNAME,"").orEmpty(),p.getString(DownloadPrefs.KEY_SMB_PASSWORD,"").orEmpty(),Mode.forProfile(job.nas)))
        if(target.exists()) {
            require(!target.isDirectory) { "A folder cannot be deleted as a recording" }
            target.delete()
        }
    }

    fun openRandomAccess(c: android.content.Context, job: RecordingSchedule.Job): jcifs.smb.SmbRandomAccessFile {
        val p = RecordingLocalFolders.network(c,job.nas)
        return jcifs.smb.SmbRandomAccessFile(SmbFile(fileUrl(job.server, job.share, job.folder, job.file),
            context(p.getString(DownloadPrefs.KEY_SMB_USERNAME, "").orEmpty(), p.getString(DownloadPrefs.KEY_SMB_PASSWORD, "").orEmpty(),Mode.forProfile(job.nas))), "r")
    }

    internal fun context(username: String, password: String, mode:Mode=Mode.LEGACY): CIFSContext {
        val props = Properties().apply {
            if (mode != Mode.LEGACY) {
                if (mode == Mode.SIGNED_21) {
                    setProperty("jcifs.smb.client.minVersion","SMB210")
                    setProperty("jcifs.smb.client.maxVersion","SMB210")
                    setProperty("jcifs.smb.client.signingEnforced","true")
                    setProperty("jcifs.smb.client.port139.enabled","false")
                } else {
                    setProperty("jcifs.smb.client.minVersion","SMB202")
                    setProperty("jcifs.smb.client.maxVersion","SMB302")
                }
                setProperty("jcifs.smb.client.useSMB2Negotiation","true")
                setProperty("jcifs.smb.client.allowGuestFallback","false")
            } else {
                setProperty("jcifs.smb.client.enableSMB2", "true")
                setProperty("jcifs.smb.client.disableSMB1", "false")
            }
            setProperty("jcifs.resolveOrder", "DNS")
        }
        val base = BaseContext(PropertyConfiguration(props))
        val domainAndUser = username.trim()
        val domain = domainAndUser.substringBefore('\\', "").takeIf { '\\' in domainAndUser }
        val user = if ('\\' in domainAndUser) domainAndUser.substringAfter('\\') else domainAndUser
        return base.withCredentials(NtlmPasswordAuthenticator(domain, user, password))
    }

    private fun directoryUrl(server: String, share: String?, folder: String): String {
        val cleanServer = server.trim().removePrefix("smb://").trim('/')
        val cleanShare = share?.trim()?.trim('/').orEmpty()
        val cleanFolder = folder.trim().trim('/')
        return buildString {
            append("smb://")
            append(cleanServer)
            append("/")
            if (cleanShare.isNotBlank()) {
                append(cleanShare)
                append("/")
            }
            if (cleanFolder.isNotBlank()) {
                append(cleanFolder)
                append("/")
            }
        }
    }

    private fun fileUrl(server: String, share: String, folder: String, fileName: String): String {
        return directoryUrl(server, share, folder) + fileName
    }

    private fun join(folder: String, child: String): String {
        return listOf(folder.trim('/'), child.trim('/'))
            .filter { it.isNotBlank() }
            .joinToString("/")
    }
}
