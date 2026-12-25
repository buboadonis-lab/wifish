package com.wifish.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        HotspotProfileEntity::class,
        ClientEntity::class,
        ConnectionAttemptEntity::class,
        WrongPasswordEntity::class,
        MacFilterRuleEntity::class,
        HotspotEventEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class WiFishDatabase : RoomDatabase() {
    abstract fun hotspotProfileDao(): HotspotProfileDao
    abstract fun clientDao(): ClientDao
    abstract fun connectionAttemptDao(): ConnectionAttemptDao
    abstract fun wrongPasswordDao(): WrongPasswordDao
    abstract fun macFilterRuleDao(): MacFilterRuleDao
    abstract fun hotspotEventDao(): HotspotEventDao

    companion object {
        @Volatile
        private var INSTANCE: WiFishDatabase? = null

        fun getInstance(context: Context): WiFishDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    WiFishDatabase::class.java,
                    "wifish.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }
    }
}
