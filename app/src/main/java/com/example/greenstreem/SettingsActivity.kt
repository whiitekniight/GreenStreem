package com.example.greenstreem

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.EditText
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.core.view.doOnNextLayout
import kotlinx.coroutines.launch
import java.security.MessageDigest

class SettingsActivity : AppCompatActivity() {

    private lateinit var tvDetailTitle: TextView
    private lateinit var tvDetailDesc: TextView
    private lateinit var ivDetailIcon: ImageView
    private lateinit var rvSubOptions: RecyclerView
    private val prefs by lazy { getSharedPreferences("iptv_prefs", MODE_PRIVATE) }

    private val settingsList by lazy {
        buildList {
            add(SettingItem("Playlists", "Manage playlists and login sources.", R.drawable.gs_list_video, 0xff58cbff.toInt()))
            add(SettingItem("Restore Code", "Optional: enter the code given by your provider to back up or restore this app.", R.drawable.gs_cloud_download, 0xffa58bff.toInt()))
            add(SettingItem("TV Guide", proAwareDescription("EPG sources, update behavior, and display options.", "Pro: EPG sources, update behavior, and display options."), R.drawable.gs_calendar_days, 0xffffb45e.toInt()))
            add(SettingItem("Playback", proAwareDescription("Player behavior, startup, and stream options.", "Pro: playback behavior, startup, and stream options."), R.drawable.gs_circle_play, 0xffff779d.toInt()))
            if (BuildConfig.BRANDED_SERVER_LOCKED) {
                add(SettingItem("VPN", "Open your VPN app and check your connection.", R.drawable.gs_shield_check, 0xff55e8c7.toInt()))
                add(SettingItem("Real-Debrid", "Connect and browse movie and episode sources.", R.drawable.gs_link, 0xffb695ff.toInt()))
            }
            add(SettingItem("Downloads", proAwareDescription("Save movies to this device, a USB drive or a NAS.", "Pro: movie downloads and network storage."), R.drawable.gs_download, 0xff70b9ff.toInt()))
            add(SettingItem("General", proAwareDescription("Core app behavior and global options.", "Pro: startup, clock, panel, and global options."), R.drawable.gs_sliders_horizontal, 0xffffbb5c.toInt()))
            add(SettingItem("Appearance", proAwareDescription("Theme and layout preferences.", "Pro: themes, colors, layout density, and channel-name cleanup."), R.drawable.gs_palette, 0xffe49bff.toInt()))
            add(SettingItem("Remote Control", proAwareDescription("Remote keys and navigation behavior.", "Pro: remote key customization and navigation behavior."), R.drawable.gs_gamepad_2, 0xff56dacd.toInt()))
            add(SettingItem("Parental Control", proAwareDescription("PIN and content restrictions.", "Pro: PIN and content restrictions."), R.drawable.gs_lock_keyhole, 0xffff89ac.toInt()))
            add(SettingItem("Channel Sorting", proAwareDescription("Choose and configure channel sort mode.", "Pro: alphabetical, numerical, and manual channel sorting."), R.drawable.gs_arrow_down_wide_narrow, 0xff65caff.toInt()))
            add(SettingItem("Group Sorting", proAwareDescription("Reorder channel groups.", "Pro: reorder channel groups."), R.drawable.gs_layers, 0xffc8a4ff.toInt()))
            add(SettingItem("Manage Groups", proAwareDescription("Hide or show channel groups.", "Pro: hide, show, and manage channel groups."), R.drawable.gs_folder_tree, 0xffffba63.toInt()))
            if (BuildConfig.PLAY_STORE_BUILD && !ProEntitlement.isProUnlocked(this@SettingsActivity)) {
                add(SettingItem("Unlock Pro", "Unlock sorting, group management, and advanced EPG controls.", R.drawable.gs_crown, 0xffffdb78.toInt()))
            }
            if (BuildConfig.PLAY_STORE_BUILD) {
                add(SettingItem("Redeem promo code", "Use a Google Play giveaway code to unlock Pro.", R.drawable.gs_ticket, 0xff6ae9b9.toInt()))
            }
            if (!BuildConfig.PLAY_STORE_BUILD) {
                add(SettingItem("Updates", "Check for new GreenStreem versions.", R.drawable.gs_refresh_cw, 0xff55caff.toInt()))
            }
            add(SettingItem("Maintenance", "Backup, restore, and maintenance tools.", R.drawable.gs_wrench, 0xffffa36d.toInt()))
            add(SettingItem("About", "Version, release notes, support, and licenses.", R.drawable.gs_info, 0xff8dbfff.toInt()))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayBillingManager.start(this)
        if (shouldRequestSettingsPin() && !settingsUnlocked) {
            promptForSettingsPin()
            return
        }
        setContentView(R.layout.activity_settings)
        ScreenBack.install(this)

        val accent = AppearanceTheme.accentColor(this)
        findViewById<TextView>(R.id.tvSettingsListHeader)?.setTextColor(accent)
        findViewById<TextView>(R.id.tvSettingsDetailHeader)?.setTextColor(accent)
        findViewById<View>(R.id.settingsPaneDivider)?.setBackgroundColor(accent)

        tvDetailTitle = findViewById(R.id.tvSettingDetailTitle)
        tvDetailDesc = findViewById(R.id.tvSettingDetailDesc)
        ivDetailIcon = findViewById(R.id.ivSettingIconLarge)
        rvSubOptions = findViewById(R.id.rvSubOptions)

        val rvOptions = findViewById<RecyclerView>(R.id.rvSettingsOptions)
        rvOptions.layoutManager = LinearLayoutManager(this)
        rvOptions.itemAnimator = null
        
        rvOptions.adapter = SettingsAdapter(
            settingsList,
            onFocused = { position ->
                rvOptions.post {
                    val adapter = rvOptions.adapter ?: return@post
                    if (position !in 0 until adapter.itemCount) return@post
                    val layout = rvOptions.layoutManager as? LinearLayoutManager ?: return@post
                    val row = rvOptions.findViewHolderForAdapterPosition(position)?.itemView ?: return@post
                    if (!row.hasFocus()) return@post
                    val itemHeight = row.height
                    val offset = ((rvOptions.height - itemHeight) / 2).coerceAtLeast(0)
                    layout.scrollToPositionWithOffset(position, offset)
                }
            }
        ) { item ->
            when (item.title) {
                "Playlists" -> startActivity(Intent(this, PlaylistSettingsActivity::class.java))
                "Restore Code" -> startActivity(Intent(this, BackupRestoreActivity::class.java))

                "TV Guide" -> openProFeature("TV Guide settings are available in GreenStreem Pro.") {
                    openAdvanced(AdvancedSettingsActivity.Section.EPG.id)
                }
                "General" -> openProFeature("General customization settings are available in GreenStreem Pro.") {
                    openAdvanced(AdvancedSettingsActivity.Section.GENERAL.id)
                }
                "Playback" -> openProFeature("Playback settings are available in GreenStreem Pro.") {
                    startActivity(Intent(this, PlaybackSettingsActivity::class.java))
                }
                "Downloads" -> openProFeature("Downloads and network storage are available in GreenStreem Pro.") {
                    startActivity(Intent(this, DownloadSettingsActivity::class.java))
                }
                "Channel Sorting" -> openProFeature("Channel sorting is available in GreenStreem Pro.") {
                    startActivity(Intent(this, ChannelSortingModeActivity::class.java))
                }
                "Group Sorting" -> openProFeature("Group sorting is available in GreenStreem Pro.") {
                    startActivity(Intent(this, GroupSortingActivity::class.java))
                }
                "Appearance" -> openProFeature("Appearance customization is available in GreenStreem Pro.") {
                    openAdvanced(AdvancedSettingsActivity.Section.APPEARANCE.id)
                }
                "Remote Control" -> openProFeature("Remote control customization is available in GreenStreem Pro.") {
                    openAdvanced(AdvancedSettingsActivity.Section.REMOTE_CONTROL.id)
                }
                "Parental Control" -> openProFeature("Parental controls are available in GreenStreem Pro.") {
                    openAdvanced(AdvancedSettingsActivity.Section.PARENTAL_CONTROL.id)
                }
                "Manage Groups" -> openProFeature("Group management is available in GreenStreem Pro.") {
                    startActivity(Intent(this, ManageGroupsActivity::class.java))
                }
                "Updates" -> lifecycleScope.launch {
                    AppUpdater.checkForUpdates(this@SettingsActivity, manual = true)
                }
                "Unlock Pro" -> PlayBillingManager.launchProUnlock(this)
                "Redeem promo code" -> PlayBillingManager.redeemPromoCode(this)
                "Maintenance" -> openProFeature("Maintenance tools are available in GreenStreem Pro.") {
                    openAdvanced(AdvancedSettingsActivity.Section.OTHER.id)
                }
                "About" -> openAdvanced(AdvancedSettingsActivity.Section.ABOUT.id)
                else -> if (BuildConfig.BRANDED_SERVER_LOCKED) {
                    when (item.title) {
                        "VPN" -> startActivity(Intent().setClassName(this, "com.example.greenstreem.VpnSettingsActivity"))
                        "Real-Debrid" -> startActivity(Intent(this, DebridActivity::class.java))
                        else -> Unit
                    }
                } else Unit
            }
        }
        
        updateDetailView(settingsList[0])

    }

    private fun shouldRequestSettingsPin(): Boolean {
        val lockEnabled = prefs.getBoolean("parental_lock_settings", false)
        val pinHash = prefs.getString(KEY_PARENTAL_PIN_HASH, "").orEmpty()
        return lockEnabled && pinHash.isNotBlank()
    }

    private fun promptForSettingsPin() {
        val input = EditText(this).apply {
            hint = "Enter parental PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Settings locked")
            .setCancelable(false)
            .setView(input)
            .setPositiveButton("Unlock") { _, _ ->
                val entered = input.text?.toString()?.trim().orEmpty()
                val expected = prefs.getString(KEY_PARENTAL_PIN_HASH, "").orEmpty()
                if (entered.isNotBlank() && hashPin(entered) == expected) {
                    settingsUnlocked = true
                    recreate()
                } else {
                    Toast.makeText(this, "Incorrect PIN", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .show()
    }

    private fun hashPin(pin: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun updateDetailView(item: SettingItem) {

        ivDetailIcon.visibility = View.VISIBLE
        tvDetailTitle.visibility = View.VISIBLE
        tvDetailDesc.visibility = View.VISIBLE
        rvSubOptions.visibility = View.VISIBLE
        tvDetailTitle.text = item.title
        tvDetailDesc.text = item.desc
        ivDetailIcon.setImageResource(item.iconRes)
        ImageViewCompat.setImageTintList(
            ivDetailIcon,
            android.content.res.ColorStateList.valueOf(item.tint)
        )
    }

    override fun onResume() {
        super.onResume()
        PlayBillingManager.refreshPurchases()
        findViewById<ViewGroup>(android.R.id.content)?.findViewWithTag<View>("screen_back")?.background = AppearanceTheme.buttonBackground(this)
        val fade = AppearanceTheme.fade(this)
        val accent = AppearanceTheme.accentColor(this)
        findViewById<View>(R.id.llSettingsList)?.background = if (fade != null) AppearanceTheme.panel(this, .32f) else android.graphics.drawable.ColorDrawable(0xff1a1a1a.toInt())
        findViewById<View>(R.id.settingsContent)?.background = if (fade != null) AppearanceTheme.panel(this, .18f) else android.graphics.drawable.ColorDrawable(0xff111820.toInt())
        findViewById<TextView>(R.id.tvSettingsTitle)?.apply {
            background = fade?.let { AppearanceTheme.panel(context, 1f, 8) }
            setPadding(18, 5, 18, 5)
        }
        findViewById<TextView>(R.id.tvSettingsListHeader)?.setTextColor(accent)
        findViewById<TextView>(R.id.tvSettingsDetailHeader)?.setTextColor(accent)
        findViewById<View>(R.id.settingsPaneDivider)?.setBackgroundColor(accent)
        val list = findViewById<RecyclerView>(R.id.rvSettingsOptions) ?: return
        val menu = list.adapter as? SettingsAdapter ?: return
        val target = menu.selectedPosition
        if (!list.isInTouchMode) {
            list.doOnNextLayout {
                if (!list.isInTouchMode) list.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus()
            }
        }
        for (i in 0 until list.childCount) {
            list.getChildAt(i).background = AppearanceTheme.settingsCardBackground(this)
        }
        list.requestLayout()
    }

    private fun openAdvanced(section: String) {
        startActivity(Intent(this, AdvancedSettingsActivity::class.java).putExtra(AdvancedSettingsActivity.EXTRA_SECTION, section))
    }

    private fun proAwareDescription(freeDescription: String, lockedDescription: String): String {
        return if (ProEntitlement.isProUnlocked(this)) freeDescription else lockedDescription
    }

    private fun openProFeature(message: String, action: () -> Unit) {
        if (!BuildConfig.PLAY_STORE_BUILD || ProEntitlement.isProUnlocked(this)) {
            action()
        } else {
            ProFeatureGate.showUnlockPrompt(this, message)
        }
    }

    data class SettingItem(val title: String, val desc: String, val iconRes: Int, val tint: Int)

    private inner class SettingsAdapter(
        private val items: List<SettingItem>,
        private val onFocused: (Int) -> Unit,
        private val onClick: (SettingItem) -> Unit
    ) : RecyclerView.Adapter<SettingsAdapter.ViewHolder>() {

        var selectedPosition = 0
            private set

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvTitle: TextView = view.findViewById(R.id.tvSettingTitle)
            var tint = Color.WHITE
            val ivIcon: ImageView = view.findViewById(R.id.ivSettingIcon)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_settings_row, parent, false)
            if (resources.configuration.screenWidthDp >= 600 || packageManager.hasSystemFeature("android.software.leanback")) {
                val scale = resources.displayMetrics.density
                val gap = (scale * 3).toInt()
                (view.layoutParams as ViewGroup.MarginLayoutParams).apply { topMargin = gap; bottomMargin = gap }
                view.setPadding((14*scale).toInt(), (9*scale).toInt(), (14*scale).toInt(), (9*scale).toInt())
            }
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.tvTitle.text = item.title
            holder.ivIcon.setImageResource(item.iconRes)
            holder.tint = item.tint
            holder.itemView.background = AppearanceTheme.settingsCardBackground(holder.itemView.context)
            holder.itemView.animate().cancel()
            holder.itemView.scaleX = 1f
            holder.itemView.scaleY = 1f
            applySelectionStyle(holder, holder.itemView.hasFocus())
            
            holder.itemView.setOnClickListener { onClick(item) }
            
            holder.itemView.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    val currentPosition = holder.bindingAdapterPosition
                    if (currentPosition != RecyclerView.NO_POSITION && selectedPosition != currentPosition) {
                        selectedPosition = currentPosition
                    }
                    applySelectionStyle(holder, selected = true)
                    updateDetailView(item)
                    if (currentPosition != RecyclerView.NO_POSITION) onFocused(currentPosition)
                } else {
                    applySelectionStyle(holder, false)
                }
            }
        }

        private fun applySelectionStyle(holder: ViewHolder, selected: Boolean) {
            holder.itemView.isSelected = selected
            val color = AppearanceTheme.settingsCardTextColor(holder.itemView.context, selected)
            holder.tvTitle.setTextColor(color)
            ImageViewCompat.setImageTintList(
                holder.ivIcon,
                android.content.res.ColorStateList.valueOf(if (selected && AppearanceTheme.fade(this@SettingsActivity) != null) Color.WHITE else holder.tint)
            )
        }

        override fun getItemCount() = items.size
    }

    companion object {
        private const val KEY_PARENTAL_PIN_HASH = "parental_pin_hash"
        private var settingsUnlocked = false
    }
}
