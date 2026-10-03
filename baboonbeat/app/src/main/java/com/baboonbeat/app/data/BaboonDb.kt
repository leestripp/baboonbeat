package com.baboonbeat.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [Show::class, Episode::class], version = 1, exportSchema = false)
abstract class BaboonDb : RoomDatabase() {
    abstract fun showDao(): ShowDao
    abstract fun episodeDao(): EpisodeDao

    companion object {
        @Volatile private var instance: BaboonDb? = null

        fun get(context: Context): BaboonDb =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, BaboonDb::class.java, "baboonbeat.db"
                ).build().also { instance = it }
            }
    }
}
