package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.scanPrefsDataStore by preferencesDataStore(name = "lumina_scan_prefs")

data class ScanSettings(
    val blurThreshold: Float = 95f,
    val similarityHammingMax: Int = 10,
    val autoSelectWeakShots: Boolean = true,
    val sameDayConsecutiveOnly: Boolean = false,
    val detectRecompressedDuplicates: Boolean = true
)

class ScanPreferencesRepository(private val context: Context) {
    private object Keys {
        val BLUR_THRESHOLD = floatPreferencesKey("blur_threshold")
        val SIMILARITY_HAMMING_MAX = intPreferencesKey("similarity_hamming_max")
        val AUTO_SELECT_WEAK_SHOTS = booleanPreferencesKey("auto_select_weak_shots")
        val SAME_DAY_CONSECUTIVE_ONLY = booleanPreferencesKey("same_day_consecutive_only")
        val DETECT_RECOMPRESSED_DUPLICATES = booleanPreferencesKey("detect_recompressed_duplicates")
    }

    val settingsFlow: Flow<ScanSettings> = context.scanPrefsDataStore.data.map { prefs ->
        ScanSettings(
            blurThreshold = prefs[Keys.BLUR_THRESHOLD] ?: 95f,
            similarityHammingMax = prefs[Keys.SIMILARITY_HAMMING_MAX] ?: 10,
            autoSelectWeakShots = prefs[Keys.AUTO_SELECT_WEAK_SHOTS] ?: true,
            sameDayConsecutiveOnly = prefs[Keys.SAME_DAY_CONSECUTIVE_ONLY] ?: false,
            detectRecompressedDuplicates = prefs[Keys.DETECT_RECOMPRESSED_DUPLICATES] ?: true
        )
    }

    suspend fun updateBlurThreshold(value: Float) {
        context.scanPrefsDataStore.edit { prefs ->
            prefs[Keys.BLUR_THRESHOLD] = value.coerceIn(35f, 220f)
        }
    }

    suspend fun updateSimilarityHammingMax(value: Int) {
        context.scanPrefsDataStore.edit { prefs ->
            prefs[Keys.SIMILARITY_HAMMING_MAX] = value.coerceIn(4, 16)
        }
    }

    suspend fun updateAutoSelectWeakShots(enabled: Boolean) {
        context.scanPrefsDataStore.edit { prefs ->
            prefs[Keys.AUTO_SELECT_WEAK_SHOTS] = enabled
        }
    }

    suspend fun updateSameDayConsecutiveOnly(enabled: Boolean) {
        context.scanPrefsDataStore.edit { prefs ->
            prefs[Keys.SAME_DAY_CONSECUTIVE_ONLY] = enabled
        }
    }

    suspend fun updateDetectRecompressedDuplicates(enabled: Boolean) {
        context.scanPrefsDataStore.edit { prefs ->
            prefs[Keys.DETECT_RECOMPRESSED_DUPLICATES] = enabled
        }
    }
}
