package com.example.ui

import com.example.engine.PhotoCategory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

fun formatBytesVi(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    if (kb < 1024.0) {
        return String.format(Locale("vi", "VN"), "%.0f KB", kb.coerceAtLeast(1.0))
    }
    val mb = kb / 1024.0
    if (mb < 1024.0) {
        return String.format(Locale("vi", "VN"), "%.1f MB", mb)
    }
    val gb = mb / 1024.0
    return String.format(Locale("vi", "VN"), "%.2f GB", gb)
}

fun calculateRemainingDays(expiresAt: Long, nowMillis: Long = System.currentTimeMillis()): Int {
    val diff = (expiresAt - nowMillis).coerceAtLeast(0L)
    return ceil(diff.toDouble() / (24.0 * 60.0 * 60.0 * 1000.0)).toInt().coerceIn(0, 30)
}

fun formatShortDateVi(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))
    return fmt.format(Date(timestamp))
}

fun categoryLabelVi(category: PhotoCategory): String = when (category) {
    PhotoCategory.DUPLICATE -> "Trùng lặp"
    PhotoCategory.SIMILAR -> "Tương tự"
    PhotoCategory.BLURRY -> "Ảnh mờ"
}
