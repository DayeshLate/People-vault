package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.local.PersonWithDocuments
import com.example.ui.theme.MonoFontFamily

@Composable
fun TextOnlyPeoplePdfDialog(
    records: List<PersonWithDocuments>,
    initialSelectedIds: Set<Long> = records.map { it.person.id }.toSet(),
    onDismiss: () -> Unit,
    onSavePdf: (selectedIds: Set<Long>, includeLandRefs: Boolean) -> Unit,
    onSharePdf: (selectedIds: Set<Long>, includeLandRefs: Boolean) -> Unit,
) {
    var selectedIds by remember(records, initialSelectedIds) {
        mutableStateOf(
            if (initialSelectedIds.isNotEmpty()) initialSelectedIds
            else records.map { it.person.id }.toSet()
        )
    }
    var includeLandRefs by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }

    val filteredRecords = remember(records, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) {
            records
        } else {
            records.filter { rec ->
                val p = rec.person
                p.name.lowercase().contains(q) ||
                    p.phoneNumber.lowercase().contains(q) ||
                    p.village.lowercase().contains(q) ||
                    p.taluka.lowercase().contains(q) ||
                    p.district.lowercase().contains(q) ||
                    p.bankAccountNumber.lowercase().contains(q) ||
                    p.aadhaarNumber.lowercase().contains(q)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .heightIn(max = 680.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.text_pdf_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("text_pdf_close_button"),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.text_pdf_close_cd))
                    }
                }

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.text_pdf_search_hint)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_clear_search))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("text_pdf_search_input"),
                )

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.text_pdf_selected_of, selectedIds.size, records.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                selectedIds = selectedIds + filteredRecords.map { it.person.id }
                            },
                            modifier = Modifier.testTag("text_pdf_select_all_button"),
                        ) {
                            Text(stringResource(R.string.text_pdf_select_all))
                        }
                        TextButton(
                            onClick = { selectedIds = emptySet() },
                            modifier = Modifier.testTag("text_pdf_clear_button"),
                        ) {
                            Text(stringResource(R.string.common_clear))
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .heightIn(min = 160.dp, max = 320.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filteredRecords, key = { it.person.id }) { rec ->
                        val p = rec.person
                        val checked = p.id in selectedIds
                        val location = listOf(p.village, p.taluka, p.district)
                            .filter { it.isNotBlank() }
                            .joinToString(", ")

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    selectedIds = if (checked) {
                                        selectedIds - p.id
                                    } else {
                                        selectedIds + p.id
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                                .testTag("text_pdf_person_row_${p.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedIds = if (isChecked) {
                                        selectedIds + p.id
                                    } else {
                                        selectedIds - p.id
                                    }
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = p.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val detailLine = buildString {
                                    if (p.phoneNumber.isNotBlank()) append(p.phoneNumber)
                                    if (location.isNotBlank()) {
                                        if (isNotEmpty()) append(" • ")
                                        append(location)
                                    }
                                }
                                if (detailLine.isNotBlank()) {
                                    Text(
                                        text = detailLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                val numericSummary = buildList {
                                    if (p.bankAccountNumber.isNotBlank()) {
                                        add(stringResource(R.string.text_pdf_bank_prefix, p.bankAccountNumber))
                                    }
                                    if (p.aadhaarNumber.isNotBlank()) {
                                        add(stringResource(R.string.text_pdf_aadhaar_prefix, p.aadhaarNumber))
                                    }
                                }.joinToString(" • ")
                                if (numericSummary.isNotEmpty()) {
                                    Text(
                                        text = numericSummary,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { includeLandRefs = !includeLandRefs }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = includeLandRefs,
                        onCheckedChange = { includeLandRefs = it },
                        modifier = Modifier.testTag("text_pdf_include_refs_checkbox"),
                    )
                    Text(
                        text = stringResource(R.string.text_pdf_include_refs),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { onSharePdf(selectedIds, includeLandRefs) },
                        enabled = selectedIds.isNotEmpty(),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("text_pdf_share_button"),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.text_pdf_share), maxLines = 1)
                    }
                    Button(
                        onClick = { onSavePdf(selectedIds, includeLandRefs) },
                        enabled = selectedIds.isNotEmpty(),
                        modifier = Modifier
                            .weight(1.2f)
                            .height(48.dp)
                            .testTag("text_pdf_save_button"),
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.text_pdf_save_count, selectedIds.size), maxLines = 1)
                    }
                }
            }
        }
    }
}
