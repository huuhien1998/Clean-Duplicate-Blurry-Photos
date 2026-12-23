package com.example.engine

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import com.example.data.local.LuminaDao
import com.example.data.local.PhotoScanCacheEntity
import com.example.data.local.ScanSettings
import com.example.data.local.WatchedFolderEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAG = "ImageAnalysisEngine"

data class RawPhotoEntry(
    val uri: Uri,
    val treeUri: String?,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val canDeleteOriginal: Boolean
)

data class FolderScanOutput(
    val summary: ScanSummary,
    val scannedPhotos: List<ScannedPhoto>,
    val countPerFolder: Map<String, Int>
)

data class PickedScanOutput(
    val summary: ScanSummary,
    val scannedPhotos: List<ScannedPhoto>
)

class ImageAnalysisEngine(
    private val context: Context,
    private val dao: LuminaDao
) {
    private val contentResolver: ContentResolver = context.contentResolver

    fun resolveFolderDisplayName(treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
            docId.substringAfterLast(':').ifBlank { "Thư mục ảnh" }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query folder display name", e)
            treeUri.lastPathSegment?.substringAfterLast(':') ?: "Thư mục ảnh"
        }
    }

    suspend fun scanFolders(
        folders: List<WatchedFolderEntity>,
        settings: ScanSettings,
        onProgress: (ScanProgress) -> Unit
    ): FolderScanOutput = withContext(Dispatchers.Default) {
        onProgress(
            ScanProgress(
                isScanning = true,
                stageLabel = "Đang đọc danh sách ảnh từ thư mục...",
                processed = 0,
                total = 0
            )
        )

        val entries = mutableListOf<RawPhotoEntry>()
        val countPerFolder = mutableMapOf<String, Int>()
        val seenUris = HashSet<String>()

        for (folder in folders) {
            val treeUri = Uri.parse(folder.treeUri)
            val folderEntries = collectImagesFromTree(treeUri)
            countPerFolder[folder.treeUri] = folderEntries.size
            for (entry in folderEntries) {
                if (seenUris.add(entry.uri.toString())) {
                    entries.add(entry)
                }
            }
        }

        val sourceLabel = if (folders.size == 1) {
            folders.first().displayName
        } else {
            "${folders.size} thư mục đã chọn"
        }
        val (summary, scannedPhotos) = analyzeEntries(
            entries = entries,
            settings = settings,
            sourceLabel = sourceLabel,
            onProgress = onProgress
        )
        FolderScanOutput(
            summary = summary,
            scannedPhotos = scannedPhotos,
            countPerFolder = countPerFolder
        )
    }

    suspend fun scanPickedUris(
        uris: List<Uri>,
        settings: ScanSettings,
        onProgress: (ScanProgress) -> Unit
    ): PickedScanOutput = withContext(Dispatchers.Default) {
        onProgress(
            ScanProgress(
                isScanning = true,
                stageLabel = "Đang nạp lô ảnh đã chọn...",
                processed = 0,
                total = uris.size
            )
        )

        val entries = uris.distinct().mapNotNull { uri -> querySingleOpenablePhoto(uri) }
        val (summary, scannedPhotos) = analyzeEntries(
            entries = entries,
            settings = settings,
            sourceLabel = "Lô chọn nhanh (${entries.size} ảnh)",
            onProgress = onProgress
        )
        PickedScanOutput(summary = summary, scannedPhotos = scannedPhotos)
    }

    private fun collectImagesFromTree(treeUri: Uri): List<RawPhotoEntry> {
        val result = mutableListOf<RawPhotoEntry>()
        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            Log.e(TAG, "Invalid tree URI: $treeUri", e)
            return emptyList()
        }

        val queue = ArrayDeque<String>()
        queue.add(rootDocId)
        val visitedDirs = HashSet<String>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS
        )

        while (queue.isNotEmpty()) {
            val currentDocId = queue.removeFirst()
            if (!visitedDirs.add(currentDocId)) continue

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
            try {
                contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    val flagsIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)

                    while (cursor.moveToNext()) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else "image.jpg"
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                        val flags = if (flagsIdx >= 0 && !cursor.isNull(flagsIdx)) cursor.getInt(flagsIdx) else 0

                        if (name.startsWith(".")) continue

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (!name.equals("thumbnails", ignoreCase = true) &&
                                !name.equals(".thumbnails", ignoreCase = true)
                            ) {
                                queue.add(docId)
                            }
                        } else if (mime.startsWith("image/") && !mime.contains("svg") && !mime.contains("gif")) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            val deletable = (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0
                            result.add(
                                RawPhotoEntry(
                                    uri = docUri,
                                    treeUri = treeUri.toString(),
                                    displayName = name.ifBlank { "photo.jpg" },
                                    mimeType = mime,
                                    sizeBytes = size,
                                    lastModified = mod,
                                    canDeleteOriginal = deletable
                                )
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed querying folder children for $currentDocId", e)
            }
        }
        return result
    }

    private fun querySingleOpenablePhoto(uri: Uri): RawPhotoEntry? {
        return try {
            var displayName = "photo_${System.currentTimeMillis()}.jpg"
            var sizeBytes = 0L
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
            val mime = contentResolver.getType(uri) ?: "image/jpeg"
            RawPhotoEntry(
                uri = uri,
                treeUri = null,
                displayName = displayName,
                mimeType = mime,
                sizeBytes = sizeBytes,
                lastModified = 0L,
                canDeleteOriginal = false
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading picked URI metadata: $uri", e)
            null
        }
    }

    private suspend fun analyzeEntries(
        entries: List<RawPhotoEntry>,
        settings: ScanSettings,
        sourceLabel: String,
        onProgress: (ScanProgress) -> Unit
    ): Pair<ScanSummary, List<ScannedPhoto>> = coroutineScope {
        val total = entries.size
        if (total == 0) {
            return@coroutineScope ScanSummary(
                totalPhotosScanned = 0,
                scannedAt = System.currentTimeMillis(),
                sourceLabel = sourceLabel,
                sameDayConsecutiveApplied = settings.sameDayConsecutiveOnly
            ) to emptyList()
        }

        val workerPermits = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val semaphore = Semaphore(workerPermits)
        val processedCount = AtomicInteger(0)

        onProgress(
            ScanProgress(
                isScanning = true,
                stageLabel = "Phân tích đa luồng ($workerPermits luồng): DCT pHash 256-bit, nét vùng & ánh sáng...",
                processed = 0,
                total = total
            )
        )

        val scannedPhotos = entries.map { entry ->
            async(Dispatchers.Default) {
                semaphore.withPermit {
                    val analyzed = analyzeSinglePhoto(entry)
                    val done = processedCount.incrementAndGet()
                    if (done == total || done % 3 == 0 || total <= 15) {
                        onProgress(
                            ScanProgress(
                                isScanning = true,
                                stageLabel = "Đang trích xuất đặc trưng ảnh ($done/$total)...",
                                processed = done,
                                total = total
                            )
                        )
                    }
                    analyzed
                }
            }
        }.awaitAll().filterNotNull()

        onProgress(
            ScanProgress(
                isScanning = true,
                stageLabel = "Đang gom nhóm trùng lặp 256-bit, tương tự & lọc mờ bảo vệ bokeh...",
                processed = total,
                total = total
            )
        )

        val summary = buildScanSummary(
            photos = scannedPhotos,
            settings = settings,
            sourceLabel = sourceLabel
        )
        summary to scannedPhotos
    }

    private suspend fun analyzeSinglePhoto(entry: RawPhotoEntry): ScannedPhoto? {
        val cacheKey = "${entry.uri}|${entry.lastModified}|${entry.sizeBytes}"
        if (entry.lastModified > 0L && entry.sizeBytes > 0L) {
            val cached = dao.getCachedAnalysis(cacheKey)
            if (cached != null) {
                val effectiveTaken = if (cached.takenAt > 0L) cached.takenAt else entry.lastModified
                return ScannedPhoto(
                    uri = entry.uri.toString(),
                    treeUri = entry.treeUri,
                    displayName = entry.displayName,
                    mimeType = entry.mimeType,
                    sizeBytes = entry.sizeBytes,
                    lastModified = entry.lastModified,
                    takenAt = effectiveTaken,
                    width = cached.width,
                    height = cached.height,
                    sha256 = cached.sha256,
                    dHash = cached.dHash,
                    vHash = cached.vHash,
                    pHash = cached.pHash,
                    colorSig = cached.colorSig,
                    sharpnessScore = cached.laplacianVariance,
                    localIssue = LocalPhotoIssue.fromCode(cached.localIssueCode),
                    canDeleteOriginal = entry.canDeleteOriginal
                )
            }
        }

        val shaResult = computeSha256AndByteSize(entry.uri) ?: return null
        val (sha256, actualSize) = shaResult
        val exifMeta = readExifMetadata(entry.uri)
        val exifTakenAt = exifMeta.takenAtMillis ?: entry.lastModified
        val metrics = computeVisualMetrics(entry.uri, exifMeta.rotationDegrees) ?: return null

        val finalSize = if (entry.sizeBytes > 0L) entry.sizeBytes else actualSize
        if (entry.lastModified > 0L && finalSize > 0L) {
            dao.upsertCachedAnalysis(
                PhotoScanCacheEntity(
                    cacheKey = "${entry.uri}|${entry.lastModified}|$finalSize",
                    sha256 = sha256,
                    dHash = metrics.dHash,
                    vHash = metrics.vHash,
                    pHash = metrics.pHash,
                    colorSig = metrics.colorSig,
                    laplacianVariance = metrics.sharpnessScore,
                    localIssueCode = metrics.localIssue.code,
                    width = metrics.width,
                    height = metrics.height,
                    takenAt = exifTakenAt,
                    cachedAt = System.currentTimeMillis()
                )
            )
        }

        return ScannedPhoto(
            uri = entry.uri.toString(),
            treeUri = entry.treeUri,
            displayName = entry.displayName,
            mimeType = entry.mimeType,
            sizeBytes = finalSize,
            lastModified = entry.lastModified,
            takenAt = exifTakenAt,
            width = metrics.width,
            height = metrics.height,
            sha256 = sha256,
            dHash = metrics.dHash,
            vHash = metrics.vHash,
            pHash = metrics.pHash,
            colorSig = metrics.colorSig,
            sharpnessScore = metrics.sharpnessScore,
            localIssue = metrics.localIssue,
            canDeleteOriginal = entry.canDeleteOriginal
        )
    }

    private data class ExifMeta(
        val takenAtMillis: Long?,
        val rotationDegrees: Int
    )

    private fun readExifMetadata(uri: Uri): ExifMeta {
        return try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val dateStr = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                val takenAt = dateStr?.let {
                    runCatching {
                        SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it)?.time
                    }.getOrNull()
                }
                val rotation = when (exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
                ExifMeta(takenAtMillis = takenAt, rotationDegrees = rotation)
            } ?: ExifMeta(null, 0)
        } catch (_: Exception) {
            ExifMeta(null, 0)
        }
    }

    private fun computeSha256AndByteSize(uri: Uri): Pair<String, Long>? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    totalBytes += read
                }
            } ?: return null
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            hex to totalBytes
        } catch (e: Exception) {
            Log.w(TAG, "Failed SHA-256 for $uri", e)
            null
        }
    }

    private data class VisualMetrics(
        val width: Int,
        val height: Int,
        val dHash: Long,
        val vHash: Long,
        val pHash: Long,
        val colorSig: Long,
        val sharpnessScore: Double,
        val localIssue: LocalPhotoIssue
    )

    private fun computeVisualMetrics(uri: Uri, rotationDegrees: Int): VisualMetrics? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            val uprightW = if (rotationDegrees == 90 || rotationDegrees == 270) rawH else rawW
            val uprightH = if (rotationDegrees == 90 || rotationDegrees == 270) rawW else rawH

            var sampleSize = 1
            val maxDim = max(rawW, rawH)
            while (maxDim / sampleSize > 512) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val bitmap = if (rotationDegrees != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated !== decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }

            try {
                val dHash = computeHorizontalDHash64(bitmap)
                val vHash = computeVerticalDHash64(bitmap)
                val pHash = computeDctPHash64(bitmap)
                val colorSig = computeColorSignature64(bitmap)
                val (sharpnessScore, localIssue) = computeBokehSafeQualityMetrics(bitmap)
                VisualMetrics(
                    width = uprightW,
                    height = uprightH,
                    dHash = dHash,
                    vHash = vHash,
                    pHash = pHash,
                    colorSig = colorSig,
                    sharpnessScore = sharpnessScore,
                    localIssue = localIssue
                )
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed decoding visual metrics for $uri", e)
            null
        }
    }

    /**
     * 64-bit Horizontal Perceptual Difference Hash (9x8).
     */
    private fun computeHorizontalDHash64(source: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(source, 9, 8, true)
        val pixels = IntArray(9 * 8)
        scaled.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        if (scaled !== source) scaled.recycle()

        var hash = 0L
        var bitIndex = 0
        for (y in 0 until 8) {
            val rowOffset = y * 9
            for (x in 0 until 8) {
                if (luminance(pixels[rowOffset + x]) > luminance(pixels[rowOffset + x + 1])) {
                    hash = hash or (1L shl bitIndex)
                }
                bitIndex++
            }
        }
        return hash
    }

    /**
     * 64-bit Vertical Perceptual Difference Hash (8x9).
     */
    private fun computeVerticalDHash64(source: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(source, 8, 9, true)
        val pixels = IntArray(8 * 9)
        scaled.getPixels(pixels, 0, 8, 0, 0, 8, 9)
        if (scaled !== source) scaled.recycle()

        var hash = 0L
        var bitIndex = 0
        for (y in 0 until 8) {
            val topRow = y * 8
            val bottomRow = (y + 1) * 8
            for (x in 0 until 8) {
                if (luminance(pixels[topRow + x]) > luminance(pixels[bottomRow + x])) {
                    hash = hash or (1L shl bitIndex)
                }
                bitIndex++
            }
        }
        return hash
    }

    /**
     * True 2D Discrete Cosine Transform Perceptual Hash (32x32 -> top-left 8x8 low frequencies).
     * Highly resilient to JPEG recompression, brightness/contrast shifts, and minor crops.
     */
    private fun computeDctPHash64(source: Bitmap): Long {
        val size = 32
        val scaled = Bitmap.createScaledBitmap(source, size, size, true)
        val pixels = IntArray(size * size)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        if (scaled !== source) scaled.recycle()

        val luma = DoubleArray(size * size) { idx -> luminance(pixels[idx]).toDouble() }

        // Separable 1D DCT along rows for low-frequency u in 0..7
        val rowDct = DoubleArray(size * 8)
        for (y in 0 until size) {
            val rowOff = y * size
            for (u in 0 until 8) {
                var sum = 0.0
                val cosRow = DCT_COS_TABLE[u]
                for (x in 0 until size) {
                    sum += luma[rowOff + x] * cosRow[x]
                }
                rowDct[y * 8 + u] = sum
            }
        }

        // Separable 1D DCT along columns for low-frequency v in 0..7
        val coeffs = DoubleArray(64)
        for (v in 0 until 8) {
            val cosCol = DCT_COS_TABLE[v]
            for (u in 0 until 8) {
                var sum = 0.0
                for (y in 0 until size) {
                    sum += rowDct[y * 8 + u] * cosCol[y]
                }
                coeffs[v * 8 + u] = sum
            }
        }

        // Exclude DC term (0,0) when computing median threshold
        val acCoeffs = coeffs.copyOfRange(1, 64).sortedArray()
        val median = acCoeffs[acCoeffs.size / 2]

        var hash = 0L
        for (i in 0 until 64) {
            if (coeffs[i] > median) {
                hash = hash or (1L shl i)
            }
        }
        return hash
    }

    /**
     * Compact 64-bit spatial color signature (4x4 grid: R, G, B, Luma relative to image mean).
     */
    private fun computeColorSignature64(source: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(source, 4, 4, true)
        val pixels = IntArray(16)
        scaled.getPixels(pixels, 0, 4, 0, 0, 4, 4)
        if (scaled !== source) scaled.recycle()

        var meanR = 0
        var meanG = 0
        var meanB = 0
        var meanL = 0
        for (p in pixels) {
            meanR += (p shr 16) and 0xFF
            meanG += (p shr 8) and 0xFF
            meanB += p and 0xFF
            meanL += luminance(p)
        }
        meanR /= 16
        meanG /= 16
        meanB /= 16
        meanL /= 16

        var sig = 0L
        for (i in 0 until 16) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val l = luminance(p)
            val baseBit = i * 4
            if (r >= meanR) sig = sig or (1L shl baseBit)
            if (g >= meanG) sig = sig or (1L shl (baseBit + 1))
            if (b >= meanB) sig = sig or (1L shl (baseBit + 2))
            if (l >= meanL) sig = sig or (1L shl (baseBit + 3))
        }
        return sig
    }

    /**
     * Bokeh-Safe Multi-Region Sharpness & Exposure Analyzer:
     * 1) Applies a mild 3x3 binomial denoise so high-ISO grain doesn't spoof sharpness.
     * 2) Measures 3x3 spatial tiles (Laplacian variance + Sobel directional gradients).
     *    Using center-weighted / top-2 peak tiles prevents shallow-DOF bokeh portraits
     *    from being falsely flagged as blurry while accurately catching global defocus & shake.
     * 3) Detects severe underexposure (pocket/dark shots), blown-out overexposure, and directional motion blur.
     */
    private fun computeBokehSafeQualityMetrics(source: Bitmap): Pair<Double, LocalPhotoIssue> {
        val maxSide = 256
        val ratio = max(source.width, source.height).toFloat() / maxSide.toFloat()
        val targetW = if (ratio > 1f) (source.width / ratio).toInt().coerceAtLeast(24) else source.width
        val targetH = if (ratio > 1f) (source.height / ratio).toInt().coerceAtLeast(24) else source.height

        val working = if (targetW != source.width || targetH != source.height) {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source
        }

        val w = working.width
        val h = working.height
        val pixels = IntArray(w * h)
        working.getPixels(pixels, 0, w, 0, 0, w, h)
        if (working !== source) working.recycle()

        if (w < 9 || h < 9) return 0.0 to LocalPhotoIssue.OUT_OF_FOCUS

        val rawGray = DoubleArray(w * h)
        var darkPixels = 0
        var brightPixels = 0
        for (i in pixels.indices) {
            val l = luminance(pixels[i])
            rawGray[i] = l.toDouble()
            if (l <= 24) darkPixels++
            if (l >= 236) brightPixels++
        }

        val darkRatio = darkPixels.toDouble() / pixels.size.toDouble()
        val brightRatio = brightPixels.toDouble() / pixels.size.toDouble()

        // Mild 3x3 Gaussian-like binomial kernel [1,2,1; 2,4,2; 1,2,1] / 16 to suppress sensor grain
        val smooth = DoubleArray(w * h)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                smooth[idx] = (
                    rawGray[idx - w - 1] + 2.0 * rawGray[idx - w] + rawGray[idx - w + 1] +
                        2.0 * rawGray[idx - 1] + 4.0 * rawGray[idx] + 2.0 * rawGray[idx + 1] +
                        rawGray[idx + w - 1] + 2.0 * rawGray[idx + w] + rawGray[idx + w + 1]
                    ) / 16.0
            }
        }

        // Evaluate 3x3 spatial tiles
        val tileScores = DoubleArray(9)
        var totalGxEnergy = 0.0
        var totalGyEnergy = 0.0
        var gradCount = 0

        for (ty in 0 until 3) {
            val yStart = max(2, (ty * h) / 3)
            val yEnd = min(h - 2, ((ty + 1) * h) / 3)
            for (tx in 0 until 3) {
                val xStart = max(2, (tx * w) / 3)
                val xEnd = min(w - 2, ((tx + 1) * w) / 3)
                var sum = 0.0
                var sumSq = 0.0
                var sobelSum = 0.0
                var count = 0

                for (y in yStart until yEnd) {
                    val row = y * w
                    for (x in xStart until xEnd) {
                        val idx = row + x
                        val lap = smooth[idx - w] + smooth[idx + w] + smooth[idx - 1] + smooth[idx + 1] - 4.0 * smooth[idx]
                        sum += lap
                        sumSq += lap * lap

                        val gx = (smooth[idx - w + 1] + 2.0 * smooth[idx + 1] + smooth[idx + w + 1]) -
                            (smooth[idx - w - 1] + 2.0 * smooth[idx - 1] + smooth[idx + w - 1])
                        val gy = (smooth[idx + w - 1] + 2.0 * smooth[idx + w] + smooth[idx + w + 1]) -
                            (smooth[idx - w - 1] + 2.0 * smooth[idx - w] + smooth[idx - w + 1])
                        sobelSum += sqrt(gx * gx + gy * gy)
                        totalGxEnergy += abs(gx)
                        totalGyEnergy += abs(gy)
                        gradCount++
                        count++
                    }
                }

                if (count > 0) {
                    val mean = sum / count
                    val lapVar = ((sumSq / count) - (mean * mean)).coerceAtLeast(0.0)
                    val tenengrad = (sobelSum / count) * 1.4
                    // Fuse Laplacian variance with Tenengrad edge energy (scaled compatibly with ~35..220 slider)
                    tileScores[ty * 3 + tx] = (lapVar * 0.72) + (tenengrad * 0.65)
                }
            }
        }

        val centerScore = tileScores[4]
        val sortedTiles = tileScores.sortedDescending()
        val top2Average = (sortedTiles[0] + sortedTiles[1]) / 2.0
        val bokehSafeScore = max(centerScore, top2Average * 0.92)

        // Directional anisotropy ratio detects horizontal/vertical camera shake motion blur
        val dirRatio = if (gradCount > 0) {
            val hi = max(totalGxEnergy, totalGyEnergy)
            val lo = min(totalGxEnergy, totalGyEnergy).coerceAtLeast(1.0)
            hi / lo
        } else 1.0

        val issue = when {
            darkRatio >= 0.80 -> LocalPhotoIssue.UNDEREXPOSED
            brightRatio >= 0.80 -> LocalPhotoIssue.OVEREXPOSED
            bokehSafeScore < 110.0 && dirRatio >= 1.85 -> LocalPhotoIssue.MOTION_BLUR
            bokehSafeScore < 95.0 -> LocalPhotoIssue.OUT_OF_FOCUS
            else -> LocalPhotoIssue.NONE
        }

        // Penalize severely under/overexposed pocket shots so they surface in the blurry/bad-shot bucket
        val finalScore = when (issue) {
            LocalPhotoIssue.UNDEREXPOSED, LocalPhotoIssue.OVEREXPOSED -> min(bokehSafeScore, 32.0)
            else -> bokehSafeScore
        }

        return finalScore to issue
    }

    private fun luminance(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (299 * r + 587 * g + 114 * b) / 1000
    }

    companion object {
        private const val VISUAL_DUP_MAX_AXIS_HAMMING = 3
        private const val VISUAL_DUP_MAX_PHASH_HAMMING = 4
        private const val VISUAL_DUP_MAX_TOTAL_192_HAMMING = 8
        private const val VISUAL_DUP_MAX_COLOR_BITS = 7
        private const val VISUAL_DUP_MAX_ASPECT_DIFF = 0.05
        private const val CONSECUTIVE_LOOKAHEAD = 2

        private val DCT_COS_TABLE: Array<DoubleArray> = Array(8) { u ->
            DoubleArray(32) { x ->
                val alpha = if (u == 0) sqrt(1.0 / 32.0) else sqrt(2.0 / 32.0)
                alpha * cos(((2.0 * x + 1.0) * u * PI) / 64.0)
            }
        }

        private fun localDayKey(timestampMillis: Long): Long {
            if (timestampMillis <= 0L) return -1L
            val cal = Calendar.getInstance()
            cal.timeInMillis = timestampMillis
            return cal.get(Calendar.YEAR).toLong() * 1000L + cal.get(Calendar.DAY_OF_YEAR).toLong()
        }

        private fun formatDayLabel(timestampMillis: Long): String? {
            if (timestampMillis <= 0L) return null
            val fmt = SimpleDateFormat("dd/MM/yyyy", Locale.forLanguageTag("vi-VN"))
            return fmt.format(Date(timestampMillis))
        }

        /**
         * Calibrated 256-bit multi-domain similarity confidence (0..100%) across:
         * - 64-bit horizontal dHash (edges X)
         * - 64-bit vertical vHash (edges Y)
         * - 64-bit 2D DCT pHash (low-frequency structure)
         * - 64-bit spatial color signature
         */
        fun computePairConfidencePercent(a: ScannedPhoto, b: ScannedPhoto): Int {
            if (a.sha256 == b.sha256) return 100
            val hDist = java.lang.Long.bitCount(a.dHash xor b.dHash)
            val vDist = java.lang.Long.bitCount(a.vHash xor b.vHash)
            val pDist = java.lang.Long.bitCount(a.pHash xor b.pHash)
            val cDist = java.lang.Long.bitCount(a.colorSig xor b.colorSig)
            val weightedError = (hDist * 1.0 + vDist * 1.0 + pDist * 1.35 + cDist * 0.65) / (64.0 * 4.0)
            return ((1.0 - weightedError) * 100.0).roundToInt().coerceIn(0, 99)
        }

        private fun isVisualDuplicatePair(a: ScannedPhoto, b: ScannedPhoto): Boolean {
            if (a.sha256 == b.sha256) return true
            if (abs(a.aspectRatio - b.aspectRatio) > VISUAL_DUP_MAX_ASPECT_DIFF) return false
            val hDist = java.lang.Long.bitCount(a.dHash xor b.dHash)
            val vDist = java.lang.Long.bitCount(a.vHash xor b.vHash)
            val pDist = java.lang.Long.bitCount(a.pHash xor b.pHash)
            val cDist = java.lang.Long.bitCount(a.colorSig xor b.colorSig)
            val total192 = hDist + vDist + pDist
            return hDist <= VISUAL_DUP_MAX_AXIS_HAMMING &&
                vDist <= VISUAL_DUP_MAX_AXIS_HAMMING &&
                pDist <= VISUAL_DUP_MAX_PHASH_HAMMING &&
                total192 <= VISUAL_DUP_MAX_TOTAL_192_HAMMING &&
                cDist <= VISUAL_DUP_MAX_COLOR_BITS
        }

        private fun isSimilarPair(a: ScannedPhoto, b: ScannedPhoto, maxHammingPerAxis: Int): Boolean {
            if (abs(a.aspectRatio - b.aspectRatio) > 0.28) return false
            val hDist = java.lang.Long.bitCount(a.dHash xor b.dHash)
            val vDist = java.lang.Long.bitCount(a.vHash xor b.vHash)
            val pDist = java.lang.Long.bitCount(a.pHash xor b.pHash)
            val cDist = java.lang.Long.bitCount(a.colorSig xor b.colorSig)

            val strongFrequencyMatch = pDist <= (maxHammingPerAxis - 2).coerceAtLeast(4) && cDist <= 18
            val strongGradientMatch = hDist <= maxHammingPerAxis &&
                vDist <= (maxHammingPerAxis + 2) &&
                (hDist + vDist + pDist) <= (maxHammingPerAxis * 3 + 2) &&
                cDist <= 22
            return strongFrequencyMatch || strongGradientMatch
        }

        private fun clusterByPredicate(
            photos: List<ScannedPhoto>,
            sameDayConsecutiveOnly: Boolean,
            areMatched: (ScannedPhoto, ScannedPhoto) -> Boolean
        ): List<List<ScannedPhoto>> {
            val n = photos.size
            if (n < 2) return emptyList()

            val ordered = if (sameDayConsecutiveOnly) {
                photos.sortedWith(
                    compareBy<ScannedPhoto> { it.effectiveTimestamp }
                        .thenBy { it.displayName }
                )
            } else {
                photos
            }

            val parent = IntArray(n) { it }
            fun find(x: Int): Int {
                var cur = x
                while (parent[cur] != cur) {
                    parent[cur] = parent[parent[cur]]
                    cur = parent[cur]
                }
                return cur
            }
            fun union(a: Int, b: Int) {
                val ra = find(a)
                val rb = find(b)
                if (ra != rb) parent[rb] = ra
            }

            if (sameDayConsecutiveOnly) {
                val dayKeys = LongArray(n) { idx -> localDayKey(ordered[idx].effectiveTimestamp) }
                for (i in 0 until n) {
                    val dayI = dayKeys[i]
                    val maxJ = minOf(n - 1, i + CONSECUTIVE_LOOKAHEAD)
                    for (j in (i + 1)..maxJ) {
                        if (dayI != -1L && dayKeys[j] != -1L && dayI != dayKeys[j]) {
                            break
                        }
                        if (areMatched(ordered[i], ordered[j])) {
                            union(i, j)
                        }
                    }
                }
            } else {
                for (i in 0 until n) {
                    for (j in (i + 1) until n) {
                        if (areMatched(ordered[i], ordered[j])) {
                            union(i, j)
                        }
                    }
                }
            }

            val buckets = LinkedHashMap<Int, MutableList<ScannedPhoto>>()
            for (i in 0 until n) {
                buckets.getOrPut(find(i)) { mutableListOf() }.add(ordered[i])
            }
            return buckets.values.filter { it.size >= 2 }
        }

        private fun averageGroupConfidence(best: ScannedPhoto, others: List<ScannedPhoto>): Int {
            if (others.isEmpty()) return 100
            return others.map { computePairConfidencePercent(best, it) }.average().roundToInt()
        }

        fun buildScanSummary(
            photos: List<ScannedPhoto>,
            settings: ScanSettings,
            sourceLabel: String
        ): ScanSummary {
            // 1. Upgraded 256-bit Duplicate Detection (SHA-256 + DCT pHash + Dual dHash + Color)
            val rawDuplicateClusters = clusterByPredicate(
                photos = photos,
                sameDayConsecutiveOnly = settings.sameDayConsecutiveOnly
            ) { a, b ->
                if (settings.detectRecompressedDuplicates) {
                    isVisualDuplicatePair(a, b)
                } else {
                    a.sha256 == b.sha256
                }
            }

            val duplicateGroups = mutableListOf<PhotoGroup>()
            val duplicateSecondaryUris = HashSet<String>()
            var dupIndex = 1

            for (cluster in rawDuplicateClusters) {
                val allByteIdentical = cluster.map { it.sha256 }.distinct().size == 1
                val sorted = cluster.sortedWith(
                    compareByDescending<ScannedPhoto> { it.pixelCount }
                        .thenByDescending { it.sharpnessScore }
                        .thenByDescending { it.sizeBytes }
                        .thenBy { it.effectiveTimestamp }
                        .thenBy { it.displayName }
                )
                val best = sorted.first()
                val rest = sorted.drop(1)
                rest.forEach { duplicateSecondaryUris.add(it.uri) }

                val matchType = if (allByteIdentical) {
                    DuplicateMatchType.EXACT_BYTE
                } else {
                    DuplicateMatchType.VISUAL_RECOMPRESSED
                }
                val confidence = if (allByteIdentical) 100 else averageGroupConfidence(best, rest)
                val dateLabel = if (settings.sameDayConsecutiveOnly) {
                    formatDayLabel(best.effectiveTimestamp)
                } else null

                val deleteCount = rest.size
                val recNote = if (allByteIdentical) {
                    "Trùng tệp 100% • Gợi ý giữ bản gốc đầu tiên, xóa $deleteCount bản sao"
                } else {
                    "Trùng nội dung $confidence% (khác nén/EXIF) • Gợi ý giữ bản nét & phân giải cao nhất (${best.width}×${best.height})"
                }

                duplicateGroups.add(
                    PhotoGroup(
                        id = "dup_${dupIndex++}",
                        category = PhotoCategory.DUPLICATE,
                        title = "Nhóm trùng lặp #${dupIndex - 1} (${sorted.size} ảnh)",
                        photos = sorted,
                        bestPhotoUri = best.uri,
                        duplicateMatchType = matchType,
                        matchConfidencePercent = confidence,
                        recommendationNoteVi = recNote,
                        groupDateLabel = dateLabel
                    )
                )
            }

            // 2. Upgraded Similar Photos (256-bit DCT pHash + Dual dHash + Color clustering)
            val uniqueCandidates = photos.filter { it.uri !in duplicateSecondaryUris }
            val rawSimilarClusters = clusterByPredicate(
                photos = uniqueCandidates,
                sameDayConsecutiveOnly = settings.sameDayConsecutiveOnly
            ) { a, b ->
                isSimilarPair(a, b, settings.similarityHammingMax)
            }

            val similarGroups = mutableListOf<PhotoGroup>()
            var simIndex = 1
            for (cluster in rawSimilarClusters) {
                val sorted = cluster.sortedWith(
                    compareByDescending<ScannedPhoto> { it.sharpnessScore }
                        .thenByDescending { it.pixelCount }
                        .thenByDescending { it.sizeBytes }
                )
                val sharpest = sorted.first()
                val confidence = averageGroupConfidence(sharpest, sorted.drop(1))
                val dateLabel = if (settings.sameDayConsecutiveOnly) {
                    formatDayLabel(sharpest.effectiveTimestamp)
                } else null
                similarGroups.add(
                    PhotoGroup(
                        id = "sim_${simIndex++}",
                        category = PhotoCategory.SIMILAR,
                        title = "Nhóm ảnh tương tự #${simIndex - 1} (${sorted.size} ảnh)",
                        photos = sorted,
                        bestPhotoUri = sharpest.uri,
                        matchConfidencePercent = confidence,
                        recommendationNoteVi = "Tương đồng ~$confidence% • Gợi ý giữ bức sắc nét nhất, bấm Phân tích AI để soi nhắm mắt & ánh sáng",
                        groupDateLabel = dateLabel
                    )
                )
            }

            // 3. Bokeh-Safe Blurry & Exposure-Defect Photos
            val blurryPhotos = uniqueCandidates
                .filter { photo ->
                    photo.sharpnessScore < settings.blurThreshold.toDouble() ||
                        photo.localIssue == LocalPhotoIssue.UNDEREXPOSED ||
                        photo.localIssue == LocalPhotoIssue.OVEREXPOSED
                }
                .sortedBy { it.sharpnessScore }

            val blurryGroup = if (blurryPhotos.isNotEmpty()) {
                PhotoGroup(
                    id = "blur_all",
                    category = PhotoCategory.BLURRY,
                    title = "Ảnh mờ / lỗi ánh sáng (${blurryPhotos.size} ảnh)",
                    photos = blurryPhotos,
                    bestPhotoUri = null,
                    recommendationNoteVi = "Lọc mờ bảo vệ chân dung xóa phông (bokeh) kết hợp phát hiện rung tay, thiếu sáng & cháy sáng"
                )
            } else {
                null
            }

            return ScanSummary(
                totalPhotosScanned = photos.size,
                duplicateGroups = duplicateGroups.sortedByDescending { it.reclaimableBytes },
                similarGroups = similarGroups.sortedByDescending { it.reclaimableBytes },
                blurryGroup = blurryGroup,
                scannedAt = System.currentTimeMillis(),
                sourceLabel = sourceLabel,
                sameDayConsecutiveApplied = settings.sameDayConsecutiveOnly
            )
        }
    }
}
