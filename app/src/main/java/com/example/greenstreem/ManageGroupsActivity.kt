package com.example.greenstreem

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.CompoundButton
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import android.widget.Toast

class ManageGroupsActivity : AppCompatActivity() {

    private lateinit var rvGroups: RecyclerView
    private lateinit var db: AppDatabase
    private lateinit var editor: PlaylistEditor
    private var loadJob: Job? = null
    private var allCategories: List<XtreamCategory> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ProFeatureGate.require(this, "Group management is available in GreenStreem Pro.")) return
        setContentView(R.layout.activity_manage_groups)
        ScreenBack.bind(this, findViewById(R.id.btnGroupsBack))

        db = AppDatabase.getDatabase(this)
        
        rvGroups = findViewById(R.id.rvGroups)
        rvGroups.layoutManager = LinearLayoutManager(this)

        listOf(R.id.btnHideAll, R.id.btnUnhideAll).forEach { id ->
            findViewById<Button>(id).apply {
                backgroundTintList = null
                background = AppearanceTheme.settingsCardBackground(this@ManageGroupsActivity)
            }
        }
        findViewById<Button>(R.id.btnHideAll).setOnClickListener { bulkAction(false) }
        findViewById<Button>(R.id.btnUnhideAll).setOnClickListener { bulkAction(true) }

        findViewById<SwitchCompat>(R.id.swAutoShowNewGroups).apply {
            backgroundTintList = null
            background = AppearanceTheme.settingsCardBackground(this@ManageGroupsActivity)
            AppearanceTheme.tintSwitch(this)
            setTextColor(AppearanceTheme.settingsCardTextColor(this@ManageGroupsActivity, false))
            setOnFocusChangeListener { _, focused ->
                setTextColor(AppearanceTheme.settingsCardTextColor(this@ManageGroupsActivity, focused))
            }
        }

        val id = savedInstanceState?.getString(PlaylistEditor.EXTRA_PROFILE_ID)
            ?: intent.getStringExtra(PlaylistEditor.EXTRA_PROFILE_ID)
        editPlaylist(PlaylistEditor.profile(this, id))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::editor.isInitialized) outState.putString(PlaylistEditor.EXTRA_PROFILE_ID, editor.profile?.id)
        super.onSaveInstanceState(outState)
    }

    private fun editPlaylist(profile: PlaylistProfile?) {
        loadJob?.cancel()
        val target = PlaylistEditor(this, profile)
        editor = target
        allCategories = emptyList()
        rvGroups.adapter = null
        setGroupActionsEnabled(false)
        PlaylistEditor.bindPicker(this, profile?.id) { selected ->
            if (selected.id != editor.profile?.id) editPlaylist(selected)
        }
        findViewById<SwitchCompat>(R.id.swAutoShowNewGroups).apply {
            setOnCheckedChangeListener(null)
            isChecked = NewGroupVisibility.autoShow(this@ManageGroupsActivity, target.scopeId)
            setOnCheckedChangeListener { _, enabled ->
                NewGroupVisibility.setAutoShow(this@ManageGroupsActivity, target.scopeId, enabled)
                markGroupsChanged()
            }
        }
        loadJob = lifecycleScope.launch {
            val categories = try {
                target.loadLiveGroups()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(this@ManageGroupsActivity, "Could not load groups for this playlist", Toast.LENGTH_SHORT).show()
                return@launch
            }
            NewGroupVisibility.recordGroups(this@ManageGroupsActivity, categories, target.scopeId, target.identity)
            showGroups(target, categories)
        }
    }

    private fun setGroupActionsEnabled(enabled: Boolean) {
        findViewById<Button>(R.id.btnHideAll).isEnabled = enabled
        findViewById<Button>(R.id.btnUnhideAll).isEnabled = enabled
        findViewById<SwitchCompat>(R.id.swAutoShowNewGroups).isEnabled = enabled
    }

    private suspend fun showGroups(target: PlaylistEditor, categories: List<XtreamCategory>) {
        val hiddenIds = db.groupDao().getAllHidden(target.scopeId).first().map { it.groupId }.toSet()
        if (editor !== target) return
        allCategories = categories
        setGroupActionsEnabled(categories.isNotEmpty())
        rvGroups.adapter = GroupToggleAdapter(
            categories,
            hiddenIds,
            onToggle = { category, isVisible -> toggleGroup(target, category, isVisible) },
            onFocused = { position -> centerGroupPosition(position) }
        )
    }

    private fun centerGroupPosition(position: Int) {
        rvGroups.post {
            val adapter = rvGroups.adapter ?: return@post
            if (position !in 0 until adapter.itemCount) return@post
            val layout = rvGroups.layoutManager as? LinearLayoutManager ?: return@post
            val itemHeight = rvGroups.findViewHolderForAdapterPosition(position)?.itemView?.height
                ?: rvGroups.getChildAt(0)?.height
                ?: 72
            val offset = ((rvGroups.height - itemHeight) / 2).coerceAtLeast(0)
            layout.scrollToPositionWithOffset(position, offset)
        }
    }

    private fun bulkAction(showAll: Boolean) {
        val target = editor
        val categories = allCategories
        val groups = categories.map { HiddenGroup(it.id, it.name, target.scopeId) }
        lifecycleScope.launch {
            db.withTransaction {
                if (showAll) groups.forEach { db.groupDao().showGroup(it) }
                else db.groupDao().hideGroups(groups)
            }
            markGroupsChanged()
            showGroups(target, categories)
        }
    }

    private fun toggleGroup(target: PlaylistEditor, category: XtreamCategory, isVisible: Boolean) {
        val categories = allCategories
        val group = HiddenGroup(category.id, category.name, target.scopeId)
        lifecycleScope.launch {
            try {
                if (isVisible) db.groupDao().showGroup(group)
                else db.groupDao().hideGroup(group)
                markGroupsChanged()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(this@ManageGroupsActivity, "Could not save group visibility. Please try again.", Toast.LENGTH_LONG).show()
                showGroups(target, categories)
            }
        }
    }

    private fun markGroupsChanged() {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GROUPS_CHANGED, true)
            .apply()
    }

    private class GroupToggleAdapter(
        private val items: List<XtreamCategory>,
        hiddenIds: Set<String>,
        private val onToggle: (XtreamCategory, Boolean) -> Unit,
        private val onFocused: (Int) -> Unit
    ) : RecyclerView.Adapter<GroupToggleAdapter.ViewHolder>() {
        private val hiddenIds = hiddenIds.toMutableSet()

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvName: TextView = view.findViewById(R.id.tvGroupName)
            val swVisible: SwitchCompat = view.findViewById(R.id.swGroupVisible)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_group_toggle, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.tvName.text = item.name
            holder.swVisible.setOnCheckedChangeListener(null)
            holder.swVisible.isChecked = !hiddenIds.contains(item.id)
            holder.swVisible.isClickable = true
            holder.swVisible.isFocusable = false
            AppearanceTheme.tintSwitch(holder.swVisible)
            
            holder.itemView.isFocusable = true
            holder.itemView.background = AppearanceTheme.settingsCardBackground(holder.itemView.context)
            holder.tvName.setTextColor(AppearanceTheme.settingsCardTextColor(holder.itemView.context, holder.itemView.hasFocus()))
            holder.itemView.setOnFocusChangeListener { view, hasFocus ->
                holder.tvName.setTextColor(AppearanceTheme.settingsCardTextColor(view.context, hasFocus))
                if (hasFocus) {
                    val currentPosition = holder.bindingAdapterPosition
                    if (currentPosition != RecyclerView.NO_POSITION) onFocused(currentPosition)
                }
            }

            holder.itemView.setOnClickListener {
                val newState = !holder.swVisible.isChecked
                holder.swVisible.isChecked = newState
            }
            holder.swVisible.setOnCheckedChangeListener { _: CompoundButton, isChecked: Boolean ->
                if (isChecked) hiddenIds.remove(item.id) else hiddenIds.add(item.id)
                onToggle(item, isChecked)
            }
        }

        override fun getItemCount() = items.size

    }

    companion object {
        const val PREFS = "iptv_prefs"
        const val KEY_GROUPS_CHANGED = "groups_changed"
    }
}
