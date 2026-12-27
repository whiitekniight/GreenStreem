package com.example.greenstreem

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Window
import android.widget.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

internal class RecordingSetup(private val a: RecordingsActivity, private val done: () -> Unit) {
    private fun px(n: Int) = (a.resources.displayMetrics.density*n).toInt()
    private val prefs get() = a.getSharedPreferences(DownloadPrefs.PREFS_NAME,0)
    private var dialog: Dialog? = null
    private var host = ""
    private var user = ""
    private var pass = ""
    private var path = ""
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
        root.getChildAt(2)?.requestFocus()
    }
    private fun LinearLayout.option(text: String, color: Int = if(usb) 0xff116659.toInt() else 0xff344fa8.toInt(), click: () -> Unit) {
        addView(a.chip(text, tint=color, action=click), LinearLayout.LayoutParams(-1,-2).apply { topMargin=px(6) })
    }
    private fun <T> waitFor(message: String, work: () -> T, retry: () -> Unit, success: (T) -> Unit) {
        page("Checking storage",message) {}
        val current = dialog
        a.lifecycleScope.launch {
            val result=withContext(Dispatchers.IO) { runCatching(work) }
            if (current !== dialog || current?.isShowing != true) return@launch
            result.onSuccess(success).onFailure {
                page("Couldn't use this folder", if (usb) "Check that the drive is connected and writable." else
                    "Check the NAS address, shared folder and login. Make sure file sharing (SMB) is on and your login can create and delete files.") {
                    option(if(usb) "Check again" else "Check details",click=retry)
                }
            }
        }
    }
    fun start(removable: Boolean) {
        usb=removable
        previous=RecordingLocalFolders.destination(a) ?: "No folder selected"
        if (usb) drives() else credentials()
    }
    private fun summary()="Current destination · $previous\nOnly new recordings will switch. Existing schedules and files stay where they are."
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
        page("Record to NAS  ·  1 of 3","Connect to the same network as your NAS. Enter its local address and NAS login. Leave the folder blank to browse.") {
            val server=field("NAS address  ·  192.168.1.100 or MyNAS",host)
            val name=field("NAS username",user)
            val password=field("NAS password",pass,true)
            val share=field("Optional folder  ·  video/Recordings",path)
            option("Find folders") {
                host=server.text.toString().trim().removePrefix("smb://").trim('/')
                user=name.text.toString().trim()
                pass=password.text.toString()
                path=share.text.toString().trim().replace('\\','/').trim('/')
                when {
                    !host.matches(Regex("[a-zA-Z0-9_-]+([.][a-zA-Z0-9_-]+)*")) -> server.error="Enter just the NAS name or IP address"
                    user.isBlank() -> name.error="Enter your NAS username"
                    path.isNotEmpty() && path.split('/').any { !valid(it) } -> share.error="Use a shared folder like video/Recordings"
                    else -> browse(path)
                }
            }
        }
    }
    private fun valid(s:String) = s.isNotBlank() && s!="." && s!=".." && s.none { it in "?#%/\\:" }
    private fun browse(location: String) {
        val share=location.substringBefore('/').ifEmpty { null }
        val folder=location.substringAfter('/',"")
        waitFor("Finding folders on $host…",{ SmbBrowser.listFolders(host,user,pass,share,folder).filter { valid(it.name) } },::credentials) { entries ->
            page("Record to NAS  ·  2 of 3",if (share==null) "Choose a shared folder on $host." else "$host/$location\nChoose this folder or open a subfolder.") {
                if (share!=null) option("Use this folder",0xff116659.toInt()) {
                    page("Record to NAS  ·  3 of 3","$host/$location\n\n"+summary()+"\n\nGreenStreem will write and remove a temporary test file. Keep this device and the NAS awake when recording.") {
                        option("Test and use this folder") {
                            waitFor("Checking write access…",{ SmbBrowser.testRecordingFolder(host,user,pass,share,folder) },::credentials) {
                                val id=java.util.UUID.randomUUID().toString()
                                RecordingLocalFolders.network(a,id).edit().putString(DownloadPrefs.KEY_SMB_SERVER,host)
                                    .putString(DownloadPrefs.KEY_SMB_SHARE,share).putString(DownloadPrefs.KEY_SMB_FOLDER,folder)
                                    .putString(DownloadPrefs.KEY_SMB_USERNAME,user).putString(DownloadPrefs.KEY_SMB_PASSWORD,pass).apply()
                                save(id=id)
                            }
                        }
                        option("Choose another folder") { browse(location) }
                    }
                }
                if (share!=null) option("Go up one folder",0xff343c50.toInt()) { browse(location.substringBeforeLast('/',"")) }
                option("Edit NAS details",0xff343c50.toInt()) { credentials() }
                entries.forEach { entry -> option(entry.name+"  ›") { browse((location+"/"+entry.name).trim('/')) } }
            }
        }
    }
}
