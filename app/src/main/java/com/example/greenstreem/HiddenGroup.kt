package com.example.greenstreem

import androidx.room.Entity

@Entity(tableName = "hidden_groups", primaryKeys = ["playlistId", "groupId"])
data class HiddenGroup(
    val groupId: String,
    val name: String,
    val playlistId: String = ""
)
