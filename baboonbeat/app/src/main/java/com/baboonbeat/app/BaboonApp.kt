package com.baboonbeat.app

import android.app.Application
import com.baboonbeat.app.data.BaboonDb
import com.baboonbeat.app.data.FeedRepository
import com.baboonbeat.app.player.PlayerHolder

class BaboonApp : Application() {
    lateinit var db: BaboonDb
        private set
    lateinit var repo: FeedRepository
        private set

    override fun onCreate() {
        super.onCreate()
        db = BaboonDb.get(this)
        repo = FeedRepository(this, db)
        PlayerHolder.init(this, db)
    }
}
