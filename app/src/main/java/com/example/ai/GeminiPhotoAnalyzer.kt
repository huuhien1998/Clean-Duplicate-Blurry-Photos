package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import com.example.engine.AiPhotoAssessment
import com.example.engine.LocalPhotoIssue
import com.example.engine.PhotoCategory
import com.example.engine.ScannedPhoto
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.max

private const val TAG = "GeminiPhotoAnalyzer"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_BATCH_IMAGES = 6
private const val AI_THUMBNAIL_MAX_PX = 512

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiGroupAnalysisResult(
    val bestPhotoUri: String?,
    val summaryVi: String,
    val assessmentsByUri: Map<String, AiPhotoAssessment>
)

class GeminiPhotoAnalyzer(private val context: Context) {

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "bestPhotoIndex" to Schema.integer(
                description = "0-based index of the single best photo to keep, or -1 if all photos are poor quality blurry/defective shots"
            ),
            "groupSummaryVi" to Schema.string(
                description = "Short 1-sentence Vietnamese summary explaining the best-shot choice and key defects detected"
            ),
            "photos" to Schema.array(
                description = "Detailed visual evaluation for every input photo in matching order",
                items = Schema.obj(
                    properties = mapOf(
                        "index" to Schema.integer(description = "0-based photo index"),
                        "isBlurry" to Schema.boolean(description = "True if the main subject is out of focus or has motion blur (ignore intentional background bokeh when the subject is sharp)"),
                        "eyesClosed" to Schema.boolean(description = "True if a main human subject has closed or blinking eyes"),
                        "badLighting" to Schema.boolean(description = "True if severely underexposed/dark, harshly backlit, or blown-out overexposed"),
                        "awkwardFraming" to Schema.boolean(description = "True if accidental pocket shot, badly tilted horizon, cut-off subject, or awkward expression"),
                        "subjectTagVi" to Schema.string(description = "1-3 word Vietnamese scene tag e.g. Chân dung, Phong cảnh, Đồ ăn, Tài liệu, Thú cưng, Đời thường"),
                        "sharpnessRating" to Schema.integer(description = "Subject focus sharpness score from 0 to 100"),
                        "compositionRating" to Schema.integer(description = "Framing, lighting, and expression score from 0 to 100"),
                        "qualityScore" to Schema.integer(description = "Overall photo quality score from 0 to 100"),
                        "reasonVi" to Schema.string(description = "Concise Vietnamese explanation under 12 words")
                    )
                )
            )
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = analysisSchema
        maxOutputTokens = 6144
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    /**
     * Analyzes all photos in a group, automatically chunking large groups into batches of 6
     * and synthesizing a single consistent champion bestPhotoUri across all chunks.
     */
    suspend fun analyzePhotoGroup(
        category: PhotoCategory,
        photos: List<ScannedPhoto>
    ): AiGroupAnalysisResult = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) {
            throw IllegalArgumentException("Không có ảnh để phân tích.")
        }

        val chunks = photos.chunked(MAX_BATCH_IMAGES)
        if (chunks.size == 1) {
            return@withContext analyzeSingleBatch(category, chunks.first())
        }

        val mergedAssessments = LinkedHashMap<String, AiPhotoAssessment>()
        val chunkWinners = mutableListOf<ScannedPhoto>()
        var lastSummary = ""

        for (chunk in chunks) {
            currentCoroutineContext().ensureActive()
            val batchResult = analyzeSingleBatch(category, chunk)
            mergedAssessments.putAll(batchResult.assessmentsByUri)
            lastSummary = batchResult.summaryVi
            val winnerUri = batchResult.bestPhotoUri
            if (winnerUri != null) {
                chunk.firstOrNull { it.uri == winnerUri }?.let { chunkWinners.add(it) }
            }
        }

        // Determine overall champion across chunks
        val finalBestUri = if (category == PhotoCategory.BLURRY) {
            chunkWinners.maxByOrNull { mergedAssessments[it.uri]?.qualityScore ?: 0 }?.uri
        } else if (chunkWinners.size >= 2) {
            // Run a final champion-vs-champion comparison on the top winners from each chunk
            val finalistResult = analyzeSingleBatch(category, chunkWinners.take(MAX_BATCH_IMAGES))
            finalistResult.assessmentsByUri.forEach { (uri, assessment) ->
                mergedAssessments[uri] = assessment
            }
            lastSummary = finalistResult.summaryVi
            finalistResult.bestPhotoUri
        } else {
            chunkWinners.firstOrNull()?.uri
                ?: mergedAssessments.entries.maxByOrNull { it.value.qualityScore }?.key
        }

        // Normalize isBestShot flag across merged assessments
        val normalized = mergedAssessments.mapValues { (uri, a) ->
            a.copy(isBestShot = (uri == finalBestUri))
        }

        AiGroupAnalysisResult(
            bestPhotoUri = finalBestUri,
            summaryVi = lastSummary.ifBlank {
                "AI đã hoàn tất chấm điểm toàn bộ ${photos.size} ảnh và chọn ra bức xuất sắc nhất."
            },
            assessmentsByUri = normalized
        )
    }

    private suspend fun analyzeSingleBatch(
        category: PhotoCategory,
        batch: List<ScannedPhoto>
    ): AiGroupAnalysisResult {
        val loadedBitmaps = mutableListOf<Pair<ScannedPhoto, Bitmap>>()

        try {
            for (photo in batch) {
                val bmp = decodeUprightCompactBitmap(Uri.parse(photo.uri))
                if (bmp != null) {
                    loadedBitmaps.add(photo to bmp)
                }
            }

            if (loadedBitmaps.isEmpty()) {
                throw IllegalStateException("Không thể đọc dữ liệu hình ảnh để gửi AI phân tích.")
            }

            val instructionText = when (category) {
                PhotoCategory.BLURRY ->
                    "Bạn là chuyên gia thẩm định ảnh chuyên nghiệp. Hãy đánh giá chi tiết từng ảnh từ chỉ số 0..${loadedBitmaps.lastIndex}. " +
                        "Lưu ý QUAN TRỌNG: phân biệt rõ chân dung xóa phông nghệ thuật (bokeh có chủ thể sắc nét -> isBlurry = false) với ảnh bị mờ/rung tay/trượt nét thật sự (isBlurry = true). " +
                        "Đồng thời phát hiện người nhắm mắt (eyesClosed), lỗi ánh sáng/tối/cháy sáng (badLighting), lỗi bố cục/chụp nhầm (awkwardFraming), gắn thẻ chủ thể ngắn (subjectTagVi), chấm điểm sharpnessRating, compositionRating và qualityScore (0-100). " +
                        "Nếu có ảnh thật sự đẹp và sắc nét đáng giữ lại thì đặt bestPhotoIndex = chỉ số ảnh đó; nếu tất cả đều kém chất lượng đặt bestPhotoIndex = -1."
                PhotoCategory.SIMILAR, PhotoCategory.DUPLICATE ->
                    "Bạn là chuyên gia nhiếp ảnh. Hãy so sánh kỹ ${loadedBitmaps.size} ảnh theo chỉ số 0..${loadedBitmaps.lastIndex} để chọn DUY NHẤT 1 ảnh đẹp nhất giữ lại (bestPhotoIndex). " +
                        "Tiêu chí ưu tiên: (1) chủ thể nét nhất (bảo vệ xóa phông bokeh đẹp), (2) mắt mở tự nhiên & biểu cảm tốt (không nhắm mắt), (3) ánh sáng hài hòa không cháy/tối, (4) bố cục cân đối & độ phân giải tốt. " +
                        "Trả về đầy đủ isBlurry, eyesClosed, badLighting, awkwardFraming, subjectTagVi, sharpnessRating, compositionRating, qualityScore (0-100) và lý do ngắn gọn bằng tiếng Việt (reasonVi dưới 12 từ)."
            }

            val prompt = content {
                text(instructionText)
                loadedBitmaps.forEachIndexed { idx, (photo, bmp) ->
                    val localHint = if (photo.localIssue != LocalPhotoIssue.NONE) {
                        ", cảnh báo cục bộ=${photo.localIssue.labelVi}"
                    } else ""
                    text(
                        "Ảnh #$idx (${photo.displayName}, ${photo.width}×${photo.height}, điểm nét vùng=${photo.sharpnessScore.toInt()}$localHint):"
                    )
                    image(bmp)
                }
            }

            val rawJson = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            if (rawJson.isBlank()) {
                throw IllegalStateException("Gemini AI trả về phản hồi trống.")
            }

            return parseAnalysisJson(rawJson, loadedBitmaps.map { it.first })
        } finally {
            loadedBitmaps.forEach { (_, bmp) ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun parseAnalysisJson(
        jsonString: String,
        photos: List<ScannedPhoto>
    ): AiGroupAnalysisResult {
        val root = JSONObject(jsonString)
        val bestIdx = root.optInt("bestPhotoIndex", -1)
        val summaryVi = root.optString(
            "groupSummaryVi",
            "AI đã hoàn tất đánh giá độ nét, ánh sáng, bố cục và biểu cảm."
        )
        val bestUri = if (bestIdx in photos.indices) photos[bestIdx].uri else null

        val assessments = mutableMapOf<String, AiPhotoAssessment>()
        val itemsArray = root.optJSONArray("photos")
        if (itemsArray != null) {
            for (i in 0 until itemsArray.length()) {
                val obj = itemsArray.optJSONObject(i) ?: continue
                val idx = obj.optInt("index", i)
                if (idx !in photos.indices) continue
                val uri = photos[idx].uri
                val quality = obj.optInt("qualityScore", 50).coerceIn(0, 100)
                assessments[uri] = AiPhotoAssessment(
                    isBestShot = (idx == bestIdx),
                    isBlurry = obj.optBoolean("isBlurry", false),
                    eyesClosed = obj.optBoolean("eyesClosed", false),
                    badLighting = obj.optBoolean("badLighting", false),
                    awkwardFraming = obj.optBoolean("awkwardFraming", false),
                    subjectTagVi = obj.optString("subjectTagVi", "").trim(),
                    sharpnessRating = obj.optInt("sharpnessRating", quality).coerceIn(0, 100),
                    compositionRating = obj.optInt("compositionRating", quality).coerceIn(0, 100),
                    qualityScore = quality,
                    reasonVi = obj.optString("reasonVi", "").ifBlank {
                        if (idx == bestIdx) "Ảnh nét, ánh sáng và bố cục tốt nhất" else "Chất lượng thấp hơn ảnh chính"
                    }
                )
            }
        }

        if (bestUri != null && bestUri !in assessments) {
            assessments[bestUri] = AiPhotoAssessment(
                isBestShot = true,
                isBlurry = false,
                eyesClosed = false,
                qualityScore = 92,
                sharpnessRating = 92,
                compositionRating = 90,
                reasonVi = "AI đề xuất giữ lại"
            )
        }

        return AiGroupAnalysisResult(
            bestPhotoUri = bestUri,
            summaryVi = summaryVi,
            assessmentsByUri = assessments
        )
    }

    private fun readExifRotationDegrees(uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private fun decodeUprightCompactBitmap(uri: Uri): Bitmap? {
        return try {
            val rotation = readExifRotationDegrees(uri)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            while (maxDim / sample > AI_THUMBNAIL_MAX_PX * 2) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null

            val upright = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated !== decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }

            val scale = AI_THUMBNAIL_MAX_PX.toFloat() / max(upright.width, upright.height).toFloat()
            if (scale < 1f) {
                val w = (upright.width * scale).toInt().coerceAtLeast(64)
                val h = (upright.height * scale).toInt().coerceAtLeast(64)
                val scaled = Bitmap.createScaledBitmap(upright, w, h, true)
                if (scaled !== upright) upright.recycle()
                scaled
            } else {
                upright
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed decoding upright bitmap for Gemini: $uri", e)
            null
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }
}
