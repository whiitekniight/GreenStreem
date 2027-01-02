package com.example.greenstreem

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Window
import android.widget.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

internal class RecordingSetup(private val a: androidx.appcompat.app.AppCompatActivity, private val done: () -> Unit) {
    private fun px(n: Int) = (a.resources.displayMetrics.density*n).toInt()
    private val prefs get() = a.getSharedPreferences(DownloadPrefs.PREFS_NAME,0)
    private var dialog: Dialog? = null
    private var mode = SmbBrowser.Mode.AUTO
    private var host = ""
    private var user = ""
    private var pass = ""
    private var path = ""
    private val movies = a is DownloadSettingsActivity
    private val action = if (movies) "Download" else "Record"
    private val defaultName = if (movies) "Movies" else "Recordings"
    private var folderName = defaultName
    private var usb = false
    private var previous = ""
    private fun page(title: String, hint: String, content: LinearLayout.() -> Unit) {
        if (a.isFinishing || a.isDestroyed) return
        dialog?.dismiss()
        val win = Dialog(a)
        dialog = win
        win.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(22),px(18),px(22),px(14))
            background = AppearanceTheme.panel(a,.28f,18)
            addView(TextView(a).apply { text = title; textSize=21f; setTextColor(Color.WHITE) })
            addView(TextView(a).apply {
                text=hint; textSize=15f; setTextColor(0xffd8e4fb.toInt()); setPadding(0,px(9),0,px(10))
            })
            content()
            option("Cancel",0xff343c50.toInt()) { win.dismiss() }
        }
        win.setContentView(ScrollView(a).apply { addView(root) })
        win.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        win.show()
        win.window?.setLayout(minOf(px(540), (a.resources.displayMetrics.widthPixels*.94).toInt()),-2)
        // Skip the ScrollView itself so the remote has a visible target immediately.
        val first = root.getChildAt(2)
        if (movies && first is EditText && first.text.isNotBlank() && !first.isInTouchMode) {
            root.getChildAt(3)?.requestFocus()
        } else first?.requestFocus()
    }
    private fun LinearLayout.option(text: String, color: Int = if(usb) 0xff116659.toInt() else 0xff344fa8.toInt(), click: () -> Unit) {
        addView(a.storageChip(text, tint=color, action=click), LinearLayout.LayoutParams(-1,-2).apply { topMargin=px(6) })
    }
    private fun <T> waitFor(message: String, work: () -> T, retry: () -> Unit, step: NasStep?=null, success: (T) -> Unit) {
        page("Checking storage",message) {}
        val current = dialog
        a.lifecycleScope.launch {
            val result=withContext(Dispatchers.IO) { runCatching(work) }
            if (current !== dialog || current?.isShowing != true) return@launch
            result.onSuccess(success).onFailure {
                val (title,hint)=step?.problem(it) ?: ("Couldn't use this drive" to "Check that the drive is connected and writable.")
                page(title, if (movies) hint.replace("recordings", "movies").replace("recording destination","download destination").replace("Recordings folder","Movies folder") else hint) {
                    option(if(usb) "Check again" else "Check details",click=retry)
                    if (!usb && (!movies || step != null)) alternatives()
                }
            }
        }
    }
    fun start(removable: Boolean) {
        usb=removable
        previous = if (movies) MovieFolder.current(a).label else RecordingLocalFolders.destination(a) ?: "No folder selected"
        when {
            movies && usb -> movieDrives()
            movies -> movieNas()
            usb -> drives()
            else -> credentials()
        }
    }
    private fun summary()=if (movies) "Now saving to · $previous\nOnly new movie downloads will change." else "Current destination · $previous\nOnly new recordings will switch. Existing schedules and files stay where they are."
    private fun save(id: String? = null, uri: String? = null) {
        val edit=prefs.edit()
        if (uri != null) edit.putString("recording_tree_uri",uri)
        else edit.remove("recording_tree_uri").putString("recording_nas",id)
        edit.apply()
        if (PcRecorder.enabled(a)) PcRecorder.setEnabled(a,false)
        dialog?.dismiss()
        done()
        Toast.makeText(a,"Saving new recordings to "+RecordingLocalFolders.destination(a),Toast.LENGTH_LONG).show()
    }
    private fun confirmMovie(folder: MovieFolder) {
        val heading = if (android.os.Build.VERSION.SDK_INT < 29 && folder is MovieFolder.Local && folder.usbRoot == null)
            "Use this folder?" else "Write test passed"
        val info = if (folder.label == previous) "Current movie folder\n" + folder.label
            else "New movie folder\n" + folder.label + "\n\n" + summary()
        page(heading, info) {
            option("Use this folder", 0xff116659.toInt()) {
                folder.select(a)
                dialog?.dismiss()
                done()
                Toast.makeText(a, "Saving new movies to " + folder.label, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun movieNas() {
        val saved = MovieFolder.savedNas(a)
        val recordingId = RecordingLocalFolders.profile(a)
        val network = RecordingLocalFolders.network(a, recordingId)
        val recordingHost = network.getString(DownloadPrefs.KEY_SMB_SERVER, "").orEmpty()
        val recordingShare = network.getString(DownloadPrefs.KEY_SMB_SHARE, "").orEmpty()
        val reuse = recordingHost.isNotBlank() && recordingShare.isNotBlank() && recordingId.isNotEmpty()
        if (saved == null && !reuse) return credentials()
        page("Download to NAS", saved?.let { "Saved movie folder\n" + it.label }
            ?: "Choose a folder for movies. Your TV recording folder stays the same.") {
            if (saved != null) {
                fun load() {
                    host = saved.host
                    user = saved.user
                    pass = saved.password
                    mode = saved.mode
                }
                option("Test saved folder") {
                    load()
                    path = DownloadPrefs.joinPath(saved.share, saved.folder)
                    testAndSave(saved.share, saved.folder)
                }
                option("Choose another folder on this NAS") {
                    load()
                    path = saved.share
                    chooseName(path)
                }
            }
            if (reuse) option("Use NAS login from Recordings", 0xff6049a6.toInt()) {
                host = recordingHost
                user = network.getString(DownloadPrefs.KEY_SMB_USERNAME, "").orEmpty()
                pass = network.getString(DownloadPrefs.KEY_SMB_PASSWORD, "").orEmpty()
                mode = SmbBrowser.Mode.forProfile(recordingId)
                path = recordingShare
                chooseName(path)
            }
            option("Enter NAS details") { credentials() }
        }
    }

    fun device() {
        check(movies)
        usb = false
        previous = MovieFolder.current(a).label
        page("Download to this device", "Choose a folder on this device. You can change its name in the next step.") {
            option("Downloads folder") { localName(DownloadPrefs.LOCATION_DOWNLOADS) }
            option("Movies folder") { localName(DownloadPrefs.LOCATION_MOVIES) }
        }
    }

    private fun movieDrives() {
        waitFor("Looking for a USB drive…", { RecordingLocalFolders.available(a).filter { it.removable } }, ::movieDrives) { drives ->
            if (drives.isEmpty()) page("Download to USB  ·  Connect a drive",
                "Plug in a USB drive and wait for Android to recognize it. Your current folder is unchanged.") {
                option("Check again") { movieDrives() }
            } else page("Download to USB  ·  Choose a drive", "Leave the drive plugged in until your movie finishes downloading.") {
                drives.forEach { drive ->
                    val free = android.text.format.Formatter.formatFileSize(a, drive.folder.parentFile?.usableSpace ?: 0)
                    val id = drive.folder.absolutePath.removePrefix("/storage/").substringBefore("/")
                    option(drive.label + " · " + id + " · " + free + " free") {
                        localName(DownloadPrefs.LOCATION_MOVIES, drive)
                    }
                }
            }
        }
    }

    private fun localName(location: String, drive: RecordingLocalFolders.Target? = null) {
        val oldAndroid = android.os.Build.VERSION.SDK_INT < 29
        val hint = if (oldAndroid && drive == null) "Android will create this folder on the first download."
            else "GreenStreem will test this folder with a temporary file before switching."
        val label = drive?.label ?: "Device storage"
        page("Download to " + DownloadPrefs.locationLabel(location), label + "\n" + hint +
            if (drive != null && oldAndroid) "\nUninstalling GreenStreem may remove these files." else "") {
            val name = field("Folder name", MovieFolder.device(a).subfolder)
            option(if (oldAndroid && drive == null) "Continue" else "Test folder") {
                val chosen = name.text.toString().trim()
                if (!NasStep.validFolder(chosen)) {
                    name.error = "Use a single folder name, like GreenStreem"
                } else {
                    val folder = MovieFolder.Local(location, chosen, drive?.folder?.parent, label)
                    waitFor("Checking " + folder.label, { folder.test(a) }, { localName(location, drive) }) {
                        confirmMovie(folder)
                    }
                }
            }
        }
    }

    private fun drives() {
        waitFor("Looking for a USB drive…",{ RecordingLocalFolders.available(a).filter { it.removable } },::drives) { targets ->
            if (targets.isEmpty()) page("Record to USB  ·  Connect a drive",
                "Plug a USB drive into this device. Wait for Android to recognize it as removable storage, then check again.\n\nNo drive found. Your current storage is unchanged.") {
                option("Check again") { drives() }
            } else page("Record to USB  ·  Choose a drive","GreenStreem will use its own Recordings folder. No formatting needed.") {
                targets.forEach { drive ->
                    option(drive.label+" · "+drive.folder.absolutePath.removePrefix("/storage/").substringBefore("/")+" · "+android.text.format.Formatter.formatFileSize(a,drive.folder.parentFile?.usableSpace ?: 0)+" free") {
                        page("Use "+drive.label+"?",summary()+"\n\nLeave the drive connected and this device awake. Uninstalling GreenStreem may remove its USB files.") {
                            option("Test drive") {
                                waitFor("Testing a temporary file…",{RecordingLocalFolders.prepare(a,drive,testEpisode=true)},::drives) { uri ->
                                    page("USB ready  ·  Write test passed",drive.label+" is writable. Show folders and episode files work. Test files were removed.\n\n"+summary()) {
                                        option("Use this USB drive") { save(uri=uri) }
                                    }
                                }
                            }
                            option("Choose another drive") { drives() }
                        }
                    }
                }
            }
        }
    }
    private fun LinearLayout.field(label:String, value:String, secret:Boolean=false): EditText {
        return EditText(a).apply {
            hint=label; setText(value); textSize=16f; setTextColor(Color.WHITE); setHintTextColor(0xffc4c9da.toInt())
            isSingleLine=true
            inputType=InputType.TYPE_CLASS_TEXT or (if(secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            isSaveEnabled=false
            this@field.addView(this,LinearLayout.LayoutParams(-1,-2))
        }
    }
    private fun credentials() {
        if (movies) pass = ""
        page("$action to NAS  ·  Sign in","Enter your NAS login. Leave the shared folder blank to browse. Use Compatibility only if your NAS needs SMB 2.1.") {
            val server=field("NAS address  ·  192.168.1.100 or MyNAS",host)
            val name=field("Account username on the NAS",user)
            val password=field("NAS password",pass,true)
            val share=field("Optional shared folder  ·  video",path)
            val mask=password.transformationMethod
            val toggle=a.storageChip("Show password") {}
            toggle.setOnClickListener {
                val reveal=password.transformationMethod!=null
                password.transformationMethod=if(reveal) null else mask
                toggle.text=if(reveal) "Hide password" else "Show password"
                if(reveal) dialog?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            dialog?.setOnDismissListener { password.transformationMethod=mask }
            fun signIn(selected: SmbBrowser.Mode) {
                mode=selected
                host=server.text.toString().trim().removePrefix("smb://").trim('/')
                user=name.text.toString().trim()
                pass=password.text.toString()
                path=share.text.toString().trim().replace('\\','/').trim('/')
                when {
                    !host.matches(Regex("[a-zA-Z0-9_-]+([.][a-zA-Z0-9_-]+)*")) -> server.error="Enter just the NAS name or IP address"
                    user.isBlank() -> name.error="Enter your NAS username"
                    pass.isEmpty() -> password.error="Enter your NAS password"
                    path.isNotEmpty() && path.split('/').any { !valid(it) } -> share.error="Use a shared folder like video/$defaultName"
                    path.isBlank() -> browse("")
                    else -> waitFor("Checking access to $host/$path…", {
                        SmbBrowser.checkShare(host,user,pass,path.substringBefore('/'),path.substringAfter('/',""),mode)
                    },::credentials,NasStep.FOLDERS) { chooseName(path) }
                }
            }
            option("Sign in") { signIn(SmbBrowser.Mode.AUTO) }
            option("Compatibility sign-in  ·  SMB 2.1",0xff6049a6.toInt()) { signIn(SmbBrowser.Mode.SIGNED_21) }
            addView(toggle,LinearLayout.LayoutParams(-1,-2).apply { topMargin=px(6) })
        }
    }
    private fun LinearLayout.alternatives() {
        if (movies) {
            option("Download to USB instead",0xff116659.toInt()) { usb=true; movieDrives() }
            option("Choose device storage",0xff343c50.toInt()) { device() }
            return
        }
        if (a !is RecordingsActivity) return
        option("Record to USB instead",0xff116659.toInt()) { dialog?.dismiss(); RecordingSetup(a,done).start(true) }
        if(!PcRecorder.enabled(a)) option("Choose device storage",0xff343c50.toInt()) { dialog?.dismiss(); a.chooseBuiltInStorage() }
    }
    private fun valid(s:String) = s.isNotBlank() && s!="." && s!=".." && s.none { it in "?#%/\\:" }
    private fun browse(location: String) {
        val share=location.substringBefore('/').ifEmpty { null }
        val folder=location.substringAfter('/',"")
        waitFor("Finding folders on $host…",{ SmbBrowser.listFolders(host,user,pass,share,folder,mode).filter { valid(it.name) } },::credentials, if(share==null) NasStep.SHARES else NasStep.FOLDERS) { entries ->
            if (share==null && entries.isEmpty()) {
                page("No shared folders listed","Enter the name of an existing share. If your NAS has none, its owner must enable a shared folder with write access first.") {
                    option("Enter shared folder") { credentials() }
                    alternatives()
                }
                return@waitFor
            }
            page("$action to NAS  ·  Choose a location",if (share==null) "Pick a shared folder you can save to. You’ll name your folder next." else "$host/$location\nUse this folder or open a subfolder.") {
                if (share!=null) option("Use this location",0xff116659.toInt()) { chooseName(location) }
                entries.forEach { entry -> option(entry.name+"  ›") {
                    if(share==null) chooseName(entry.name) else browse("$location/"+entry.name)
                } }
                if (share!=null) option("Go up one folder",0xff343c50.toInt()) { browse(location.substringBeforeLast('/',"")) }
                option("Edit NAS details",0xff343c50.toInt()) { credentials() }
            }
        }
    }

    private fun chooseName(location:String) {
        val share=location.substringBefore('/')
        val parent=location.substringAfter('/',"")
        page("$action to NAS  ·  Name your folder","Inside $host/$location\nKeep $defaultName or type a name. GreenStreem will create the folder if needed and test it before switching.\n\n"+summary()) {
            val name=field("Folder name",folderName)
            option("Create or use folder",0xff116659.toInt()) {
                val chosen=name.text.toString().trim()
                when {
                    !NasStep.validFolder(chosen) -> name.error="Use a single folder name, like $defaultName"
                    else -> {
                        folderName=chosen
                        val dest=DownloadPrefs.joinPath(parent,chosen)
                        waitFor("Opening $location/$chosen…",{
                            SmbBrowser.ensureRecordingFolder(host,user,pass,share,parent,chosen,mode)
                        },::credentials,NasStep.CREATE) { testAndSave(share,dest) }
                    }
                }
            }
            option("Use $location directly") { testAndSave(share,parent) }
            option("Browse existing folders") { browse(location) }
            option("Choose another share") { browse("") }
            option("Edit NAS details",0xff343c50.toInt()) { credentials() }
        }
    }

    private fun testAndSave(share:String,folder:String) {
        waitFor("Testing a temporary file…",{ SmbBrowser.testRecordingFolder(host,user,pass,share,folder,mode) },::credentials,NasStep.WRITE) {
            if (movies) {
                confirmMovie(MovieFolder.Nas(host, share, folder, user, pass, mode))
                return@waitFor
            }
            val id=mode.prefix+java.util.UUID.randomUUID().toString()
            RecordingLocalFolders.network(a,id).edit().putString(DownloadPrefs.KEY_SMB_SERVER,host)
                .putString(DownloadPrefs.KEY_SMB_SHARE,share).putString(DownloadPrefs.KEY_SMB_FOLDER,folder)
                .putString(DownloadPrefs.KEY_SMB_USERNAME,user).putString(DownloadPrefs.KEY_SMB_PASSWORD,pass).apply()
            save(id=id)
        }
    }
}
