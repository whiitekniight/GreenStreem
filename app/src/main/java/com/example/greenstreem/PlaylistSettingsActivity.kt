package com.example.greenstreem

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response

class PlaylistSettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlist_settings)
        ScreenBack.install(this)
        findViewById<TextView>(R.id.tvPlaylistSettingsTitle).text = PlaylistProfilesManager.playlistHeading(this, "Playlist Settings")

        val rvOptions = findViewById<RecyclerView>(R.id.rvPlaylistOptions)
        rvOptions.layoutManager = LinearLayoutManager(this)

        val options = buildList {
            if (!BuildConfig.BRANDED_SERVER_LOCKED) add("Add playlist")
            add("Manage playlists")
            add("Current playlist settings")
            add("Update all playlists")
        }

        rvOptions.adapter = SimpleSettingsAdapter(options) { selection ->
            when (selection) {
                "Add playlist" -> {
                    startActivity(SetupActivity.addPlaylistIntent(this))
                }
                "Manage playlists" -> {
                    startActivity(Intent(this, PlaylistManagerActivity::class.java))
                }
                "Current playlist settings" -> {
                    startActivity(Intent(this, PlaylistProfileSettingsActivity::class.java))
                }
                "Update all playlists" -> {
                    updateAllPlaylistsNow()
                }
            }
        }
    }

    private fun updateAllPlaylistsNow() {
        XtreamManager.initFromPrefs(this)
        val service = XtreamManager.getService()
        if (service == null) {
            Toast.makeText(this, "No active playlist connection", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Updating playlist...", Toast.LENGTH_SHORT).show()
        service.getLiveCategories(XtreamManager.username, XtreamManager.password)
            .enqueue(object : Callback<List<XtreamCategory>> {
                override fun onResponse(call: Call<List<XtreamCategory>>, response: Response<List<XtreamCategory>>) {
                    if (response.isSuccessful) {
                        Toast.makeText(this@PlaylistSettingsActivity, "Playlist update successful", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@PlaylistSettingsActivity, "Playlist update failed", Toast.LENGTH_SHORT).show()
                    }
                }

                override fun onFailure(call: Call<List<XtreamCategory>>, t: Throwable) {
                    Toast.makeText(this@PlaylistSettingsActivity, "Update failed: ${t.message}", Toast.LENGTH_SHORT).show()
                }
            })
    }
}
