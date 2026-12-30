package com.example.greenstreem

import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.ensureActive
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String
)

object AppUpdater {
    private const val PREFS = "iptv_prefs"
    private const val KEY_UPDATER_AUTO_CHECK = "updater_auto_check"
    private const val KEY_DISMISSED_UPDATE_VERSION_CODE = "last_seen_update_version_code"
    private const val DEFAULT_UPDATE_FEED_URL =
        "https://raw.githubusercontent.com/whiitekniight/GreenStreem/main/updates/update.json"

    suspend fun maybeAutoCheck(activity: FragmentActivity) {
        if (BuildConfig.PLAY_STORE_BUILD) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_UPDATER_AUTO_CHECK, true)) return
        checkForUpdates(activity, manual = false)
    }

    suspend fun checkForUpdates(activity: FragmentActivity, manual: Boolean) {
        if (BuildConfig.PLAY_STORE_BUILD) {
            if (manual) Toast.makeText(activity, "Updates are handled by Google Play", Toast.LENGTH_SHORT).show()
            return
        }
        val feedUrl = DEFAULT_UPDATE_FEED_URL
        if (feedUrl.isBlank()) {
            if (manual) Toast.makeText(activity, "Update feed is unavailable", Toast.LENGTH_SHORT).show()
            return
        }

        if (checking || downloading) return
        checking = true
        val info = try { fetchUpdateInfo(feedUrl) } finally { checking = false }
        if (activity.isFinishing || activity.isDestroyed ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (info == null) {
            if (manual) retry(activity, "Couldn't check for updates. Check your connection.") {
                checkForUpdates(activity, manual = true)
            }
            return
        }

        val currentCode = appVersionCode(activity)
        if (info.versionCode <= currentCode) {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_DISMISSED_UPDATE_VERSION_CODE)
                .apply()
            if (manual) Toast.makeText(activity, "App is up to date", Toast.LENGTH_SHORT).show()
            return
        }

        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dismissedVersion = prefs.getInt(KEY_DISMISSED_UPDATE_VERSION_CODE, -1)
        if (!manual && dismissedVersion == info.versionCode) {
            return
        }

        withContext(Dispatchers.Main) {
            android.app.AlertDialog.Builder(activity)
                .setTitle("Update available")
                .setMessage("Version ${info.versionName} is available.\n\n${info.notes}")
                .setPositiveButton("Update") { _, _ ->
                    prefs.edit().remove(KEY_DISMISSED_UPDATE_VERSION_CODE).apply()
                    activity.lifecycleScope.launch {
                        downloadAndInstall(activity, info)
                    }
                }
                .setNegativeButton("Later") { _, _ ->
                    prefs.edit().putInt(KEY_DISMISSED_UPDATE_VERSION_CODE, info.versionCode).apply()
                }
                .show()
        }
    }

    private suspend fun fetchUpdateInfo(feedUrl: String): AppUpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val raw = URL(feedUrl).openConnection().apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                useCaches = false
            }.getInputStream().bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            AppUpdateInfo(
                versionCode = json.optInt("versionCode", 0),
                versionName = json.optString("versionName", ""),
                apkUrl = json.optString("apkUrl", ""),
                notes = json.optString("notes", "")
            )
        }.getOrNull()
    }

    private suspend fun <T> Lifecycle.withResumed(action: () -> T): T {
        // Calls run on the main thread in the activity's lifecycleScope.
        while (currentState != Lifecycle.State.RESUMED) {
            if (currentState == Lifecycle.State.DESTROYED) throw CancellationException()
            delay(200L)
        }
        return action()
    }

    private var downloading = false
    private var checking = false

    private fun retry(activity: FragmentActivity, message: String, action: suspend () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle("Update interrupted")
            .setMessage(message)
            .setPositiveButton("Retry") { _, _ -> activity.lifecycleScope.launch { action() } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openUpdateScreen(activity: FragmentActivity, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        if (activity is MainActivity) activity.launchUpdateScreen(intent)
        else activity.startActivity(intent)
    }

    private suspend fun downloadAndInstall(activity: FragmentActivity, info: AppUpdateInfo) {
        if (downloading) return
        downloading = true
        var failure = "Allow GreenStreem to install updates, then try again."
        try {
            if (!ensureInstallPermission(activity)) {
                activity.lifecycle.withResumed {
                    retry(activity, failure) { downloadAndInstall(activity, info) }
                }
                return
            }
            failure = "Couldn't download or verify the update. Check your connection and available storage."
            val apk = download(activity, info) ?: return
            failure = "Couldn't open the Android installer. Please try again."
            activity.lifecycle.withResumed {
                val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                val installer = if (view.resolveActivity(activity.packageManager) != null) view
                    else Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                installer.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                openUpdateScreen(activity, installer)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("AppUpdater", "Update failed: ${error.javaClass.simpleName}")
            activity.lifecycle.withResumed {
                retry(activity, failure) { downloadAndInstall(activity, info) }
            }
        } finally {
            downloading = false
        }
    }

    private suspend fun download(activity: FragmentActivity, info: AppUpdateInfo): File? = supervisorScope {
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        val label = TextView(activity).apply {
            text = "Connecting…"
            textSize = 16f
        }
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            addView(label)
            addView(bar, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Downloading GreenStreem ${info.versionName}")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .create()
        val target = File(activity.cacheDir, "greenstreem-update.apk")
        val work = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("Accept-Encoding", "identity")
            }
            try {
                check(connection.responseCode == HttpURLConnection.HTTP_OK)
                val size = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        var bytes = 0L
                        var last = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            bytes += n
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - last >= 100 || bytes == size) {
                                last = now
                                withContext(Dispatchers.Main) {
                                    if (size > 0) {
                                        bar.isIndeterminate = false
                                        bar.progress = (bytes * 100 / size).coerceIn(0, 100).toInt()
                                        label.text = "Downloading · ${bar.progress}%"
                                    } else {
                                        label.text = "Downloaded ${bytes / 1024} KB"
                                    }
                                }
                            }
                        }
                        check(size < 0 || bytes == size)
                    }
                }
                withContext(Dispatchers.Main) { label.text = "Verifying update…" }
                check(target.length() >= 100_000 && isLikelyApk(target))
                validateDownloadedApk(activity, target, info)
                target
            } finally {
                connection.disconnect()
            }
        }
        dialog.setOnCancelListener { work.cancel() }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { dialog.cancel() }
        }
        try {
            activity.lifecycle.withResumed { dialog.show() }
            work.await()
        } catch (cancelled: CancellationException) {
            ensureActive()
            null
        } finally {
            dialog.dismiss()
        }
    }

    private fun isLikelyApk(file: File): Boolean {
        return runCatching {
            BufferedInputStream(file.inputStream()).use { input ->
                val b1 = input.read()
                val b2 = input.read()
                b1 == 'P'.code && b2 == 'K'.code
            }
        }.getOrDefault(false)
    }

    private fun appVersionCode(context: Context): Int {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode.toInt() else pkg.versionCode
    }

    private fun canInstallPackages(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
    }

    private fun validateDownloadedApk(context: Context, apkFile: File, info: AppUpdateInfo) {
        val pkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        } ?: error("Downloaded APK could not be read")

        if (pkg.packageName != context.packageName) {
            error("Downloaded APK is ${pkg.packageName}, expected ${context.packageName}")
        }
        if (packageVersionCode(pkg) <= appVersionCode(context)) {
            error("Downloaded APK is not newer")
        }
        if (info.versionCode > 0 && packageVersionCode(pkg) != info.versionCode) {
            error("Downloaded APK version does not match update feed")
        }
    }

    private suspend fun ensureInstallPermission(activity: FragmentActivity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || canInstallPackages(activity)) return true

        val opened = withContext(Dispatchers.Main) {
            val packageUri = Uri.parse("package:${activity.packageName}")
            val candidates = listOf(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri),
                Intent(Settings.ACTION_SECURITY_SETTINGS),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
                Intent(Settings.ACTION_SETTINGS)
            )
            val settingsIntent = candidates.firstOrNull { candidate ->
                candidate.resolveActivity(activity.packageManager) != null
            }
            if (settingsIntent == null) {
                Toast.makeText(activity, "Could not open Install unknown apps settings", Toast.LENGTH_LONG).show()
                false
            } else {
                runCatching { openUpdateScreen(activity, settingsIntent) }
                    .onSuccess {
                        Toast.makeText(
                            activity,
                            "Turn on Allow from this source, then press Back. The update will continue.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    .onFailure { error ->
                        Toast.makeText(activity, "Could not open settings: ${error.message}", Toast.LENGTH_LONG).show()
                    }
                    .isSuccess
            }
        }
        if (!opened) return false

        // Wait for the user to return before starting the download or showing Retry.
        delay(350L)
        return activity.lifecycle.withResumed { canInstallPackages(activity) }
    }

    private fun packageVersionCode(pkg: PackageInfo): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode.toInt() else {
            @Suppress("DEPRECATION")
            pkg.versionCode
        }
    }
}
