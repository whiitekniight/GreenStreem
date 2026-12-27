package com.example.greenstreem

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class ChannelSortingModeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ProFeatureGate.require(this, "Channel sorting is available in GreenStreem Pro.")) return
        setContentView(R.layout.activity_playlist_settings) // Reuse layout

        ScreenBack.install(this)
        val profile = PlaylistEditor.profile(this, intent.getStringExtra(PlaylistEditor.EXTRA_PROFILE_ID))
        val editor = PlaylistEditor(this, profile)
        findViewById<TextView>(R.id.tvPlaylistSettingsTitle).text = "Channel Sorting"
        PlaylistEditor.bindSortingPicker(this, profile?.id)
        val sortKey = PlaylistProfilesManager.scopedKey("sort_mode", editor.scopeId)
        val rvOptions = findViewById<RecyclerView>(R.id.rvPlaylistOptions)
        rvOptions.layoutManager = LinearLayoutManager(this)

        val options = listOf("Default", "Alphabetical", "Numerical", "Manual")
        
        val prefs = getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
        rvOptions.adapter = SimpleSettingsAdapter(options) { selection ->
            prefs.edit().putString(sortKey, selection).apply()
            if (selection == "Manual") {
                startActivity(Intent(this, ManualChannelSortingActivity::class.java)
                    .putExtra(PlaylistEditor.EXTRA_PROFILE_ID, profile?.id))
            } else {
                finish()
            }
        }
    }
}
