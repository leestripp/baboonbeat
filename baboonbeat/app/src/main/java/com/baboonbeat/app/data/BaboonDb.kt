package com.baboonbeat.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [Show::class, Episode::class], version = 2, exportSchema = false)
abstract class BaboonDb : RoomDatabase() {
    abstract fun showDao(): ShowDao
    abstract fun episodeDao(): EpisodeDao

    companion object {
        @Volatile private var instance: BaboonDb? = null

        fun get(context: Context): BaboonDb =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, BaboonDb::class.java, "baboonbeat.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }

        /** Music is local audio only; keep online subscriptions by moving them to Podcasts. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE shows SET kind = 'PODCAST' " +
                        "WHERE kind = 'MUSIC' AND feedUrl NOT LIKE 'local://%'"
                )
            }
        }
    }
}
