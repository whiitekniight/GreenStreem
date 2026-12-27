package com.example.greenstreem

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.LinearLayoutManager

class SimpleSettingsAdapter(
    private val items: List<String>,
    private val showSettingsState: Boolean,
    private val onClickAt: (Int) -> Unit
) : RecyclerView.Adapter<SimpleSettingsAdapter.ViewHolder>() {

    constructor(items: List<String>, onClick: (String) -> Unit) :
        this(items, true, { index -> onClick(items[index]) })

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(android.R.id.text1)
        val toggle: SwitchCompat? = view.findViewById(android.R.id.toggle)
        val progress: ProgressBar? = view.findViewById(android.R.id.progress)
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        if (items.isEmpty() || recyclerView.isInTouchMode) return
        val target = (recyclerView.getTag(R.id.settings_focus_index) as? Int ?: 0)
            .coerceIn(items.indices)
        recyclerView.doOnNextLayout {
            if (recyclerView.adapter !== this || recyclerView.isInTouchMode) return@doOnNextLayout
            val row = recyclerView.findViewHolderForAdapterPosition(target)?.itemView
            if (row != null) row.requestFocus()
            else {
                (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(target, 0)
                recyclerView.doOnNextLayout {
                    if (recyclerView.adapter === this && !recyclerView.isInTouchMode)
                        recyclerView.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus()
                }
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val context = parent.context
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(context.dp(4), context.dp(6), context.dp(4), context.dp(6))
            }
        }
        val text = TextView(context).apply {
            id = android.R.id.text1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggle = SwitchCompat(context).apply {
            id = android.R.id.toggle
            isClickable = false
            isFocusable = false
        }
        val progress = ProgressBar(context).apply {
            id = android.R.id.progress
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(context.dp(30), context.dp(30))
        }
        row.addView(text)
        row.addView(progress)
        row.addView(toggle)
        return ViewHolder(row)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val toggleState = if (showSettingsState) parseToggle(item) else null
        holder.text.text = toggleState?.first ?: item
        holder.text.setTextColor(
            AppearanceTheme.settingsCardTextColor(holder.itemView.context, holder.itemView.hasFocus())
        )
        holder.text.textSize = 18f
        val loading = showSettingsState && item.contains(": Updating", ignoreCase = true)
        holder.progress?.visibility = if (loading) View.VISIBLE else View.GONE
        holder.toggle?.visibility = if (toggleState == null) View.GONE else View.VISIBLE
        holder.toggle?.isChecked = toggleState?.second == true
        holder.itemView.animate().cancel()
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.itemView.isFocusable = true
        holder.itemView.background = AppearanceTheme.settingsCardBackground(holder.itemView.context)
        holder.toggle?.let { AppearanceTheme.tintSwitch(it) }
        holder.itemView.setPadding(32, 24, 32, 24)
        holder.itemView.setOnFocusChangeListener { view, hasFocus ->
            if (hasFocus && holder.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                (view.parent as? RecyclerView)?.setTag(R.id.settings_focus_index, holder.bindingAdapterPosition)
            }
            holder.text.setTextColor(AppearanceTheme.settingsCardTextColor(view.context, hasFocus))
        }
        
        holder.itemView.setOnClickListener {
            val index = holder.bindingAdapterPosition
            if (index != RecyclerView.NO_POSITION) onClickAt(index)
        }
        
    }

    override fun getItemCount() = items.size

    private fun parseToggle(item: String): Pair<String, Boolean>? {
        return when {
            item.endsWith(": On") -> item.removeSuffix(": On") to true
            item.endsWith(": Off") -> item.removeSuffix(": Off") to false
            else -> null
        }
    }

    private fun android.content.Context.dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
