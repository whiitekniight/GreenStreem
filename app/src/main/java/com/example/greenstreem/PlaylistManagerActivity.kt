package com.example.greenstreem

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class PlaylistManagerActivity : AppCompatActivity() {

    private lateinit var rvOptions: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlist_settings)
        rvOptions = findViewById(R.id.rvPlaylistOptions)
        rvOptions.layoutManager = LinearLayoutManager(this)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val profiles = PlaylistProfilesManager.loadProfiles(this)

        val activeId = PlaylistProfilesManager.getActiveProfile(this)?.id
        val labels = mutableListOf<String>()
        if (!BuildConfig.BRANDED_SERVER_LOCKED) labels.add("Add playlist")
        val profileStart = labels.size
        labels += profiles.map { profile ->
            val enabled = if (profile.enabled) "" else " [Disabled]"
            val active = if (profile.id == activeId) " (Active)" else ""
            "${profile.name}$active$enabled"
        }

        rvOptions.adapter = SimpleSettingsAdapter(labels, showSettingsState = false) { index ->
            if (index < profileStart) {
                startActivity(SetupActivity.addPlaylistIntent(this))
            } else {
                showProfileActions(profiles[index - profileStart])
            }
        }
    }

    private fun showProfileActions(profile: PlaylistProfile) {
        val options = buildList {
            if (BuildConfig.BRANDED_SERVER_LOCKED) add("Rename playlist")
            add("Edit credentials")
            add("Delete playlist")
        }
        AlertDialog.Builder(this)
            .setTitle(profile.name)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Rename playlist" -> showRenameDialog(profile)
                    "Edit credentials" -> {
                        startActivity(
                            Intent(this, XtreamLoginActivity::class.java)
                                .putExtra("edit_profile_id", profile.id)
                        )
                    }
                    "Delete playlist" -> confirmDelete(profile)
                }
            }
            .show()
    }

    private fun showRenameDialog(profile: PlaylistProfile) {
        val input = EditText(this).apply {
            setSingleLine(true)
            setText(profile.name)
            selectAll()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Playlist name")
            .setView(input)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            if (name.isBlank()) {
                input.error = "Enter a playlist name"
                return@setOnClickListener
            }

            PlaylistProfilesManager.renameProfile(this, profile.id, name)
            dialog.dismiss()
            render()
        }
    }

    private fun confirmDelete(profile: PlaylistProfile) {
        AlertDialog.Builder(this)
            .setTitle("Delete playlist?")
            .setMessage("All channels from \"${profile.name}\" will be removed from active use.")
            .setPositiveButton("Delete") { _, _ ->
                PlaylistProfilesManager.deleteProfile(this, profile.id)
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
