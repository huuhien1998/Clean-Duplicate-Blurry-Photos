package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Recommend
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.engine.DuplicateMatchType
import com.example.engine.PhotoCategory
import com.example.engine.PhotoGroup
import com.example.engine.ScanSummary
import com.example.engine.ScannedPhoto
import com.example.ui.formatBytesVi
import kotlin.math.roundToInt

@Composable
fun CleanupReviewScreen(
    scanSummary: ScanSummary,
    activeCategory: PhotoCategory,
    selectedPhotoUris: Set<String>,
    selectedBytes: Long,
    sameDayConsecutiveOnly: Boolean,
    detectRecompressedDuplicates: Boolean,
    isBatchAiRunning: Boolean,
    isTrashActionRunning: Boolean,
    onCategorySelected: (PhotoCategory) -> Unit,
    onToggleSameDayConsecutiveOnly: (Boolean) -> Unit,
    onToggleDetectRecompressedDuplicates: (Boolean) -> Unit,
    onTogglePhotoSelection: (String) -> Unit,
    onToggleGroupRecommendedSelection: (String) -> Unit,
    onSelectWeakInCategory: (PhotoCategory) -> Unit,
    onClearSelectionInCategory: (PhotoCategory) -> Unit,
    onAnalyzeGroupWithAi: (String) -> Unit,
    onAnalyzeAllInCategoryWithAi: () -> Unit,
    onPhotoClick: (ScannedPhoto, PhotoCategory, Boolean) -> Unit,
    onMoveSelectedToTrash: () -> Unit,
    onGoToScanClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleGroups: List<PhotoGroup> = when (activeCategory) {
        PhotoCategory.DUPLICATE -> scanSummary.duplicateGroups
        PhotoCategory.SIMILAR -> scanSummary.similarGroups
        PhotoCategory.BLURRY -> listOfNotNull(scanSummary.blurryGroup)
    }

    val hasReadOnlyItems = visibleGroups.any { g -> g.photos.any { !it.canDeleteOriginal } }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
        ) {
            // Header & Segmented Category Picker
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Đánh giá & Dọn dẹp",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    if (visibleGroups.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = !isBatchAiRunning, onClick = onAnalyzeAllInCategoryWithAi)
                                .testTag("ai_analyze_all_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isBatchAiRunning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = if (isBatchAiRunning) "Đang chấm..." else "AI chấm điểm",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }

                val categories = listOf(
                    Triple(PhotoCategory.DUPLICATE, "Trùng (${scanSummary.duplicateCandidateCount})", "tab_duplicates"),
                    Triple(PhotoCategory.SIMILAR, "Tương tự (${scanSummary.similarGroups.size})", "tab_similar"),
                    Triple(PhotoCategory.BLURRY, "Mờ (${scanSummary.blurryCandidateCount})", "tab_blurry")
                )

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    categories.forEachIndexed { index, (cat, label, tag) ->
                        SegmentedButton(
                            selected = activeCategory == cat,
                            onClick = { onCategorySelected(cat) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = categories.size),
                            modifier = Modifier.testTag(tag),
                            label = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }

                // Smart Duplicate & Consecutive Same-Day Filter Strip
                if (activeCategory == PhotoCategory.DUPLICATE || activeCategory == PhotoCategory.SIMILAR) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = sameDayConsecutiveOnly,
                            onClick = { onToggleSameDayConsecutiveOnly(!sameDayConsecutiveOnly) },
                            label = {
                                Text(
                                    text = "Chỉ so sánh ảnh chụp liên tiếp trong ngày",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (sameDayConsecutiveOnly) Icons.Default.Check else Icons.Default.Today,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("same_day_consecutive_toggle")
                        )

                        if (activeCategory == PhotoCategory.DUPLICATE) {
                            FilterChip(
                                selected = detectRecompressedDuplicates,
                                onClick = { onToggleDetectRecompressedDuplicates(!detectRecompressedDuplicates) },
                                label = {
                                    Text(
                                        text = "Gồm ảnh trùng khác nén",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (detectRecompressedDuplicates) Icons.Default.Check else Icons.Outlined.Compare,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.secondary
                                ),
                                modifier = Modifier.testTag("recompressed_dup_toggle")
                            )
                        }
                    }
                }

                if (visibleGroups.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Chạm ảnh để phóng to • Hoặc bấm gợi ý từng nhóm",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = { onSelectWeakInCategory(activeCategory) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("select_weak_button")
                            ) {
                                Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Chọn tất cả gợi ý", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = { onClearSelectionInCategory(activeCategory) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("clear_selection_button")
                            ) {
                                Icon(Icons.Default.RemoveDone, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Bỏ chọn", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            if (visibleGroups.isEmpty()) {
                EmptyCategoryState(
                    hasScannedBefore = scanSummary.totalPhotosScanned > 0,
                    category = activeCategory,
                    sameDayConsecutiveOnly = sameDayConsecutiveOnly,
                    onDisableSameDayMode = { onToggleSameDayConsecutiveOnly(false) },
                    onGoToScanClick = onGoToScanClick
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = 4.dp,
                        bottom = if (selectedPhotoUris.isNotEmpty()) 104.dp else 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (hasReadOnlyItems) {
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Info,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Text(
                                        text = "Chế độ Chọn nhanh chỉ cho phép phân tích & chấm điểm AI. Để xóa tệp gốc vào thùng rác 30 ngày, hãy dùng \"Chọn thư mục ảnh\" ở tab Quét ảnh.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                            }
                        }
                    }

                    items(visibleGroups, key = { it.id }) { group ->
                        PhotoGroupCard(
                            group = group,
                            selectedPhotoUris = selectedPhotoUris,
                            onToggleRecommendedClick = { onToggleGroupRecommendedSelection(group.id) },
                            onAnalyzeAiClick = { onAnalyzeGroupWithAi(group.id) },
                            onTogglePhotoSelection = onTogglePhotoSelection,
                            onPhotoClick = onPhotoClick
                        )
                    }
                }
            }
        }

        // Sticky Bottom Action Bar
        AnimatedVisibility(
            visible = selectedPhotoUris.isNotEmpty(),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Đã chọn ${selectedPhotoUris.size} ảnh",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tiết kiệm ${formatBytesVi(selectedBytes)} • Lưu thùng rác 30 ngày",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Button(
                        onClick = onMoveSelectedToTrash,
                        enabled = !isTrashActionRunning,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("move_to_trash_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        if (isTrashActionRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onError
                            )
                        } else {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Xóa tạm")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoGroupCard(
    group: PhotoGroup,
    selectedPhotoUris: Set<String>,
    onToggleRecommendedClick: () -> Unit,
    onAnalyzeAiClick: () -> Unit,
    onTogglePhotoSelection: (String) -> Unit,
    onPhotoClick: (ScannedPhoto, PhotoCategory, Boolean) -> Unit
) {
    val recommended = group.recommendedDeleteUris
    val isRecommendedSelected = recommended.isNotEmpty() &&
        recommended.all { it in selectedPhotoUris } &&
        (group.bestPhotoUri == null || group.bestPhotoUri !in selectedPhotoUris)

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Tiết kiệm ${formatBytesVi(group.reclaimableBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Match type, calibrated confidence & same-day capture date badges
                if (group.duplicateMatchType != null ||
                    group.matchConfidencePercent != null ||
                    !group.groupDateLabel.isNullOrBlank()
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        when (group.duplicateMatchType) {
                            DuplicateMatchType.EXACT_BYTE -> SmallMetaChip(
                                label = "Trùng tệp 100%",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            DuplicateMatchType.VISUAL_RECOMPRESSED -> SmallMetaChip(
                                label = "Trùng nội dung • Khớp ${group.matchConfidencePercent ?: 96}%",
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            null -> {
                                if (group.matchConfidencePercent != null) {
                                    SmallMetaChip(
                                        label = "Tương đồng ${group.matchConfidencePercent}%",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                        if (!group.groupDateLabel.isNullOrBlank()) {
                            SmallMetaChip(
                                label = "Ngày ${group.groupDateLabel} • Liên tiếp",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Per-group smart action buttons: Select by Recommendation + AI Analysis
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (recommended.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isRecommendedSelected) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onToggleRecommendedClick)
                            .testTag("select_recommended_${group.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (isRecommendedSelected) Icons.Default.CheckCircle else Icons.Outlined.Recommend,
                                contentDescription = null,
                                tint = if (isRecommendedSelected) Color.White else MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (isRecommendedSelected) {
                                    "Đã chọn gợi ý (${recommended.size})"
                                } else {
                                    "Chọn theo gợi ý (${recommended.size})"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isRecommendedSelected) {
                                    Color.White
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                }
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (group.aiAnalyzed) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = !group.isAiLoading, onClick = onAnalyzeAiClick)
                        .testTag("ai_group_button_${group.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (group.isAiLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = when {
                                group.isAiLoading -> "AI đang soi..."
                                group.aiAnalyzed -> "Quét lại AI"
                                else -> "Phân tích AI"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Recommendation / AI Summary Banner
            val bannerText = group.aiSummaryVi ?: group.recommendationNoteVi
            if (!bannerText.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (group.aiSummaryVi != null) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (group.aiSummaryVi != null) Icons.Default.AutoAwesome else Icons.Outlined.Recommend,
                            contentDescription = null,
                            tint = if (group.aiSummaryVi != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (!group.aiError.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = group.aiError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Thử lại",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onAnalyzeAiClick)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (group.category == PhotoCategory.BLURRY) {
                val rows = group.photos.chunked(2)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    rows.forEach { rowPhotos ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowPhotos.forEach { photo ->
                                val isBest = photo.uri == group.bestPhotoUri || photo.aiAssessment?.isBestShot == true
                                PhotoReviewTile(
                                    photo = photo,
                                    isBestShot = isBest,
                                    isSelected = photo.uri in selectedPhotoUris,
                                    onTileClick = { onPhotoClick(photo, group.category, isBest) },
                                    onToggleSelect = { onTogglePhotoSelection(photo.uri) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowPhotos.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(group.photos, key = { it.uri }) { photo ->
                        val isBest = photo.uri == group.bestPhotoUri || photo.aiAssessment?.isBestShot == true
                        PhotoReviewTile(
                            photo = photo,
                            isBestShot = isBest,
                            isSelected = photo.uri in selectedPhotoUris,
                            onTileClick = { onPhotoClick(photo, group.category, isBest) },
                            onToggleSelect = { onTogglePhotoSelection(photo.uri) },
                            modifier = Modifier.width(164.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallMetaChip(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun PhotoReviewTile(
    photo: ScannedPhoto,
    isBestShot: Boolean,
    isSelected: Boolean,
    onTileClick: () -> Unit,
    onToggleSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ai = photo.aiAssessment
    val borderColor = when {
        isSelected -> MaterialTheme.colorScheme.error
        isBestShot -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outline
    }

    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .border(
                width = if (isSelected || isBestShot) 2.dp else 1.dp,
                color = borderColor,
                shape = MaterialTheme.shapes.medium
            )
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.92f)
                .clickable(onClick = onTileClick)
        ) {
            AsyncImage(
                model = photo.uri,
                contentDescription = photo.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isBestShot) {
                    BadgeTag(
                        text = "Gợi ý giữ",
                        icon = Icons.Outlined.Star,
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = Color.White
                    )
                }
                if (ai != null) {
                    when {
                        ai.eyesClosed -> BadgeTag(
                            text = "Nhắm mắt",
                            icon = Icons.Default.VisibilityOff,
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = Color.White
                        )
                        ai.isBlurry -> BadgeTag(
                            text = "Bị mờ",
                            icon = Icons.Outlined.BlurOn,
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = Color.White
                        )
                        ai.badLighting -> BadgeTag(
                            text = "Lỗi sáng",
                            icon = Icons.Outlined.BlurOn,
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = Color.White
                        )
                        ai.awkwardFraming -> BadgeTag(
                            text = "Lỗi bố cục",
                            icon = Icons.Outlined.Compare,
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = Color.White
                        )
                    }
                } else if (photo.localIssue != com.example.engine.LocalPhotoIssue.NONE && !isBestShot) {
                    BadgeTag(
                        text = photo.localIssue.labelVi,
                        icon = Icons.Outlined.BlurOn,
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = Color.White
                    )
                }
            }

            // Top-right 48dp accessible selection target
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .clickable(onClick = onToggleSelect),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.error
                            else Color.Black.copy(alpha = 0.42f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Bỏ chọn ${photo.displayName}" else "Chọn xóa ${photo.displayName}",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatBytesVi(photo.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White
                )
                Text(
                    text = if (ai != null) "AI ${ai.qualityScore}" else "Nét ${photo.sharpnessScore.roundToInt()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.9f)
                )
            }
        }

        val caption = when {
            ai != null && ai.subjectTagVi.isNotBlank() -> "${ai.subjectTagVi} • ${ai.reasonVi}"
            ai != null -> ai.reasonVi
            else -> photo.displayName
        }
        Text(
            text = caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun BadgeTag(
    text: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor
            )
        }
    }
}

@Composable
private fun EmptyCategoryState(
    hasScannedBefore: Boolean,
    category: PhotoCategory,
    sameDayConsecutiveOnly: Boolean,
    onDisableSameDayMode: () -> Unit,
    onGoToScanClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.CheckCircleOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(32.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (hasScannedBefore) {
                when (category) {
                    PhotoCategory.DUPLICATE -> if (sameDayConsecutiveOnly) {
                        "Không có ảnh trùng chụp liên tiếp trong ngày"
                    } else {
                        "Không phát hiện ảnh trùng lặp"
                    }
                    PhotoCategory.SIMILAR -> if (sameDayConsecutiveOnly) {
                        "Không có ảnh tương tự chụp liên tiếp trong ngày"
                    } else {
                        "Không có nhóm ảnh tương tự"
                    }
                    PhotoCategory.BLURRY -> "Không phát hiện ảnh bị mờ"
                }
            } else {
                "Chưa có dữ liệu quét"
            },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (hasScannedBefore && sameDayConsecutiveOnly && category != PhotoCategory.BLURRY) {
                "Bạn đang bật chế độ chỉ so sánh ảnh chụp liên tiếp trong cùng ngày. Tắt chế độ này để đối chiếu toàn bộ thư viện."
            } else if (hasScannedBefore) {
                "Các bức ảnh trong mục này đều gọn gàng. Bạn có thể chuyển sang mục khác hoặc chỉnh độ nhạy trong Cài đặt."
            } else {
                "Hãy chọn thư mục ảnh hoặc quét nhanh ở tab Quét ảnh để bắt đầu."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!hasScannedBefore) {
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = onGoToScanClick, modifier = Modifier.height(48.dp)) {
                Text("Đi tới Quét ảnh")
            }
        } else if (sameDayConsecutiveOnly && category != PhotoCategory.BLURRY) {
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = onDisableSameDayMode, modifier = Modifier.height(48.dp)) {
                Text("So sánh toàn bộ thư mục")
            }
        }
    }
}
