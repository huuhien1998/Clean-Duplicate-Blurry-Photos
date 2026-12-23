package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LuminaDao {

    @Query("SELECT * FROM watched_folders ORDER BY lastScannedAt DESC, displayName ASC")
    fun observeWatchedFolders(): Flow<List<WatchedFolderEntity>>

    @Query("SELECT * FROM watched_folders")
    suspend fun getWatchedFoldersOnce(): List<WatchedFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: WatchedFolderEntity)

    @Query("DELETE FROM watched_folders WHERE treeUri = :treeUri")
    suspend fun deleteFolder(treeUri: String)

    @Query("SELECT * FROM photo_scan_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun getCachedAnalysis(cacheKey: String): PhotoScanCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedAnalysis(cache: PhotoScanCacheEntity)

    @Query("DELETE FROM photo_scan_cache WHERE cachedAt < :olderThanMillis")
    suspend fun pruneOldCache(olderThanMillis: Long)

    @Query("SELECT * FROM trash_items ORDER BY deletedAt DESC")
    fun observeTrashItems(): Flow<List<TrashItemEntity>>

    @Query("SELECT * FROM trash_items")
    suspend fun getAllTrashItemsOnce(): List<TrashItemEntity>

    @Query("SELECT * FROM trash_items WHERE expiresAt <= :nowMillis")
    suspend fun getExpiredTrashItems(nowMillis: Long): List<TrashItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrashItem(item: TrashItemEntity): Long

    @Query("DELETE FROM trash_items WHERE id = :id")
    suspend fun deleteTrashItemById(id: Long)

    @Query("DELETE FROM trash_items WHERE id IN (:ids)")
    suspend fun deleteTrashItemsByIds(ids: List<Long>)
}
