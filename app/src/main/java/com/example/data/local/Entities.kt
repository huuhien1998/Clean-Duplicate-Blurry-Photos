package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "watched_folders")
data class WatchedFolderEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val lastScannedAt: Long = 0L,
    val photoCount: Int = 0
)

@Entity(tableName = "photo_scan_cache")
data class PhotoScanCacheEntity(
    @PrimaryKey val cacheKey: String,
    val sha256: String,
    val dHash: Long,
    val vHash: Long = 0L,
    val pHash: Long = 0L,
    val colorSig: Long = 0L,
    val laplacianVariance: Double,
    val localIssueCode: String = "NONE",
    val width: Int,
    val height: Int,
    val takenAt: Long = 0L,
    val cachedAt: Long
)

@Entity(tableName = "trash_items")
data class TrashItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val originalUri: String,
    val originalTreeUri: String?,
    val vaultFilePath: String,
    val category: String,
    val deletedAt: Long,
    val expiresAt: Long,
    val aiNote: String? = null
)
