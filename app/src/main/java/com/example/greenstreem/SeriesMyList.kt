package com.example.greenstreem

import android.content.Context

internal object SeriesMyList {
    private const val KEY = "my_list_series_ids"

    private fun prefs(context: Context) = context.getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)

    fun ids(context: Context): Set<Int> = prefs(context).getString(KEY, "").orEmpty()
        .split(",").mapNotNull { it.toIntOrNull() }.toSet()

    fun toggle(context: Context, id: Int): Boolean {
        val entries = ids(context).toMutableSet()
        val added = entries.add(id)
        if (!added) entries.remove(id)
        prefs(context).edit().putString(KEY, entries.sorted().joinToString(",")).apply()
        return added
    }
}
