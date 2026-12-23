package com.example.engine

enum class PhotoCategory(val code: String) {
    DUPLICATE("DUPLICATE"),
    SIMILAR("SIMILAR"),
    BLURRY("BLURRY");

    companion object {
        fun fromCode(code: String): PhotoCategory =
            entries.firstOrNull { it.code == code } ?: SIMILAR
    }
}

enum class DuplicateMatchType {
    EXACT_BYTE,
    VISUAL_RECOMPRESSED
}

enum class LocalPhotoIssue(val code: String, val labelVi: String) {
    NONE("NONE", ""),
    MOTION_BLUR("MOTION_BLUR", "Rung tay"),
    OUT_OF_FOCUS("OUT_OF_FOCUS", "Mờ nhòe"),
    UNDEREXPOSED("UNDEREXPOSED", "Thiếu sáng"),
    OVEREXPOSED("OVEREXPOSED", "Cháy sáng");

    companion object {
        fun fromCode(code: String?): LocalPhotoIssue =
            entries.firstOrNull { it.code == code } ?: NONE
    }
}

data class AiPhotoAssessment(
    val isBestShot: Boolean,
    val isBlurry: Boolean,
    val eyesClosed: Boolean,
    val badLighting: Boolean = false,
    val awkwardFraming: Boolean = false,
    val subjectTagVi: String = "",
    val sharpnessRating: Int = 0,
    val compositionRating: Int = 0,
    val qualityScore: Int,
    val reasonVi: String
)

data class ScannedPhoto(
    val uri: String,
    val treeUri: String?,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val takenAt: Long = lastModified,
    val width: Int,
    val height: Int,
    val sha256: String,
    val dHash: Long,
    val vHash: Long = 0L,
    val pHash: Long = 0L,
    val colorSig: Long = 0L,
    val sharpnessScore: Double,
    val localIssue: LocalPhotoIssue = LocalPhotoIssue.NONE,
    val canDeleteOriginal: Boolean,
    val aiAssessment: AiPhotoAssessment? = null
) {
    val effectiveTimestamp: Long
        get() = if (takenAt > 0L) takenAt else lastModified

    val pixelCount: Long
        get() = width.toLong() * height.toLong()

    val aspectRatio: Double
        get() = if (height > 0) width.toDouble() / height.toDouble() else 1.0
}

data class PhotoGroup(
    val id: String,
    val category: PhotoCategory,
    val title: String,
    val photos: List<ScannedPhoto>,
    val bestPhotoUri: String?,
    val duplicateMatchType: DuplicateMatchType? = null,
    val matchConfidencePercent: Int? = null,
    val recommendationNoteVi: String? = null,
    val groupDateLabel: String? = null,
    val aiAnalyzed: Boolean = false,
    val aiSummaryVi: String? = null,
    val isAiLoading: Boolean = false,
    val aiError: String? = null
) {
    val totalBytes: Long get() = photos.sumOf { it.sizeBytes }

    val recommendedDeleteUris: Set<String>
        get() = when (category) {
            PhotoCategory.BLURRY -> photos
                .filter { photo ->
                    val ai = photo.aiAssessment
                    if (ai != null) {
                        !ai.isBestShot && (ai.isBlurry || ai.eyesClosed || ai.badLighting || ai.awkwardFraming || ai.qualityScore < 65)
                    } else {
                        photo.uri != bestPhotoUri
                    }
                }
                .map { it.uri }
                .toSet()

            PhotoCategory.DUPLICATE, PhotoCategory.SIMILAR ->
                photos.filter { it.uri != bestPhotoUri }.map { it.uri }.toSet()
        }

    val reclaimableBytes: Long
        get() = photos.filter { it.uri in recommendedDeleteUris }.sumOf { it.sizeBytes }
}

data class ScanProgress(
    val isScanning: Boolean = false,
    val stageLabel: String = "",
    val processed: Int = 0,
    val total: Int = 0
) {
    val fraction: Float
        get() = if (total <= 0) 0f else (processed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

data class ScanSummary(
    val totalPhotosScanned: Int = 0,
    val duplicateGroups: List<PhotoGroup> = emptyList(),
    val similarGroups: List<PhotoGroup> = emptyList(),
    val blurryGroup: PhotoGroup? = null,
    val scannedAt: Long = 0L,
    val sourceLabel: String = "",
    val sameDayConsecutiveApplied: Boolean = false
) {
    val duplicateCandidateCount: Int
        get() = duplicateGroups.sumOf { it.recommendedDeleteUris.size }
    val similarCandidateCount: Int
        get() = similarGroups.sumOf { it.recommendedDeleteUris.size }
    val blurryCandidateCount: Int
        get() = blurryGroup?.photos?.size ?: 0

    val duplicateReclaimableBytes: Long get() = duplicateGroups.sumOf { it.reclaimableBytes }
    val similarReclaimableBytes: Long get() = similarGroups.sumOf { it.reclaimableBytes }
    val blurryReclaimableBytes: Long get() = blurryGroup?.reclaimableBytes ?: 0L

    val totalReclaimableBytes: Long
        get() = duplicateReclaimableBytes + similarReclaimableBytes + blurryReclaimableBytes

    val totalIssueCount: Int
        get() = duplicateCandidateCount + similarCandidateCount + blurryCandidateCount
}
