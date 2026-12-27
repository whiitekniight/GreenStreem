package com.example.greenstreem

import androidx.room.Entity

@Entity(tableName = "hidden_channels", primaryKeys = ["playlistId", "channelId"])
data class HiddenChannel(
    val channelId: Long,
    val name: String,
    val playlistId: String = ""
)
