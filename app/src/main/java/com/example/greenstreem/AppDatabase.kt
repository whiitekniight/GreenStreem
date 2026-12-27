package com.example.greenstreem

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Favorite::class,
        HiddenGroup::class,
        ChannelOrder::class,
        GroupOrder::class,
        HiddenChannel::class,
        EpgCacheEntry::class,
        EpgChannelMapping::class,
        XmltvAliasEntity::class,
        XmltvProgramEntity::class
    ],
    version = 10,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun favoriteDao(): FavoriteDao
    abstract fun groupDao(): GroupDao
    abstract fun channelOrderDao(): ChannelOrderDao
    abstract fun groupOrderDao(): GroupOrderDao
    abstract fun hiddenChannelDao(): HiddenChannelDao
    abstract fun epgCacheDao(): EpgCacheDao
    abstract fun epgChannelMappingDao(): EpgChannelMappingDao
    abstract fun xmltvDao(): XmltvDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "iptv_database"
                )
                .addMigrations(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS epg_cache (
                        streamId INTEGER NOT NULL,
                        listingsJson TEXT NOT NULL,
                        updatedAtMs INTEGER NOT NULL,
                        PRIMARY KEY(streamId)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS epg_channel_mappings (
                        channelId INTEGER NOT NULL,
                        provider TEXT NOT NULL,
                        epgChannelId TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        PRIMARY KEY(channelId)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS xmltv_aliases (
                        aliasKey TEXT NOT NULL,
                        channelKey TEXT NOT NULL,
                        PRIMARY KEY(aliasKey)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS xmltv_programs (
                        id TEXT NOT NULL,
                        channelKey TEXT NOT NULL,
                        epgId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        description TEXT NOT NULL,
                        startTimestamp INTEGER NOT NULL,
                        stopTimestamp INTEGER NOT NULL,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_xmltv_programs_channelKey_startTimestamp ON xmltv_programs(channelKey, startTimestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_xmltv_programs_channelKey_stopTimestamp ON xmltv_programs(channelKey, stopTimestamp)")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addPlaylistScope(db, "hidden_groups", "groupId TEXT NOT NULL, name TEXT NOT NULL",
                    "groupId, name", "groupId")
                addPlaylistScope(db, "group_order", "groupId TEXT NOT NULL, position INTEGER NOT NULL",
                    "groupId, position", "groupId")
                addPlaylistScope(db, "hidden_channels", "channelId INTEGER NOT NULL, name TEXT NOT NULL",
                    "channelId, name", "channelId")
                addPlaylistScope(db, "channel_order", "channelId INTEGER NOT NULL, groupId TEXT NOT NULL, position INTEGER NOT NULL",
                    "channelId, groupId, position", "channelId, groupId")
            }

            private fun addPlaylistScope(
                db: SupportSQLiteDatabase, table: String, columns: String, fields: String, key: String
            ) {
                db.execSQL("CREATE TABLE ${table}_scoped (playlistId TEXT NOT NULL, $columns, PRIMARY KEY(playlistId, $key))")
                db.execSQL("INSERT INTO ${table}_scoped (playlistId, $fields) SELECT '', $fields FROM $table")
                db.execSQL("DROP TABLE $table")
                db.execSQL("ALTER TABLE ${table}_scoped RENAME TO $table")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE channel_order_new (
                        channelId INTEGER NOT NULL,
                        groupId TEXT NOT NULL,
                        position INTEGER NOT NULL,
                        PRIMARY KEY(channelId, groupId)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO channel_order_new (channelId, groupId, position)
                    SELECT channelId, groupId, position FROM channel_order
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE channel_order")
                db.execSQL("ALTER TABLE channel_order_new RENAME TO channel_order")
            }
        }
    }
}
