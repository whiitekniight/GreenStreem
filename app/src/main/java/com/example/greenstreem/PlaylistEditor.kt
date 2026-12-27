package com.example.greenstreem

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import retrofit2.awaitResponse

/** A settings target independent of the playlist playing in the guide. */
internal class PlaylistEditor(context: Context, val profile: PlaylistProfile?) {
    val scopeId = PlaylistProfilesManager.groupSettingsId(context, profile)
    private val prefs = context.getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
    val username = profile?.username ?: prefs.getString("username", "").orEmpty()
    val password = profile?.password ?: prefs.getString("password", "").orEmpty()
    private val isM3u = profile?.let { it.username.isBlank() && it.password.isBlank() }
        ?: (prefs.getString("playlist_type", "xtream") == "m3u")
    private val url = profile?.serverUrl ?: prefs.getString(if (isM3u) "m3u_url" else "server_url", "").orEmpty()
    val identity = if (isM3u) "m3u|$url" else "xtream|${url.trimEnd('/')}|$username"
    val service by lazy { if (isM3u) null else XtreamManager.loginService(url) }

    fun heading(heading: String): String = profile?.name?.let { "$heading · $it" } ?: heading

    suspend fun loadLiveGroups(): List<XtreamCategory> {
        if (isM3u) return M3uGroupLoader.loadLiveGroups(url)
        val response = service?.getLiveCategories(username, password)?.awaitResponse()
            ?: error("Playlist is not ready")
        check(response.isSuccessful) { "Could not load groups" }
        return response.body().orEmpty()
    }

    companion object {
        const val EXTRA_PROFILE_ID = "edit_playlist_profile_id"

        fun profile(context: Context, id: String?): PlaylistProfile? =
            PlaylistProfilesManager.loadProfiles(context).firstOrNull { it.id == id }
                ?: PlaylistProfilesManager.getActiveProfile(context)

        fun bindSortingPicker(activity: Activity, selectedId: String?) {
            bindPicker(activity, selectedId) { selected ->
                if (selected.id != selectedId) {
                    activity.intent.putExtra(EXTRA_PROFILE_ID, selected.id)
                    activity.recreate()
                }
            }
        }

        fun bindPicker(activity: Activity, selectedId: String?, onSelected: (PlaylistProfile) -> Unit) {
            val button = activity.findViewById<Button>(R.id.btnEditPlaylist)
            if (BuildConfig.BRANDED_SERVER_LOCKED && PlaylistProfilesManager.loadProfiles(activity).size < 2) {
                button.visibility = View.GONE
                return
            }
            val selected = profile(activity, selectedId)
            button.visibility = if (selected == null) View.GONE else View.VISIBLE
            if (selected == null) return
            button.text = "Edit playlist: ${selected.name} ▾"
            button.backgroundTintList = null
            button.background = AppearanceTheme.settingsCardBackground(activity)
            button.setTextColor(AppearanceTheme.settingsCardTextColor(activity, button.hasFocus()))
            button.setOnFocusChangeListener { _, focused ->
                button.setTextColor(AppearanceTheme.settingsCardTextColor(activity, focused))
            }
            button.setOnClickListener {
                val profiles = PlaylistProfilesManager.loadProfiles(activity)
                if (profiles.isEmpty()) return@setOnClickListener
                val checked = profiles.indexOfFirst { it.id == selected.id }
                AlertDialog.Builder(activity)
                    .setTitle("Choose playlist to edit")
                    .setSingleChoiceItems(profiles.map { it.name }.toTypedArray(), checked) { dialog, which ->
                        dialog.dismiss()
                        onSelected(profiles[which])
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }
}
