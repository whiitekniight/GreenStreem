package com.example.greenstreem

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Handler
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

open class GreenStreemApplication : Application() {
    private var foregroundActivity: java.lang.ref.WeakReference<Activity>? = null
    private val maintenanceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if(key=="dashboard_maintenance") Handler(Looper.getMainLooper()).post { foregroundActivity?.get()?.let { showMaintenance(it) } }
    }
    private fun showMaintenance(activity: Activity) {
        if(activity !is MaintenanceActivity && !activity.isFinishing && getSharedPreferences("iptv_prefs",Context.MODE_PRIVATE).getBoolean("dashboard_maintenance",false)) {
            activity.startActivity(android.content.Intent(activity,MaintenanceActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        }
    }
    override fun onCreate() {
        super.onCreate()
        BrandedServerMigration.apply(this)
        AppearanceTheme.applyLaunchThemeOnce(this)
        getSharedPreferences("iptv_prefs",Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(maintenanceListener)
        CloudBackupScheduler.scheduleAsync(this)
        if (!BuildConfig.PLAY_STORE_BUILD) RecordingSchedule.restore(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity.packageManager.hasSystemFeature("android.software.leanback") ||
                    activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION) {
                    activity.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }
                activity.applyGreenStreemFullscreenSafely()
            }

            override fun onActivityResumed(activity: Activity) {
                PlayBillingManager.refreshPurchases()
                if(!BuildConfig.PLAY_STORE_BUILD && RecordingShareService.enabled(activity) && !RecordingShareService.running) runCatching { RecordingShareService.start(activity) }
                foregroundActivity=java.lang.ref.WeakReference(activity)
                showMaintenance(activity)
                activity.applyGreenStreemFullscreenSafely()
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) { if(foregroundActivity?.get()===activity) foregroundActivity=null }
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}

private fun Activity.applyGreenStreemFullscreenSafely() {
    try {
        val isTv = isGreenStreemTvMode()
        val window = window
        window.decorView.setBackgroundColor(Color.rgb(16,24,32))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (!packageManager.hasSystemFeature("android.software.leanback")) {
            if (this is MainActivity) {
                applyPlayerSystemInsets()
            } else {
                findViewById<View>(android.R.id.content)?.applySafeSystemInsets()
            }
        }
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (isTv) {
            window.applyHiddenSystemBars()
        } else {
            window.showTouchableSystemBars()
            fullscreenHandler.removeCallbacksAndMessages(null)
            fullscreenHandler.postDelayed({ window.applyHiddenSystemBars() }, MOBILE_SYSTEM_BARS_VISIBLE_MS)
        }
    } catch (error: Throwable) {
        Log.w("GreenStreem", "Unable to apply fullscreen window flags", error)
    }
}

private fun Window.showTouchableSystemBars() {
    decorView.systemUiVisibility = (
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        )
    WindowInsetsControllerCompat(this, decorView).show(WindowInsetsCompat.Type.systemBars())
}

internal fun Window.showMobileSystemBarsTemporarily() {
    showTouchableSystemBars()
    fullscreenHandler.removeCallbacksAndMessages(null)
    fullscreenHandler.postDelayed({ applyHiddenSystemBars() }, MOBILE_SYSTEM_BARS_VISIBLE_MS)
}

private fun Window.applyHiddenSystemBars() {
    decorView.systemUiVisibility = (
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        )
    WindowInsetsControllerCompat(this, decorView).hide(WindowInsetsCompat.Type.systemBars())
}

private fun Activity.isGreenStreemTvMode(): Boolean {
    val prefMode = getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
        .getString("ui_mode", "auto")
    return when (prefMode) {
        "tv" -> true
        "mobile" -> false
        else -> {
            val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
            uiMode == Configuration.UI_MODE_TYPE_TELEVISION ||
                packageManager.hasSystemFeature("android.software.leanback")
        }
    }
}

private val fullscreenHandler = Handler(Looper.getMainLooper())
private const val MOBILE_SYSTEM_BARS_VISIBLE_MS = 10_000L

internal fun View.applySafeSystemInsets() {
    if (getTag(com.example.greenstreem.R.id.safe_insets_applied) == true) return
    setTag(com.example.greenstreem.R.id.safe_insets_applied, true)
    val left=paddingLeft; val top=paddingTop; val right=paddingRight; val bottom=paddingBottom
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val safe=insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        view.setPadding(left+safe.left,top+safe.top,right+safe.right,bottom+safe.bottom)
        insets
    }
    androidx.core.view.ViewCompat.requestApplyInsets(this)
}
