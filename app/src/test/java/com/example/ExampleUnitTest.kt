package com.example

import com.example.data.local.ScanSettings
import com.example.engine.DuplicateMatchType
import com.example.engine.ImageAnalysisEngine
import com.example.engine.LocalPhotoIssue
import com.example.engine.ScannedPhoto
import com.example.ui.calculateRemainingDays
import com.example.ui.formatBytesVi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ExampleUnitTest {

    private fun epochMillis(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, monthZeroBased, day, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun photo(
        uri: String,
        sha: String,
        dHash: Long,
        vHash: Long = dHash,
        pHash: Long = dHash,
        colorSig: Long = 0L,
        sharpness: Double = 180.0,
        localIssue: LocalPhotoIssue = LocalPhotoIssue.NONE,
        size: Long = 2_000_000L,
        width: Int = 4000,
        height: Int = 3000,
        takenAt: Long = epochMillis(2026, Calendar.DECEMBER, 15, 10, 0, 0)
    ) = ScannedPhoto(
        uri = uri,
        treeUri = "content://tree/test",
        displayName = "$uri.jpg",
        mimeType = "image/jpeg",
        sizeBytes = size,
        lastModified = takenAt,
        takenAt = takenAt,
        width = width,
        height = height,
        sha256 = sha,
        dHash = dHash,
        vHash = vHash,
        pHash = pHash,
        colorSig = colorSig,
        sharpnessScore = sharpness,
        localIssue = localIssue,
        canDeleteOriginal = true
    )

    @Test
    fun buildScanSummary_detects256BitDuplicatesSimilarAndExposureDefects() {
        val photos = listOf(
            // Exact byte duplicates (same SHA-256)
            photo("dup_exact_1", sha = "aaa", dHash = 0x0000L, vHash = 0x0000L, pHash = 0x0000L, colorSig = 0x1111L, sharpness = 180.0, size = 3_000_000L),
            photo("dup_exact_2", sha = "aaa", dHash = 0x0000L, vHash = 0x0000L, pHash = 0x0000L, colorSig = 0x1111L, sharpness = 180.0, size = 3_000_000L),
            // Visual recompressed duplicate (different SHA-256, tiny DCT/dHash diff, same aspect & color)
            photo("dup_orig_hq", sha = "orig_hq", dHash = 0x5555_5555_0000L, vHash = 0x5555_5555_0000L, pHash = 0x5555_5555_0000L, colorSig = 0x2222L, sharpness = 240.0, size = 4_200_000L, width = 4000, height = 3000),
            photo("dup_recomp_lq", sha = "recomp_lq", dHash = 0x5555_5555_0001L, vHash = 0x5555_5555_0000L, pHash = 0x5555_5555_0001L, colorSig = 0x2222L, sharpness = 210.0, size = 900_000L, width = 2000, height = 1500),
            // Similar burst shots (5-bit frequency/gradient diff -> similar, NOT duplicate)
            photo("sim_sharp", sha = "bbb", dHash = 0xFFFF_0000_0000L, vHash = 0xFFFF_0000_0000L, pHash = 0xFFFF_0000_0000L, colorSig = 0x3333L, sharpness = 260.0, size = 2_500_000L),
            photo("sim_soft", sha = "ccc", dHash = 0xFFFF_0000_003FL, vHash = 0xFFFF_0000_003FL, pHash = 0xFFFF_0000_003FL, colorSig = 0x3333L, sharpness = 110.0, size = 2_400_000L),
            // Distinct blurry shot (low sharpness)
            photo("blur_1", sha = "ddd", dHash = -1L, vHash = -1L, pHash = -1L, colorSig = -1L, sharpness = 42.0, localIssue = LocalPhotoIssue.MOTION_BLUR, size = 1_500_000L),
            // Severe dark pocket shot caught by exposure anomaly detector
            photo("dark_pocket", sha = "eee", dHash = 0x0F0F_F0F0_0F0FL, vHash = 0x0F0F_F0F0_0F0FL, pHash = 0x0F0F_F0F0_0F0FL, colorSig = 0xAAAA_AAAAL, sharpness = 120.0, localIssue = LocalPhotoIssue.UNDEREXPOSED, size = 1_100_000L)
        )

        val summary = ImageAnalysisEngine.buildScanSummary(
            photos = photos,
            settings = ScanSettings(
                blurThreshold = 95f,
                similarityHammingMax = 10,
                sameDayConsecutiveOnly = false,
                detectRecompressedDuplicates = true
            ),
            sourceLabel = "Camera"
        )

        assertEquals(8, summary.totalPhotosScanned)
        assertEquals(2, summary.duplicateGroups.size)

        val recompressedGroup = summary.duplicateGroups.firstOrNull {
            it.duplicateMatchType == DuplicateMatchType.VISUAL_RECOMPRESSED
        }
        assertNotNull(recompressedGroup)
        assertEquals("dup_orig_hq", recompressedGroup!!.bestPhotoUri)
        assertEquals(setOf("dup_recomp_lq"), recompressedGroup.recommendedDeleteUris)
        assertTrue((recompressedGroup.matchConfidencePercent ?: 0) >= 95)

        assertEquals(1, summary.similarGroups.size)
        assertEquals("sim_sharp", summary.similarGroups.first().bestPhotoUri)
        assertEquals(setOf("sim_soft"), summary.similarGroups.first().recommendedDeleteUris)
        assertTrue((summary.similarGroups.first().matchConfidencePercent ?: 0) in 80..95)

        assertNotNull(summary.blurryGroup)
        assertEquals(2, summary.blurryCandidateCount)
        val blurryUris = summary.blurryGroup!!.photos.map { it.uri }.toSet()
        assertEquals(setOf("blur_1", "dark_pocket"), blurryUris)
    }

    @Test
    fun buildScanSummary_sameDayConsecutiveMode_onlyMatchesConsecutiveSameDayShots() {
        val day1Morning1 = epochMillis(2026, Calendar.DECEMBER, 15, 9, 0, 1)
        val day1Morning2 = epochMillis(2026, Calendar.DECEMBER, 15, 9, 0, 3)
        val day1Noon1 = epochMillis(2026, Calendar.DECEMBER, 15, 12, 0, 0)
        val day1Noon2 = epochMillis(2026, Calendar.DECEMBER, 15, 12, 5, 0)
        val day1Noon3 = epochMillis(2026, Calendar.DECEMBER, 15, 12, 10, 0)
        val day1Evening = epochMillis(2026, Calendar.DECEMBER, 15, 18, 0, 0)
        val day2Morning = epochMillis(2026, Calendar.DECEMBER, 16, 9, 0, 1)

        val photos = listOf(
            photo("burst_1", sha = "same_a", dHash = 0x1010L, takenAt = day1Morning1),
            photo("burst_2", sha = "same_a", dHash = 0x1010L, takenAt = day1Morning2),
            photo("other_1", sha = "u1", dHash = 0xAAAA_0000L, takenAt = day1Noon1),
            photo("other_2", sha = "u2", dHash = 0x0000_AAAAL, takenAt = day1Noon2),
            photo("other_3", sha = "u3", dHash = 0xFFFF_FFFFL, takenAt = day1Noon3),
            photo("later_same_day", sha = "same_a", dHash = 0x1010L, takenAt = day1Evening),
            photo("next_day", sha = "same_a", dHash = 0x1010L, takenAt = day2Morning)
        )

        val consecutiveSummary = ImageAnalysisEngine.buildScanSummary(
            photos = photos,
            settings = ScanSettings(sameDayConsecutiveOnly = true, detectRecompressedDuplicates = true),
            sourceLabel = "Camera"
        )

        assertTrue(consecutiveSummary.sameDayConsecutiveApplied)
        assertEquals(1, consecutiveSummary.duplicateGroups.size)
        val groupUris = consecutiveSummary.duplicateGroups.first().photos.map { it.uri }.toSet()
        assertEquals(setOf("burst_1", "burst_2"), groupUris)
        assertFalse("later_same_day" in groupUris)
        assertFalse("next_day" in groupUris)
        assertNotNull(consecutiveSummary.duplicateGroups.first().groupDateLabel)
    }

    @Test
    fun trashRetentionCountdown_andByteFormatter_workAccurately() {
        val now = 1_000_000_000L
        val thirtyDaysLater = now + 30L * 24 * 60 * 60 * 1000L
        assertEquals(30, calculateRemainingDays(thirtyDaysLater, now))
        assertEquals(0, calculateRemainingDays(now - 5_000L, now))
        assertTrue(formatBytesVi(2 * 1024 * 1024L).contains("MB"))
    }
}
