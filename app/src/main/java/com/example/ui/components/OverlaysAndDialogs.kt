package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.ScanSettings
import com.example.data.local.TrashItemEntity
import com.example.ui.PreviewTarget
import com.example.ui.calculateRemainingDays
import com.example.ui.categoryLabelVi
import com.example.ui.formatBytesVi
import com.example.ui.formatShortDateVi
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullScreenPhotoPreviewDialog(
    target: PreviewTarget,
    onDismiss: () -> Unit,
    onToggleScannedSelection: (String) -> Unit,
    onRestoreTrashItem: (TrashItemEntity) -> Unit,
    onDeleteTrashItemForever: (TrashItemEntity) -> Unit
) {
    var scale by remember(target) { mutableFloatStateOf(1f) }
    var offset by remember(target) { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF090D16))
        ) {
            val imageModel: Any = when (target) {
                is PreviewTarget.Scanned -> target.photo.uri
                is PreviewTarget.Trashed -> File(target.item.vaultFilePath)
            }

            AsyncImage(
                model = imageModel,
                contentDescription = when (target) {
                    is PreviewTarget.Scanned -> target.photo.displayName
                    is PreviewTarget.Trashed -> target.item.displayName
                },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(target) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            offset = if (nextScale > 1f) {
                                offset + pan
                            } else {
                                Offset.Zero
                            }
                        }
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            )

            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .testTag("close_preview_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.cd_close_preview),
                        tint = Color.White
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (target) {
                            is PreviewTarget.Scanned -> target.photo.displayName
                            is PreviewTarget.Trashed -> target.item.displayName
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (target) {
                            is PreviewTarget.Scanned ->
                                "${target.photo.width}×${target.photo.height} • ${formatBytesVi(target.photo.sizeBytes)}"
                            is PreviewTarget.Trashed ->
                                "${formatBytesVi(target.item.sizeBytes)} • Còn ${calculateRemainingDays(target.item.expiresAt)} ngày"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }

            // Bottom metadata & action panel
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter),
                color = Color(0xFF0F172A).copy(alpha = 0.92f),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (target) {
                        is PreviewTarget.Scanned -> {
                            val ai = target.photo.aiAssessment
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                InfoPill(
                                    label = categoryLabelVi(target.category),
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                InfoPill(
                                    label = "Độ nét vùng: ${target.photo.sharpnessScore.roundToInt()}",
                                    containerColor = Color.White.copy(alpha = 0.14f),
                                    contentColor = Color.White
                                )
                                if (ai != null && ai.subjectTagVi.isNotBlank()) {
                                    InfoPill(
                                        label = ai.subjectTagVi,
                                        containerColor = Color.White.copy(alpha = 0.18f),
                                        contentColor = Color.White
                                    )
                                }
                                if (target.isBestShot || ai?.isBestShot == true) {
                                    InfoPill(
                                        label = "Ảnh đẹp nhất",
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = Color.White
                                    )
                                }
                                if (ai?.eyesClosed == true) {
                                    InfoPill(
                                        label = "Phát hiện nhắm mắt",
                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                        contentColor = Color.White
                                    )
                                }
                                if (ai?.isBlurry == true) {
                                    InfoPill(
                                        label = "AI xác nhận mờ",
                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                        contentColor = Color.White
                                    )
                                }
                                if (ai?.badLighting == true) {
                                    InfoPill(
                                        label = "Lỗi ánh sáng",
                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                        contentColor = Color.White
                                    )
                                }
                                if (ai?.awkwardFraming == true) {
                                    InfoPill(
                                        label = "Lỗi bố cục",
                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                        contentColor = Color.White
                                    )
                                }
                                if (ai == null && target.photo.localIssue != com.example.engine.LocalPhotoIssue.NONE) {
                                    InfoPill(
                                        label = target.photo.localIssue.labelVi,
                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                        contentColor = Color.White
                                    )
                                }
                            }
                            if (ai != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = Color(0xFF93C5FD),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "AI tổng ${ai.qualityScore}/100 • Nét ${ai.sharpnessRating} • Bố cục ${ai.compositionRating}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color(0xFF93C5FD)
                                        )
                                        if (ai.reasonVi.isNotBlank()) {
                                            Text(
                                                text = ai.reasonVi,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                            }
                            Button(
                                onClick = { onToggleScannedSelection(target.photo.uri) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("preview_toggle_select_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (target.isSelected) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                            ) {
                                Icon(
                                    imageVector = if (target.isSelected) Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (target.isSelected) "Đang chọn để xóa (Bấm để bỏ chọn)" else "Đánh dấu chọn để dọn",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }

                        is PreviewTarget.Trashed -> {
                            val daysLeft = calculateRemainingDays(target.item.expiresAt)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = if (daysLeft <= 5) Color(0xFFFBBF24) else Color(0xFF93C5FD),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Đã xóa lúc ${formatShortDateVi(target.item.deletedAt)} • Tự hủy sau $daysLeft ngày",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White
                                )
                            }
                            if (!target.item.aiNote.isNullOrBlank()) {
                                Text(
                                    text = "Ghi chú AI: ${target.item.aiNote}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.8f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onDeleteTrashItemForever(target.item) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("preview_delete_forever_button"),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFDA4AF))
                                ) {
                                    Icon(Icons.Default.DeleteForever, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Xóa hẳn")
                                }
                                Button(
                                    onClick = { onRestoreTrashItem(target.item) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("preview_restore_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary
                                    )
                                ) {
                                    Icon(Icons.Default.RestoreFromTrash, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Khôi phục")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoPill(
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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanSettingsBottomSheet(
    settings: ScanSettings,
    onDismiss: () -> Unit,
    onBlurThresholdChange: (Float) -> Unit,
    onSimilarityHammingChange: (Int) -> Unit,
    onAutoSelectChange: (Boolean) -> Unit,
    onSameDayConsecutiveChange: (Boolean) -> Unit,
    onDetectRecompressedChange: (Boolean) -> Unit,
    onApplyAndRescan: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Tùy chỉnh thuật toán quét",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Điều chỉnh chế độ so sánh trùng ảnh thông minh, ngưỡng mờ (Laplacian) và độ mở nhóm tương tự (dHash 128-bit).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Chỉ so sánh ảnh chụp liên tiếp trong ngày",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Tùy chọn thông minh: chỉ đối chiếu ảnh chụp nối tiếp nhau trong cùng ngày theo thời gian EXIF.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.sameDayConsecutiveOnly,
                    onCheckedChange = onSameDayConsecutiveChange,
                    modifier = Modifier.testTag("settings_same_day_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Phát hiện ảnh trùng khác nén / mất EXIF",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Tìm cả bản sao lưu lại qua mạng xã hội bằng chữ ký 128-bit & phân bố màu sắc.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.detectRecompressedDuplicates,
                    onCheckedChange = onDetectRecompressedChange,
                    modifier = Modifier.testTag("settings_recompressed_dup_switch")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Ngưỡng phát hiện ảnh mờ",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${settings.blurThreshold.roundToInt()}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Giá trị càng cao sẽ lọc càng nhiều ảnh có độ nét thấp.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = settings.blurThreshold,
                    onValueChange = onBlurThresholdChange,
                    valueRange = 35f..220f,
                    modifier = Modifier.testTag("blur_threshold_slider")
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Độ mở nhóm ảnh tương tự",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${settings.similarityHammingMax} bit",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Khoảng cách Hamming dHash: nhỏ (chặt chẽ) ↔ lớn (gom rộng hơn).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = settings.similarityHammingMax.toFloat(),
                    onValueChange = { onSimilarityHammingChange(it.roundToInt()) },
                    valueRange = 4f..16f,
                    steps = 11,
                    modifier = Modifier.testTag("similarity_threshold_slider")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Tự động đánh dấu ảnh kém hơn",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Luôn giữ lại ảnh nét nhất và chọn sẵn các ảnh phụ sau khi quét.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.autoSelectWeakShots,
                    onCheckedChange = onAutoSelectChange,
                    modifier = Modifier.testTag("auto_select_switch")
                )
            }

            Button(
                onClick = {
                    onDismiss()
                    onApplyAndRescan()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("apply_rescan_button"),
                shape = MaterialTheme.shapes.medium
            ) {
                Text("Áp dụng & Quét lại thư viện")
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
fun EmptyTrashConfirmDialog(
    itemCount: Int,
    totalBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.DeleteForever,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text(
                text = "Dọn sạch thùng rác?",
                style = MaterialTheme.typography.headlineSmall
            )
        },
        text = {
            Text(
                text = "Thao tác này sẽ xóa vĩnh viễn $itemCount ảnh (${formatBytesVi(totalBytes)}) và không thể khôi phục lại nữa.",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("confirm_empty_trash_button")
            ) {
                Text("Xóa vĩnh viễn")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}
