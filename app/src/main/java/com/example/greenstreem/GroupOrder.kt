package com.example.greenstreem

import androidx.room.Entity

@Entity(tableName = "group_order", primaryKeys = ["playlistId", "groupId"])
data class GroupOrder(
    val groupId: String,
    val position: Int,
    val playlistId: String = ""
)
