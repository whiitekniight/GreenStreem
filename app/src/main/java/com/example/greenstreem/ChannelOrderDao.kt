package com.example.greenstreem

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ChannelOrderDao {
    @Query("SELECT * FROM channel_order ORDER BY groupId ASC, position ASC")
    fun getAllOrder(): Flow<List<ChannelOrder>>

    @Query("SELECT * FROM channel_order WHERE playlistId = :playlistId ORDER BY groupId ASC, position ASC")
    fun getAllOrder(playlistId: String): Flow<List<ChannelOrder>>

    @Query("SELECT * FROM channel_order WHERE playlistId = :playlistId AND groupId = :groupId ORDER BY position ASC")
    fun getOrderForGroup(groupId: String, playlistId: String): Flow<List<ChannelOrder>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveOrder(orders: List<ChannelOrder>)

    @Query("DELETE FROM channel_order WHERE playlistId = :playlistId AND groupId = :groupId")
    suspend fun clearGroupOrder(groupId: String, playlistId: String)

    @Query("DELETE FROM channel_order")
    suspend fun clearAll()

    @Query("DELETE FROM channel_order WHERE playlistId = :playlistId")
    suspend fun clearAll(playlistId: String)
}
