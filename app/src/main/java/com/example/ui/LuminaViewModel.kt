package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GeminiPhotoAnalyzer
import com.example.data.local.LuminaDatabase
import com.example.data.local.ScanPreferencesRepository
import com.example.data.local.ScanSettings
import com.example.data.local.TrashItemEntity
import com.example.data.local.WatchedFolderEntity
import com.example.data.trash.TrashVaultRepository
import com.example.engine.ImageAnalysisEngine
import com.example.engine.PhotoCategory
import com.example.engine.PhotoGroup
import com.example.engine.ScanProgress
import com.example.engine.ScanSummary
import com.example.engine.ScannedPhoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "LuminaViewModel"

enum class MainTab {
    SCAN,
    CLEANUP,
    TRASH
}

sealed interface PreviewTarget {
    data class Scanned(
        val photo: ScannedPhoto,
        val category: PhotoCategory,
        val isBestShot: Boolean,
        val isSelected: Boolean
    ) : PreviewTarget

    data class Trashed(
        val item: TrashItemEntity
    ) : PreviewTarget
}

data class LuminaUiState(
    val activeTab: MainTab = MainTab.SCAN,
    val cleanupCategory: PhotoCategory = PhotoCategory.SIMILAR,
    val scanProgress: ScanProgress = ScanProgress(),
    val scanSummary: ScanSummary = ScanSummary(),
    val selectedPhotoUris: Set<String> = emptySet(),
    val selectedTrashIds: Set<Long> = emptySet(),
    val isBatchAiRunning: Boolean = false,
    val isTrashActionRunning: Boolean = false,
    val previewTarget: PreviewTarget? = null,
    val showSettingsSheet: Boolean = false,
    val showEmptyTrashDialog: Boolean = false,
    val snackbarMessage: String? = null,
    val scanError: String? = null
)

class LuminaViewModel(application: Application) : AndroidViewModel(application) {
    private val db = LuminaDatabase.getInstance(application)
    private val dao = db.luminaDao()
    private val prefsRepo = ScanPreferencesRepository(application)
    private val analysisEngine = ImageAnalysisEngine(application, dao)
    private val aiAnalyzer = GeminiPhotoAnalyzer(application)
    private val trashRepo = TrashVaultRepository(application, dao)

    val watchedFolders: StateFlow<List<WatchedFolderEntity>> = dao.observeWatchedFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trashItems: StateFlow<List<TrashItemEntity>> = trashRepo.trashItemsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val scanSettings: StateFlow<ScanSettings> = prefsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ScanSettings())

    private val _uiState = MutableStateFlow(LuminaUiState())
    val uiState: StateFlow<LuminaUiState> = _uiState.asStateFlow()

    private var activeScanJob: Job? = null
    private var activeBatchAiJob: Job? = null
    private var lastPickedUris: List<Uri> = emptyList()
    private var lastScannedPhotos: List<ScannedPhoto> = emptyList()
    private var lastSourceLabel: String = ""

    init {
        viewModelScope.launch {
            val purged = trashRepo.purgeExpiredItems()
            if (purged > 0) {
                showSnackbar("Đã tự động dọn $purged ảnh quá hạn 30 ngày trong thùng rác.")
            }
            // Prune scan cache older than 14 days
            dao.pruneOldCache(System.currentTimeMillis() - 14L * 24 * 60 * 60 * 1000L)
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == MainTab.TRASH) {
            viewModelScope.launch {
                trashRepo.purgeExpiredItems()
            }
        }
    }

    fun openCategoryReview(category: PhotoCategory) {
        _uiState.update {
            it.copy(
                activeTab = MainTab.CLEANUP,
                cleanupCategory = category
            )
        }
    }

    fun selectCleanupCategory(category: PhotoCategory) {
        _uiState.update { it.copy(cleanupCategory = category) }
    }

    fun onFolderPicked(treeUri: Uri) {
        viewModelScope.launch {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                getApplication<Application>().contentResolver.takePersistableUriPermission(treeUri, flags)
            } catch (e: SecurityException) {
                Log.w(TAG, "Persistable write permission unavailable; trying read-only", e)
                runCatching {
                    getApplication<Application>().contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }

            val name = analysisEngine.resolveFolderDisplayName(treeUri)
            dao.upsertFolder(
                WatchedFolderEntity(
                    treeUri = treeUri.toString(),
                    displayName = name,
                    lastScannedAt = 0L,
                    photoCount = 0
                )
            )
            lastPickedUris = emptyList()
            showSnackbar("Đã thêm thư mục \"$name\". Đang bắt đầu quét ảnh...")
            scanAllFolders()
        }
    }

    fun removeWatchedFolder(treeUri: String) {
        viewModelScope.launch {
            dao.deleteFolder(treeUri)
            runCatching {
                getApplication<Application>().contentResolver.releasePersistableUriPermission(
                    Uri.parse(treeUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            showSnackbar("Đã gỡ thư mục khỏi danh sách quét.")
        }
    }

    fun scanAllFolders() {
        activeScanJob?.cancel()
        activeScanJob = viewModelScope.launch {
            val folders = dao.getWatchedFoldersOnce()
            if (folders.isEmpty()) {
                if (lastPickedUris.isNotEmpty()) {
                    scanPickedPhotos(lastPickedUris)
                } else {
                    showSnackbar("Hãy chọn ít nhất 1 thư mục ảnh để bắt đầu quét.")
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    scanError = null,
                    scanProgress = ScanProgress(
                        isScanning = true,
                        stageLabel = "Khởi động lõi phân tích đa luồng...",
                        processed = 0,
                        total = 0
                    )
                )
            }

            try {
                val settings = scanSettings.value
                val output = analysisEngine.scanFolders(
                    folders = folders,
                    settings = settings,
                    onProgress = { progress ->
                        _uiState.update { it.copy(scanProgress = progress) }
                    }
                )
                val summary = output.summary
                val counts = output.countPerFolder
                lastScannedPhotos = output.scannedPhotos
                lastSourceLabel = summary.sourceLabel

                val now = System.currentTimeMillis()
                for (folder in folders) {
                    dao.upsertFolder(
                        folder.copy(
                            lastScannedAt = now,
                            photoCount = counts[folder.treeUri] ?: 0
                        )
                    )
                }

                val autoSelection = if (settings.autoSelectWeakShots) {
                    computeDefaultWeakSelection(summary)
                } else {
                    emptySet()
                }

                val preferredCategory = pickFirstNonEmptyCategory(summary)
                _uiState.update {
                    it.copy(
                        scanProgress = ScanProgress(isScanning = false),
                        scanSummary = summary,
                        selectedPhotoUris = autoSelection,
                        cleanupCategory = preferredCategory,
                        scanError = null
                    )
                }

                val msg = if (summary.totalIssueCount > 0) {
                    "Quét xong ${summary.totalPhotosScanned} ảnh • Có thể tiết kiệm ${formatBytesVi(summary.totalReclaimableBytes)}"
                } else {
                    "Quét xong ${summary.totalPhotosScanned} ảnh • Thư viện rất gọn gàng!"
                }
                showSnackbar(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Folder scan failed", e)
                _uiState.update {
                    it.copy(
                        scanProgress = ScanProgress(isScanning = false),
                        scanError = e.localizedMessage ?: "Không thể quét thư mục đã chọn."
                    )
                }
            }
        }
    }

    fun scanPickedPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        lastPickedUris = uris
        activeScanJob?.cancel()
        activeScanJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    scanError = null,
                    scanProgress = ScanProgress(
                        isScanning = true,
                        stageLabel = "Đang phân tích ${uris.size} ảnh đã chọn...",
                        processed = 0,
                        total = uris.size
                    )
                )
            }
            try {
                val settings = scanSettings.value
                val output = analysisEngine.scanPickedUris(
                    uris = uris,
                    settings = settings,
                    onProgress = { progress ->
                        _uiState.update { it.copy(scanProgress = progress) }
                    }
                )
                val summary = output.summary
                lastScannedPhotos = output.scannedPhotos
                lastSourceLabel = summary.sourceLabel

                val autoSelection = if (settings.autoSelectWeakShots) {
                    computeDefaultWeakSelection(summary)
                } else {
                    emptySet()
                }
                _uiState.update {
                    it.copy(
                        scanProgress = ScanProgress(isScanning = false),
                        scanSummary = summary,
                        selectedPhotoUris = autoSelection,
                        cleanupCategory = pickFirstNonEmptyCategory(summary),
                        activeTab = MainTab.CLEANUP,
                        scanError = null
                    )
                }
                showSnackbar("Đã phân tích ${summary.totalPhotosScanned} ảnh chọn nhanh.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Picked photos scan failed", e)
                _uiState.update {
                    it.copy(
                        scanProgress = ScanProgress(isScanning = false),
                        scanError = e.localizedMessage ?: "Không thể phân tích lô ảnh đã chọn."
                    )
                }
            }
        }
    }

    fun analyzeGroupWithAi(groupId: String) {
        viewModelScope.launch {
            runAiForSingleGroup(groupId)
        }
    }

    fun analyzeAllInCurrentCategoryWithAi() {
        activeBatchAiJob?.cancel()
        activeBatchAiJob = viewModelScope.launch {
            val state = _uiState.value
            val groupsToAnalyze = when (state.cleanupCategory) {
                PhotoCategory.SIMILAR -> state.scanSummary.similarGroups.filter { !it.aiAnalyzed }
                PhotoCategory.BLURRY -> listOfNotNull(state.scanSummary.blurryGroup).filter { !it.aiAnalyzed }
                PhotoCategory.DUPLICATE -> state.scanSummary.duplicateGroups.filter { !it.aiAnalyzed }
            }
            if (groupsToAnalyze.isEmpty()) {
                showSnackbar("Tất cả nhóm trong mục này đã được AI đánh giá.")
                return@launch
            }

            _uiState.update { it.copy(isBatchAiRunning = true) }
            try {
                for (group in groupsToAnalyze) {
                    runAiForSingleGroup(group.id)
                }
            } finally {
                _uiState.update { it.copy(isBatchAiRunning = false) }
            }
        }
    }

    private suspend fun runAiForSingleGroup(groupId: String) {
        val targetGroup = findGroupById(_uiState.value.scanSummary, groupId) ?: return
        if (targetGroup.isAiLoading) return

        updateGroupInState(groupId) { it.copy(isAiLoading = true, aiError = null) }

        try {
            val result = aiAnalyzer.analyzePhotoGroup(
                category = targetGroup.category,
                photos = targetGroup.photos
            )

            updateGroupInState(groupId) { group ->
                val updatedPhotos = group.photos.map { photo ->
                    val ai = result.assessmentsByUri[photo.uri]
                    if (ai != null) photo.copy(aiAssessment = ai) else photo
                }
                group.copy(
                    photos = updatedPhotos,
                    bestPhotoUri = result.bestPhotoUri ?: group.bestPhotoUri,
                    aiAnalyzed = true,
                    aiSummaryVi = result.summaryVi,
                    isAiLoading = false,
                    aiError = null
                )
            }

            // Smart auto-selection update based on Gemini recommendation
            _uiState.update { current ->
                val updatedSelection = current.selectedPhotoUris.toMutableSet()
                val analyzedGroup = findGroupById(current.scanSummary, groupId)
                if (analyzedGroup != null) {
                    for (photo in analyzedGroup.photos) {
                        val ai = photo.aiAssessment
                        val isBest = (photo.uri == analyzedGroup.bestPhotoUri) || (ai?.isBestShot == true)
                        if (isBest) {
                            updatedSelection.remove(photo.uri)
                        } else if (analyzedGroup.category == PhotoCategory.BLURRY) {
                            if (ai == null || ai.isBlurry || ai.eyesClosed || ai.badLighting || ai.awkwardFraming || ai.qualityScore < 65) {
                                updatedSelection.add(photo.uri)
                            } else {
                                updatedSelection.remove(photo.uri)
                            }
                        } else {
                            updatedSelection.add(photo.uri)
                        }
                    }
                }
                current.copy(selectedPhotoUris = updatedSelection)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI group analysis timed out for $groupId", e)
            updateGroupInState(groupId) {
                it.copy(
                    isAiLoading = false,
                    aiError = "AI phản hồi quá thời gian chờ. Vui lòng thử lại."
                )
            }
        } catch (e: CancellationException) {
            updateGroupInState(groupId) { it.copy(isAiLoading = false) }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI group analysis failed for $groupId", e)
            val errMsg = e.localizedMessage ?: "Không thể kết nối AI Gemini để phân tích."
            updateGroupInState(groupId) {
                it.copy(isAiLoading = false, aiError = errMsg)
            }
            showSnackbar("Lỗi AI: $errMsg")
        }
    }

    fun togglePhotoSelection(uri: String) {
        _uiState.update { state ->
            val next = state.selectedPhotoUris.toMutableSet()
            if (!next.add(uri)) next.remove(uri)
            val updatedPreview = when (val preview = state.previewTarget) {
                is PreviewTarget.Scanned -> if (preview.photo.uri == uri) {
                    preview.copy(isSelected = uri in next)
                } else preview
                else -> preview
            }
            state.copy(selectedPhotoUris = next, previewTarget = updatedPreview)
        }
    }

    fun toggleGroupRecommendedSelection(groupId: String) {
        val state = _uiState.value
        val group = findGroupById(state.scanSummary, groupId) ?: return
        val recommended = group.recommendedDeleteUris
        val allGroupUris = group.photos.map { it.uri }.toSet()
        if (recommended.isEmpty()) return

        val isAlreadyExactRecommendation =
            recommended.all { it in state.selectedPhotoUris } &&
                (group.bestPhotoUri == null || group.bestPhotoUri !in state.selectedPhotoUris)

        _uiState.update { current ->
            val next = current.selectedPhotoUris.toMutableSet()
            if (isAlreadyExactRecommendation) {
                next.removeAll(allGroupUris)
            } else {
                next.removeAll(allGroupUris)
                next.addAll(recommended)
            }
            current.copy(selectedPhotoUris = next)
        }
    }

    fun selectWeakShotsInCategory(category: PhotoCategory) {
        val summary = _uiState.value.scanSummary
        val toSelect = when (category) {
            PhotoCategory.DUPLICATE -> summary.duplicateGroups.flatMap { it.recommendedDeleteUris }
            PhotoCategory.SIMILAR -> summary.similarGroups.flatMap { it.recommendedDeleteUris }
            PhotoCategory.BLURRY -> summary.blurryGroup?.recommendedDeleteUris.orEmpty()
        }
        val protectedBest = when (category) {
            PhotoCategory.DUPLICATE -> summary.duplicateGroups.mapNotNull { it.bestPhotoUri }.toSet()
            PhotoCategory.SIMILAR -> summary.similarGroups.mapNotNull { it.bestPhotoUri }.toSet()
            PhotoCategory.BLURRY -> summary.blurryGroup?.bestPhotoUri?.let { setOf(it) }.orEmpty()
        }
        _uiState.update { it.copy(selectedPhotoUris = (it.selectedPhotoUris + toSelect) - protectedBest) }
    }

    fun clearSelectionInCategory(category: PhotoCategory) {
        val summary = _uiState.value.scanSummary
        val toRemove = when (category) {
            PhotoCategory.DUPLICATE -> summary.duplicateGroups.flatMap { it.photos.map { p -> p.uri } }
            PhotoCategory.SIMILAR -> summary.similarGroups.flatMap { it.photos.map { p -> p.uri } }
            PhotoCategory.BLURRY -> summary.blurryGroup?.photos?.map { it.uri }.orEmpty()
        }.toSet()
        _uiState.update { it.copy(selectedPhotoUris = it.selectedPhotoUris - toRemove) }
    }

    fun moveSelectedPhotosToTrash() {
        val state = _uiState.value
        if (state.selectedPhotoUris.isEmpty() || state.isTrashActionRunning) return

        viewModelScope.launch {
            _uiState.update { it.copy(isTrashActionRunning = true) }
            try {
                val (photosByUri, categoryByUri) = collectAllScannedPhotos(state.scanSummary)
                val targetPhotos = state.selectedPhotoUris.mapNotNull { photosByUri[it] }
                val outcome = trashRepo.movePhotosToTrash(targetPhotos, categoryByUri)

                if (outcome.movedUris.isNotEmpty()) {
                    lastScannedPhotos = lastScannedPhotos.filterNot { it.uri in outcome.movedUris }
                }
                val prunedSummary = pruneDeletedUris(state.scanSummary, outcome.movedUris)
                _uiState.update {
                    it.copy(
                        scanSummary = prunedSummary,
                        selectedPhotoUris = it.selectedPhotoUris - outcome.movedUris,
                        isTrashActionRunning = false
                    )
                }

                val message = buildString {
                    if (outcome.movedCount > 0) {
                        append("Đã chuyển ${outcome.movedCount} ảnh (${formatBytesVi(outcome.freedBytes)}) vào thùng rác 30 ngày.")
                    }
                    if (outcome.skippedReadOnlyCount > 0) {
                        if (isNotEmpty()) append(" ")
                        append("${outcome.skippedReadOnlyCount} ảnh từ chọn nhanh chỉ xem trước — hãy chọn thư mục để xóa tệp gốc.")
                    }
                    if (outcome.failedCount > 0) {
                        if (isNotEmpty()) append(" ")
                        append("${outcome.failedCount} ảnh không xóa được do hạn chế quyền.")
                    }
                }.ifBlank { "Không có ảnh nào được chuyển vào thùng rác." }

                showSnackbar(message)
            } catch (e: Exception) {
                Log.e(TAG, "Move to trash failed", e)
                _uiState.update { it.copy(isTrashActionRunning = false) }
                showSnackbar("Lỗi chuyển thùng rác: ${e.localizedMessage ?: "Không xác định"}")
            }
        }
    }

    fun toggleTrashSelection(id: Long) {
        _uiState.update { state ->
            val next = state.selectedTrashIds.toMutableSet()
            if (!next.add(id)) next.remove(id)
            state.copy(selectedTrashIds = next)
        }
    }

    fun selectAllTrash() {
        val allIds = trashItems.value.map { it.id }.toSet()
        _uiState.update { it.copy(selectedTrashIds = allIds) }
    }

    fun clearTrashSelection() {
        _uiState.update { it.copy(selectedTrashIds = emptySet()) }
    }

    fun restoreSelectedTrash() {
        val selectedIds = _uiState.value.selectedTrashIds
        val targets = trashItems.value.filter { it.id in selectedIds }
        restoreTrashList(targets)
    }

    fun restoreSingleTrash(item: TrashItemEntity) {
        restoreTrashList(listOf(item))
    }

    private fun restoreTrashList(targets: List<TrashItemEntity>) {
        if (targets.isEmpty() || _uiState.value.isTrashActionRunning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTrashActionRunning = true) }
            try {
                val outcome = trashRepo.restoreItems(targets)
                val restoredIds = targets.map { it.id }.toSet()
                _uiState.update {
                    it.copy(
                        selectedTrashIds = it.selectedTrashIds - restoredIds,
                        previewTarget = if (it.previewTarget is PreviewTarget.Trashed &&
                            it.previewTarget.item.id in restoredIds
                        ) null else it.previewTarget,
                        isTrashActionRunning = false
                    )
                }
                val msg = when {
                    outcome.restoredCount > 0 && outcome.restoredToGalleryFallbackCount > 0 ->
                        "Đã khôi phục ${outcome.restoredCount} ảnh (lưu tại thư mục Pictures/LuminaRestored)."
                    outcome.restoredCount > 0 ->
                        "Đã khôi phục thành công ${outcome.restoredCount} ảnh về thư mục gốc."
                    else ->
                        "Không thể khôi phục ảnh đã chọn."
                }
                showSnackbar(msg)
            } catch (e: Exception) {
                Log.e(TAG, "Restore trash failed", e)
                _uiState.update { it.copy(isTrashActionRunning = false) }
                showSnackbar("Lỗi khôi phục: ${e.localizedMessage ?: "Không xác định"}")
            }
        }
    }

    fun permanentlyDeleteSelectedTrash() {
        val selectedIds = _uiState.value.selectedTrashIds
        val targets = trashItems.value.filter { it.id in selectedIds }
        permanentlyDeleteList(targets)
    }

    fun permanentlyDeleteSingleTrash(item: TrashItemEntity) {
        permanentlyDeleteList(listOf(item))
    }

    private fun permanentlyDeleteList(targets: List<TrashItemEntity>) {
        if (targets.isEmpty() || _uiState.value.isTrashActionRunning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTrashActionRunning = true) }
            try {
                val deletedBytes = targets.sumOf { it.sizeBytes }
                val count = trashRepo.permanentlyDeleteItems(targets)
                val ids = targets.map { it.id }.toSet()
                _uiState.update {
                    it.copy(
                        selectedTrashIds = it.selectedTrashIds - ids,
                        previewTarget = if (it.previewTarget is PreviewTarget.Trashed &&
                            it.previewTarget.item.id in ids
                        ) null else it.previewTarget,
                        isTrashActionRunning = false
                    )
                }
                showSnackbar("Đã xóa vĩnh viễn $count ảnh • Giải phóng ${formatBytesVi(deletedBytes)}.")
            } catch (e: Exception) {
                Log.e(TAG, "Permanent delete failed", e)
                _uiState.update { it.copy(isTrashActionRunning = false) }
                showSnackbar("Lỗi xóa vĩnh viễn: ${e.localizedMessage ?: "Không xác định"}")
            }
        }
    }

    fun showEmptyTrashDialog(show: Boolean) {
        _uiState.update { it.copy(showEmptyTrashDialog = show) }
    }

    fun confirmEmptyTrash() {
        viewModelScope.launch {
            _uiState.update { it.copy(showEmptyTrashDialog = false, isTrashActionRunning = true) }
            val bytes = trashItems.value.sumOf { it.sizeBytes }
            val count = trashRepo.emptyTrash()
            _uiState.update {
                it.copy(
                    selectedTrashIds = emptySet(),
                    previewTarget = null,
                    isTrashActionRunning = false
                )
            }
            showSnackbar("Đã dọn sạch $count ảnh trong thùng rác (${formatBytesVi(bytes)}).")
        }
    }

    fun openScannedPreview(photo: ScannedPhoto, category: PhotoCategory, isBestShot: Boolean) {
        val selected = photo.uri in _uiState.value.selectedPhotoUris
        _uiState.update {
            it.copy(previewTarget = PreviewTarget.Scanned(photo, category, isBestShot, selected))
        }
    }

    fun openTrashedPreview(item: TrashItemEntity) {
        _uiState.update { it.copy(previewTarget = PreviewTarget.Trashed(item)) }
    }

    fun closePreview() {
        _uiState.update { it.copy(previewTarget = null) }
    }

    fun setShowSettingsSheet(show: Boolean) {
        _uiState.update { it.copy(showSettingsSheet = show) }
    }

    fun updateBlurThreshold(value: Float) {
        viewModelScope.launch { prefsRepo.updateBlurThreshold(value) }
    }

    fun updateSimilarityHammingMax(value: Int) {
        viewModelScope.launch { prefsRepo.updateSimilarityHammingMax(value) }
    }

    fun updateAutoSelectWeakShots(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.updateAutoSelectWeakShots(enabled) }
    }

    fun updateSameDayConsecutiveOnly(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateSameDayConsecutiveOnly(enabled)
            val nextSettings = scanSettings.value.copy(sameDayConsecutiveOnly = enabled)
            reclusterInMemory(
                settings = nextSettings,
                feedbackMessage = if (enabled) {
                    "Đã bật chế độ thông minh: chỉ so sánh ảnh chụp liên tiếp trong ngày."
                } else {
                    "Đã tắt chế độ liên tiếp trong ngày: so sánh toàn bộ thư mục."
                }
            )
        }
    }

    fun updateDetectRecompressedDuplicates(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateDetectRecompressedDuplicates(enabled)
            val nextSettings = scanSettings.value.copy(detectRecompressedDuplicates = enabled)
            reclusterInMemory(
                settings = nextSettings,
                feedbackMessage = if (enabled) {
                    "Đã bật phát hiện cả ảnh trùng bị nén lại hoặc mất thông tin EXIF."
                } else {
                    "Chỉ tìm ảnh trùng tệp 100% theo mã băm SHA-256."
                }
            )
        }
    }

    private fun reclusterInMemory(settings: ScanSettings, feedbackMessage: String?) {
        if (lastScannedPhotos.isEmpty()) {
            if (!feedbackMessage.isNullOrBlank()) showSnackbar(feedbackMessage)
            return
        }
        val summary = ImageAnalysisEngine.buildScanSummary(
            photos = lastScannedPhotos,
            settings = settings,
            sourceLabel = lastSourceLabel
        )
        val autoSelection = if (settings.autoSelectWeakShots) {
            computeDefaultWeakSelection(summary)
        } else {
            emptySet()
        }
        _uiState.update {
            it.copy(
                scanSummary = summary,
                selectedPhotoUris = autoSelection
            )
        }
        if (!feedbackMessage.isNullOrBlank()) {
            showSnackbar(feedbackMessage)
        }
    }

    fun dismissSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun showSnackbar(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    private fun computeDefaultWeakSelection(summary: ScanSummary): Set<String> {
        val selected = mutableSetOf<String>()
        summary.duplicateGroups.forEach { group ->
            group.photos.filter { it.uri != group.bestPhotoUri }.forEach { selected.add(it.uri) }
        }
        summary.similarGroups.forEach { group ->
            group.photos.filter { it.uri != group.bestPhotoUri }.forEach { selected.add(it.uri) }
        }
        summary.blurryGroup?.photos?.forEach { selected.add(it.uri) }
        return selected
    }

    private fun pickFirstNonEmptyCategory(summary: ScanSummary): PhotoCategory = when {
        summary.duplicateGroups.isNotEmpty() -> PhotoCategory.DUPLICATE
        summary.similarGroups.isNotEmpty() -> PhotoCategory.SIMILAR
        summary.blurryGroup != null -> PhotoCategory.BLURRY
        else -> PhotoCategory.SIMILAR
    }

    private fun findGroupById(summary: ScanSummary, groupId: String): PhotoGroup? {
        summary.duplicateGroups.firstOrNull { it.id == groupId }?.let { return it }
        summary.similarGroups.firstOrNull { it.id == groupId }?.let { return it }
        if (summary.blurryGroup?.id == groupId) return summary.blurryGroup
        return null
    }

    private fun updateGroupInState(groupId: String, transform: (PhotoGroup) -> PhotoGroup) {
        _uiState.update { state ->
            val s = state.scanSummary
            val updatedSummary = s.copy(
                duplicateGroups = s.duplicateGroups.map { if (it.id == groupId) transform(it) else it },
                similarGroups = s.similarGroups.map { if (it.id == groupId) transform(it) else it },
                blurryGroup = s.blurryGroup?.let { if (it.id == groupId) transform(it) else it }
            )
            state.copy(scanSummary = updatedSummary)
        }
    }

    private fun collectAllScannedPhotos(
        summary: ScanSummary
    ): Pair<Map<String, ScannedPhoto>, Map<String, PhotoCategory>> {
        val photos = LinkedHashMap<String, ScannedPhoto>()
        val categories = LinkedHashMap<String, PhotoCategory>()
        summary.duplicateGroups.forEach { g ->
            g.photos.forEach { p ->
                photos[p.uri] = p
                categories[p.uri] = PhotoCategory.DUPLICATE
            }
        }
        summary.similarGroups.forEach { g ->
            g.photos.forEach { p ->
                photos.putIfAbsent(p.uri, p)
                categories.putIfAbsent(p.uri, PhotoCategory.SIMILAR)
            }
        }
        summary.blurryGroup?.photos?.forEach { p ->
            photos.putIfAbsent(p.uri, p)
            categories.putIfAbsent(p.uri, PhotoCategory.BLURRY)
        }
        return photos to categories
    }

    private fun pruneDeletedUris(summary: ScanSummary, movedUris: Set<String>): ScanSummary {
        if (movedUris.isEmpty()) return summary
        val nextDup = summary.duplicateGroups.mapNotNull { group ->
            val remaining = group.photos.filterNot { it.uri in movedUris }
            if (remaining.size >= 2) {
                group.copy(
                    photos = remaining,
                    bestPhotoUri = group.bestPhotoUri?.takeIf { uri -> remaining.any { it.uri == uri } }
                        ?: remaining.first().uri
                )
            } else null
        }
        val nextSim = summary.similarGroups.mapNotNull { group ->
            val remaining = group.photos.filterNot { it.uri in movedUris }
            if (remaining.size >= 2) {
                group.copy(
                    photos = remaining,
                    bestPhotoUri = group.bestPhotoUri?.takeIf { uri -> remaining.any { it.uri == uri } }
                        ?: remaining.first().uri
                )
            } else null
        }
        val nextBlur = summary.blurryGroup?.let { group ->
            val remaining = group.photos.filterNot { it.uri in movedUris }
            if (remaining.isNotEmpty()) {
                group.copy(
                    title = "Ảnh nghi ngờ bị mờ (${remaining.size} ảnh)",
                    photos = remaining
                )
            } else null
        }
        return summary.copy(
            duplicateGroups = nextDup,
            similarGroups = nextSim,
            blurryGroup = nextBlur
        )
    }

    fun calculateSelectedReclaimableBytes(): Long {
        val state = _uiState.value
        val (photosByUri, _) = collectAllScannedPhotos(state.scanSummary)
        return state.selectedPhotoUris.sumOf { uri -> photosByUri[uri]?.sizeBytes ?: 0L }
    }
}
