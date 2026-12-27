package com.example.greenstreem

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response

class XtreamLoginActivity : AppCompatActivity() {


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_xtream_login)

        val etName = findViewById<EditText>(R.id.etName)
        val etUrl = findViewById<EditText>(R.id.etUrl)
        val etUsername = findViewById<EditText>(R.id.etUsername)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val btnLogin = findViewById<Button>(R.id.btnLogin)
        val progressBar = findViewById<ProgressBar>(R.id.loginProgressBar)
        val editingProfileId = intent.getStringExtra("edit_profile_id")
        val existingProfile = editingProfileId?.let { id ->
            PlaylistProfilesManager.loadProfiles(this).firstOrNull { it.id == id }
        }
        if (editingProfileId != null && existingProfile == null) {
            Toast.makeText(this, "Playlist no longer exists", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val usesCustomServer = BuildConfig.BRANDED_SERVER_LOCKED && (
            existingProfile?.usesCustomServer == true
        )
        val lockServer = BuildConfig.BRANDED_SERVER_LOCKED && !usesCustomServer
        val brandedServerUrl = BuildConfig.BRANDED_SERVER_URL.trim()
        if (usesCustomServer) {
            findViewById<TextView>(R.id.tvTitle).text =
                if (existingProfile == null) "Add custom playlist" else "Edit custom playlist"
            findViewById<TextView>(R.id.tvServerLabel).text = "Server / DNS URL"
        }
        if (lockServer && brandedServerUrl.isNotBlank()) {
            findViewById<View>(R.id.tvNameLabel).visibility = View.GONE
            etName.visibility = View.GONE
            findViewById<View>(R.id.tvServerLabel).visibility = View.GONE
            etUrl.visibility = View.GONE
            etName.setText("GreenStreem")
            etUrl.setText(brandedServerUrl)
        }

        if (existingProfile != null) {
            etName.setText(existingProfile.name)
            etUrl.setText(if (lockServer) brandedServerUrl else existingProfile.serverUrl)
            etUsername.setText(existingProfile.username)
            etPassword.setText(existingProfile.password)
        }

        var pairingRestoreCode = ""
        if (lockServer && existingProfile == null &&
            PlaylistProfilesManager.getActiveProfile(this) == null) {
            BrandedTvPairing(this).show { user, password, restoreCode ->
                pairingRestoreCode = restoreCode
                etUsername.setText(user)
                etPassword.setText(password)
                btnLogin.performClick()
            }
        }

        btnLogin.setOnClickListener {
            val name = etName.text.toString().trim().ifBlank {
                if (usesCustomServer) "Custom playlist" else "GreenStreem"
            }
            val url = if (lockServer) brandedServerUrl else etUrl.text.toString().trim()
            val username = etUsername.text.toString()
            val password = etPassword.text.toString()

            if (url.isEmpty() || username.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, "Please fill in all required fields", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (usesCustomServer && !isValidServerUrl(url)) {
                etUrl.error = "Enter a valid HTTP or HTTPS server URL"
                etUrl.requestFocus()
                return@setOnClickListener
            }

            // Show loading
            progressBar.visibility = View.VISIBLE
            btnLogin.isEnabled = false

            // Keep the active playlist connected until this login succeeds.
            val service = XtreamManager.loginService(url)
            
            if (service == null) {
                progressBar.visibility = View.GONE
                btnLogin.isEnabled = true
                Toast.makeText(this, "Failed to initialize server connection", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            service.login(username, password).enqueue(object : Callback<XtreamLoginResponse> {
                override fun onResponse(call: Call<XtreamLoginResponse>, response: Response<XtreamLoginResponse>) {
                    progressBar.visibility = View.GONE
                    btnLogin.isEnabled = true

                    if (response.isSuccessful && response.body() != null) {
                        val body = response.body()
                        if (body?.userInfo != null && body.userInfo!!.status == "Active") {
                            val restoreCode = pairingRestoreCode
                            pairingRestoreCode = ""
                            lifecycleScope.launch {
                                btnLogin.isEnabled = false
                                progressBar.visibility = View.VISIBLE
                                if (restoreCode.isNotBlank()) {
                                    val restored = CloudBackupManager.connect(this@XtreamLoginActivity, restoreCode, holdUploads = true)
                                        .mapCatching { connection ->
                                            if (connection.hasBackup) {
                                                val backup = CloudBackupManager.downloadAndDecrypt(this@XtreamLoginActivity).getOrThrow()
                                                SettingsBackupManager.restoreBackupText(this@XtreamLoginActivity, backup).getOrThrow()
                                            }
                                            connection.hasBackup
                                        }
                                    restored.onSuccess { hadBackup ->
                                        CloudBackupManager.resumeUploads(this@XtreamLoginActivity)
                                        val message = if (hadBackup) "Cloud backup restored" else "Restore Code linked"
                                        Toast.makeText(this@XtreamLoginActivity, message, Toast.LENGTH_LONG).show()
                                    }.onFailure { error ->
                                        Toast.makeText(this@XtreamLoginActivity, "Service connected. Cloud restore failed: ${error.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                                saveCredentials(
                                    name, url, username, password, existingProfile, usesCustomServer,
                                    reuseProfile = restoreCode.isNotBlank()
                                )
                                val intent = Intent(this@XtreamLoginActivity, MainActivity::class.java)
                                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                                startActivity(intent)
                                finish()
                            }
                        } else {
                            Toast.makeText(this@XtreamLoginActivity, "Account is not active or invalid response", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(this@XtreamLoginActivity, "Invalid credentials or server error", Toast.LENGTH_SHORT).show()
                    }
                }

                override fun onFailure(call: Call<XtreamLoginResponse>, t: Throwable) {
                    progressBar.visibility = View.GONE
                    btnLogin.isEnabled = true
                    Toast.makeText(this@XtreamLoginActivity, "Connection failed: ${t.message}", Toast.LENGTH_SHORT).show()
                }
            })
        }
    }

    private fun isValidServerUrl(url: String): Boolean {
        val address = if ("://" in url) url else "http://$url"
        val parsed = address.toHttpUrlOrNull() ?: return false
        return parsed.username.isEmpty() && parsed.password.isEmpty() &&
            parsed.query == null && parsed.fragment == null
    }

    private fun saveCredentials(
        name: String, url: String, user: String, pass: String, existing: PlaylistProfile?,
        usesCustomServer: Boolean, reuseProfile: Boolean
    ) {
        val restored = if (reuseProfile) {
            PlaylistProfilesManager.loadProfiles(this).firstOrNull {
                !it.usesCustomServer && it.username.equals(user, ignoreCase = true)
            }
        } else null
        val profile = existing ?: restored ?: PlaylistProfilesManager.createProfile(
            name, url, user, pass, usesCustomServer
        )
        profile.name = if (name.isBlank()) "Playlist" else name
        profile.serverUrl = url
        profile.username = user
        profile.password = pass
        PlaylistProfilesManager.upsertProfileAndActivate(this, profile)
        getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("playlist_type", "xtream")
            .remove("last_category_id_live")
            .remove("last_category_pos_live")
            .remove("last_category_id")
            .remove("last_channel_id")
            .remove("last_playback_channel_id")
            .remove("last_playback_live_category_id")
            .remove("m3u_url")
            .apply()
    }

}
