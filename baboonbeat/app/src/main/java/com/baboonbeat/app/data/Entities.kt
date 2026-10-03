package com.baboonbeat.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

const val KIND_PODCAST = "PODCAST"
const val KIND_AUDIOBOOK = "AUDIOBOOK"
const val KIND_MUSIC = "MUSIC"

@Entity(tableName = "shows")
data class Show(
    @PrimaryKey val feedUrl: String,
    val title: String,
    val author: String?,
    val imageUrl: String?,
    val kind: String,
    val speedPreset: Float = 1.0f,
    val skipIntroSec: Int = 0,
    val skipSilence: Boolean = false,
)

@Entity(tableName = "episodes", indices = [Index("showId")])
data class Episode(
    @PrimaryKey val id: String,          // guid, falls back to audio url
    val showId: String,
    val title: String,
    val description: String?,
    val audioUrl: String,
    val imageUrl: String?,
    val durationSec: Long,
    val publishedAt: Long,
    val positionMs: Long = 0,
    val isFinished: Boolean = false,
    val localPath: String? = null,
)
