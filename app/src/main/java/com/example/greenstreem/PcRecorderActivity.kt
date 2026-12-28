package com.example.greenstreem

import android.os.Bundle
import android.graphics.Color
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PcRecorderActivity: AppCompatActivity() {
    private lateinit var root: LinearLayout
    private var player: androidx.media3.exoplayer.ExoPlayer?=null
    private var generation=0
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if(!ProFeatureGate.require(this,"GreenStreem Server recording is available in GreenStreem Pro.")) return
        onBackPressedDispatcher.addCallback(this,object: androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if(player!=null) { player?.release();player=null;home() } else finish() }
        })
        home()
    }
    private fun text(value: String,size: Float=17f) { root.addView(TextView(this).apply { text=value;textSize=size;setTextColor(Color.WHITE);setPadding(0,8,0,14) }) }
    private fun button(label: String,action: ()->Unit) {
        root.addView(Button(this).apply {
            text=label;isAllCaps=false;textSize=16f;setTextColor(Color.WHITE);backgroundTintList=null
            background=AppearanceTheme.buttonBackground(this@PcRecorderActivity);setOnClickListener { action() }
        },LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=(12*resources.displayMetrics.density).toInt() })
    }
    private fun message(value: String)=Toast.makeText(this,value,Toast.LENGTH_LONG).show()
    private fun home() {
        val current=++generation
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(24,20,24,20);setBackgroundColor(0xff101820.toInt()) }
        setContentView(ScrollView(this).apply { addView(root) });ScreenBack.install(this)
        text("GreenStreem Client",26f)
        if(!PcRecorder.connected(this)) {
            text("On your computer, type this address into your browser", 16f)
            root.addView(TextView(this).apply {
                text = "greenstreemlabs.com"
                textSize = 23f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(AppearanceTheme.accentColor(this@PcRecorderActivity))
                setPadding(0, 0, 0, 14)
            })
            text("Scroll down to GreenStreem Server for Windows or Linux. Download and run it on your computer, then choose Find GreenStreem Server here.", 16f)
            text("Keep the computer on and connected to the same home network.", 15f)
            button("Find GreenStreem Server") {
                lifecycleScope.launch {
                    runCatching { PcRecorder.discover() }.onSuccess { peers ->
                        if(peers.isEmpty()) { message("No GreenStreem Server found. Check that it is running and allowed on the PC's private network, or enter its address.");return@onSuccess }
                        AlertDialog.Builder(this@PcRecorderActivity).setTitle("Choose GreenStreem Server").setItems(peers.map { "${it.first} · ${it.second}" }.toTypedArray()) { _,index -> connect(peers[index].second) }.show()
                    }.onFailure { message("Could not search this network; enter the PC address instead") }
                }
            }
            button("Enter server address") { connect("") }
            return
        }
        text("Connect this GreenStreem app to a GreenStreem Server on your home network. The server records to its chosen local, USB or NAS folder. Keep that computer on and GreenStreem Server running; this device can be off after it confirms your schedule.")
        text("Connected to ${PcRecorder.address(this)}")
        button(if(PcRecorder.enabled(this)) "Recording destination: GreenStreem Server" else "Recording destination: this device") {
            AlertDialog.Builder(this).setTitle("Record using").setItems(arrayOf("GreenStreem Server — this device can be off","This device — local / USB / NAS")) { _,index -> PcRecorder.setEnabled(this,index==0);home() }.show()
        }
        button("Refresh recordings") { home() }
        button("Disconnect this device from PC") {
            AlertDialog.Builder(this).setTitle("Disconnect from GreenStreem Server?").setMessage("Existing server schedules will keep running. Reconnect to see or manage them.")
                .setNegativeButton("Keep",null).setPositiveButton("Disconnect") { _,_ -> PcRecorder.forget(this);home() }.show()
        }
        val status=TextView(this).apply { text="Loading server recordings...";setTextColor(Color.LTGRAY) };root.addView(status)
        lifecycleScope.launch {
            runCatching { PcRecorder.jobs(this@PcRecorderActivity) }.onSuccess { result ->
                if(current!=generation || isFinishing)return@onSuccess
                status.text="GreenStreem Server saves to: ${result.optString("folder")}"
                val jobs=result.getJSONArray("jobs")
                if(jobs.length()==0) text("No server recordings yet. Hold a program in the guide and choose Schedule recording.")
                for(index in 0 until jobs.length()) {
                    val job=jobs.getJSONObject(index)
                    button("${job.getString("title")} · ${job.getString("channel")}\n${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(job.getLong("start")))} · ${job.getString("state")}") { actions(job) }
                }
            }.onFailure { if(current==generation) status.text="GreenStreem Server is unavailable. Check that the computer and server are running on the same network." }
        }
    }
    private fun connect(initial: String) {
        val fields=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(24,12,24,12) }
        val address=EditText(this).apply { hint="Server address, e.g. 192.168.1.10:8791";setText(initial);inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val code=EditText(this).apply { hint="Code shown in GreenStreem Server";inputType=android.text.InputType.TYPE_CLASS_NUMBER }
        fields.addView(address);fields.addView(code)
        val dialog=AlertDialog.Builder(this).setTitle("Connect GreenStreem Server").setMessage("On the server computer, click Connect a device. Enter its one-time code here.").setView(fields).setNegativeButton("Cancel",null).setPositiveButton("Connect",null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
            lifecycleScope.launch {
                runCatching { PcRecorder.connect(this@PcRecorderActivity,address.text.toString(),code.text.toString()) }
                    .onSuccess { dialog.dismiss();home() }.onFailure { message(it.message ?: "Could not connect to GreenStreem Server");dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true }
            }
        } };dialog.show()
    }
    private fun actions(job: JSONObject) {
        val active=job.getString("state") in listOf("Scheduled","Recording")
        val choices=mutableListOf<String>().apply {
            if(!active && job.optLong("bytes")>0) add("Play recording")
            if(active || job.optInt("weekly")==1) add("Stop / cancel recording")
            if(!active && job.optInt("weekly")!=1) add("Delete recording")
            add("Recording details")
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle(job.getString("title")).setItems(choices) { _,index ->
            when(choices[index]) {
                "Recording details" -> AlertDialog.Builder(this).setTitle(job.getString("title"))
                    .setMessage("${job.optString("state")} · ${job.optLong("bytes")} bytes\n${job.optString("detail").ifBlank { "No recording errors reported" }}").setPositiveButton("OK",null).show()
                "Play recording" -> play(job)
                else -> AlertDialog.Builder(this).setTitle(choices[index]+"?").setMessage(if(choices[index].startsWith("Stop")) "The recorder will stop this schedule and its weekly repeats." else "This permanently deletes the saved file from the PC's recording folder.")
                    .setNegativeButton("Keep",null).setPositiveButton("Confirm") { _,_ -> lifecycleScope.launch {
                        runCatching { if(choices[index].startsWith("Stop")) PcRecorder.cancel(this@PcRecorderActivity,job.getString("id")) else PcRecorder.delete(this@PcRecorderActivity,job.getString("id")) }
                            .onSuccess { home() }.onFailure { message(it.message ?: "GreenStreem Server is unavailable") }
                    } }.show()
            }
        }.show()
    }
    private fun play(job: JSONObject) {
        generation++
        val view=androidx.media3.ui.PlayerView(this)
        val http=androidx.media3.datasource.DefaultHttpDataSource.Factory().setDefaultRequestProperties(mapOf("Authorization" to "Bearer ${PcRecorder.token(this)}"))
        player=androidx.media3.exoplayer.ExoPlayer.Builder(this).build().also {
            view.player=it
            it.addListener(object: androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { message("Cannot replay: check GreenStreem Server and its recording drive") }
            })
            it.setMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(http).createMediaSource(androidx.media3.common.MediaItem.fromUri("${PcRecorder.address(this)}/v1/jobs/${job.getString("id")}/content")))
            it.prepare();it.play()
        }
        setContentView(view)
    }
    override fun onStop() { player?.release();player=null;super.onStop() }
    override fun onResume() { super.onResume();if(::root.isInitialized && player==null)home() }
}
