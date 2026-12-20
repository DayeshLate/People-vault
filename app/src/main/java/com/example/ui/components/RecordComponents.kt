package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.storage.MediaStorageManager
import java.text.DecimalFormat

@Composable
fun PersonAvatar(
    name: String,
    photoPath: String?,
    mediaStorage: MediaStorageManager,
    size: Dp = 52.dp,
    modifier: Modifier = Modifier,
) {
    val photoFile = remember(photoPath) { mediaStorage.resolveSafeFile(photoPath) }
    val initials = remember(name) {
        name.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "?" }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (photoFile != null) {
            AsyncImage(
                model = photoFile,
                contentDescription = stringResource(R.string.common_photo_cd, name),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = initials,
                style = if (size >= 64.dp) {
                    MaterialTheme.typography.headlineSmall
                } else {
                    MaterialTheme.typography.titleMedium
                },
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unitIdx = 0
    while (value >= 1024.0 && unitIdx < units.lastIndex) {
        value /= 1024.0
        unitIdx++
    }
    return "${DecimalFormat("#.##").format(value)} ${units[unitIdx]}"
}

fun maskBankAccount(account: String): String {
    val trimmed = account.trim()
    if (trimmed.length <= 4) return trimmed
    return "•••• ${trimmed.takeLast(4)}"
}

fun maskAadhaarNumber(aadhaar: String): String {
    val digits = aadhaar.filter { it.isDigit() }
    if (digits.length <= 4) return aadhaar.trim()
    return "XXXX XXXX ${digits.takeLast(4)}"
}
