package com.example.data.trash

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import com.example.data.local.LuminaDao
import com.example.data.local.TrashItemEntity
import com.example.engine.PhotoCategory
import com.example.engine.ScannedPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

private const val TAG = "TrashVaultRepository"
const val TRASH_RETENTION_DAYS: Long = 30L
private const val TRASH_RETENTION_MS: Long = TRASH_RETENTION_DAYS * 24L * 60L * 60L * 1000L

data class MoveToTrashOutcome(
    val movedCount: Int,
    val freedBytes: Long,
    val skippedReadOnlyCount: Int,
    val failedCount: Int,
    val movedUris: Set<String>
)

data class RestoreOutcome(
    val restoredCount: Int,
    val restoredToOriginalFolderCount: Int,
    val restoredToGalleryFallbackCount: Int,
    val failedCount: Int
)

class TrashVaultRepository(
    private val context: Context,
    private val dao: LuminaDao
) {
    private val vaultDir: File
        get() = File(context.filesDir, "trash_vault").apply {
            if (!exists()) mkdirs()
        }

    val trashItemsFlow: Flow<List<TrashItemEntity>> = dao.observeTrashItems()

    suspend fun purgeExpiredItems(): Int = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val expired = dao.getExpiredTrashItems(now)
        if (expired.isEmpty()) return@withContext 0
        for (item in expired) {
            runCatching { File(item.vaultFilePath).delete() }
        }
        dao.deleteTrashItemsByIds(expired.map { it.id })
        Log.d(TAG, "Auto-purged ${expired.size} expired trash items.")
        expired.size
    }

    /**
     * Atomic Backup-Before-Delete:
     * 1) Copies original bytes into app-private 30-day vault first.
     * 2) Records TrashItemEntity in Room with +30 days expiry.
     * 3) Deletes original DocumentFile from SAF folder.
     *    If original deletion fails, rolls back vault file + Room row.
     */
    suspend fun movePhotosToTrash(
        photos: List<ScannedPhoto>,
        categoryByUri: Map<String, PhotoCategory>
    ): MoveToTrashOutcome = withContext(Dispatchers.IO) {
        var movedCount = 0
        var freedBytes = 0L
        var skippedReadOnly = 0
        var failedCount = 0
        val movedUris = mutableSetOf<String>()
        val resolver = context.contentResolver

        for (photo in photos) {
            if (!photo.canDeleteOriginal) {
                skippedReadOnly++
                continue
            }

            val sourceUri = Uri.parse(photo.uri)
            val safeName = photo.displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val vaultFile = File(vaultDir, "v_${System.currentTimeMillis()}_${movedCount}_$safeName")

            var insertedRowId: Long? = null
            try {
                val copiedBytes = resolver.openInputStream(sourceUri)?.use { input ->
                    FileOutputStream(vaultFile).use { output ->
                        input.copyTo(output, bufferSize = 16 * 1024)
                    }
                } ?: throw IllegalStateException("Cannot open input stream for $sourceUri")

                if (!vaultFile.exists() || copiedBytes <= 0L) {
                    throw IllegalStateException("Vault backup verification failed for ${photo.displayName}")
                }

                val now = System.currentTimeMillis()
                val category = categoryByUri[photo.uri] ?: PhotoCategory.SIMILAR
                val entity = TrashItemEntity(
                    displayName = photo.displayName,
                    mimeType = photo.mimeType,
                    sizeBytes = if (photo.sizeBytes > 0L) photo.sizeBytes else copiedBytes,
                    originalUri = photo.uri,
                    originalTreeUri = photo.treeUri,
                    vaultFilePath = vaultFile.absolutePath,
                    category = category.code,
                    deletedAt = now,
                    expiresAt = now + TRASH_RETENTION_MS,
                    aiNote = photo.aiAssessment?.reasonVi
                )
                insertedRowId = dao.insertTrashItem(entity)

                val deleted = DocumentsContract.deleteDocument(resolver, sourceUri)
                if (!deleted) {
                    throw IllegalStateException("DocumentsContract.deleteDocument returned false")
                }

                movedCount++
                freedBytes += entity.sizeBytes
                movedUris.add(photo.uri)
            } catch (e: Exception) {
                Log.e(TAG, "Failed moving ${photo.displayName} to 30-day trash; rolling back", e)
                if (insertedRowId != null) {
                    runCatching { dao.deleteTrashItemById(insertedRowId) }
                }
                runCatching { if (vaultFile.exists()) vaultFile.delete() }
                failedCount++
            }
        }

        MoveToTrashOutcome(
            movedCount = movedCount,
            freedBytes = freedBytes,
            skippedReadOnlyCount = skippedReadOnly,
            failedCount = failedCount,
            movedUris = movedUris
        )
    }

    suspend fun restoreItems(items: List<TrashItemEntity>): RestoreOutcome = withContext(Dispatchers.IO) {
        var restored = 0
        var toOriginal = 0
        var toGalleryFallback = 0
        var failed = 0

        for (item in items) {
            val vaultFile = File(item.vaultFilePath)
            if (!vaultFile.exists()) {
                dao.deleteTrashItemById(item.id)
                failed++
                continue
            }

            val restoredOriginal = tryRestoreToOriginalFolder(item, vaultFile)
            val restoredGallery = if (!restoredOriginal) {
                tryRestoreToMediaStore(item, vaultFile)
            } else {
                false
            }

            if (restoredOriginal || restoredGallery) {
                runCatching { vaultFile.delete() }
                dao.deleteTrashItemById(item.id)
                restored++
                if (restoredOriginal) toOriginal++ else toGalleryFallback++
            } else {
                failed++
            }
        }

        RestoreOutcome(
            restoredCount = restored,
            restoredToOriginalFolderCount = toOriginal,
            restoredToGalleryFallbackCount = toGalleryFallback,
            failedCount = failed
        )
    }

    private fun tryRestoreToOriginalFolder(item: TrashItemEntity, vaultFile: File): Boolean {
        val treeUriStr = item.originalTreeUri ?: return false
        return try {
            val treeUri = Uri.parse(treeUriStr)
            val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                item.mimeType.ifBlank { "image/jpeg" },
                item.displayName
            ) ?: return false

            context.contentResolver.openOutputStream(createdUri)?.use { out ->
                FileInputStream(vaultFile).use { input ->
                    input.copyTo(out, bufferSize = 16 * 1024)
                }
            } ?: return false
            true
        } catch (e: Exception) {
            Log.w(TAG, "Original SAF folder unavailable for restore; falling back to MediaStore", e)
            false
        }
    }

    private fun tryRestoreToMediaStore(item: TrashItemEntity, vaultFile: File): Boolean {
        return try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, item.displayName)
                put(MediaStore.Images.Media.MIME_TYPE, item.mimeType.ifBlank { "image/jpeg" })
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/LuminaRestored"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }

            val insertedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false

            resolver.openOutputStream(insertedUri)?.use { out ->
                FileInputStream(vaultFile).use { input ->
                    input.copyTo(out, bufferSize = 16 * 1024)
                }
            } ?: return false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(insertedUri, doneValues, null, null)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed restoring ${item.displayName} via MediaStore", e)
            false
        }
    }

    suspend fun permanentlyDeleteItems(items: List<TrashItemEntity>): Int = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext 0
        for (item in items) {
            runCatching { File(item.vaultFilePath).delete() }
        }
        dao.deleteTrashItemsByIds(items.map { it.id })
        items.size
    }

    suspend fun emptyTrash(): Int = withContext(Dispatchers.IO) {
        val all = dao.getAllTrashItemsOnce()
        permanentlyDeleteItems(all)
    }
}
