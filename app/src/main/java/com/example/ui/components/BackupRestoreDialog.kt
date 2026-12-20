package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.export.BackupArchivePreview
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupRestorePreviewDialog(
    preview: BackupArchivePreview,
    existingRecordCount: Int,
    onDismiss: () -> Unit,
    onRebuildReplace: () -> Unit,
    onMerge: () -> Unit,
) {
    val formattedDate = remember(preview.exportedAt) {
        SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(preview.exportedAt))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.Restore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(stringResource(R.string.restore_dialog_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewCountTile(stringResource(R.string.common_persons), preview.personCount, Modifier.weight(1f))
                    PreviewCountTile(stringResource(R.string.common_docs), preview.documentCount, Modifier.weight(1f))
                    PreviewCountTile(stringResource(R.string.common_media), preview.mediaEntriesPresent, Modifier.weight(1f))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewCountTile(stringResource(R.string.common_712), preview.satbara712Count, Modifier.weight(1f))
                    PreviewCountTile(stringResource(R.string.common_8a), preview.khate8ACount, Modifier.weight(1f))
                    PreviewCountTile(stringResource(R.string.common_passbook), preview.passbookCount, Modifier.weight(1f))
                    PreviewCountTile(stringResource(R.string.common_aadhaar), preview.aadhaarCount, Modifier.weight(1f))
                }

                if (preview.sampleNames.isNotEmpty()) {
                    val more = (preview.personCount - preview.sampleNames.size).coerceAtLeast(0)
                    val summary = preview.sampleNames.joinToString(", ") +
                        if (more > 0) " " + stringResource(R.string.restore_more_count, more) else ""
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            if (existingRecordCount == 0) {
                Button(
                    onClick = onRebuildReplace,
                    modifier = Modifier.testTag("restore_rebuild_all_button"),
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.restore_rebuild_all))
                }
            } else {
                Button(
                    onClick = onMerge,
                    modifier = Modifier.testTag("restore_merge_button"),
                ) {
                    Text(stringResource(R.string.restore_merge))
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
                if (existingRecordCount > 0) {
                    TextButton(
                        onClick = onRebuildReplace,
                        modifier = Modifier.testTag("restore_replace_button"),
                    ) {
                        Text(stringResource(R.string.restore_replace_all), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
    )
}

@Composable
private fun PreviewCountTile(
    label: String,
    count: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
