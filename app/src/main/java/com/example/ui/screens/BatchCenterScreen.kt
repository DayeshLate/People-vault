package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.PersonWithDocuments
import com.example.domain.export.PersonSelectionConfig
import com.example.ui.components.PersonAvatar
import com.example.ui.components.formatFileSize
import com.example.ui.viewmodel.VaultViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchCenterScreen(
    viewModel: VaultViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val allRecords by viewModel.allRecords.collectAsStateWithLifecycle()
    val selections by viewModel.hierarchicalSelections.collectAsStateWithLifecycle()
    val expandedIds by viewModel.expandedPersonIds.collectAsStateWithLifecycle()
    val query by viewModel.batchSearchQuery.collectAsStateWithLifecycle()

    val filteredRecords = remember(allRecords, query) {
        val q = query.trim().lowercase()
        if (q.isBlank()) allRecords else {
            allRecords.filter { rec ->
                rec.person.name.lowercase().contains(q) ||
                    rec.person.village.lowercase().contains(q) ||
                    rec.person.district.lowercase().contains(q) ||
                    rec.documents.any { it.title.lowercase().contains(q) }
            }
        }
    }

    val selectedPersonsCount = remember(allRecords, selections) {
        allRecords.count { rec -> selections[rec.person.id]?.hasAnySelected(rec) == true }
    }
    val selectedItemsCount = remember(allRecords, selections) {
        allRecords.sumOf { rec -> selections[rec.person.id]?.selectedCount(rec) ?: 0 }
    }

    val zipExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let { viewModel.exportSelectedHierarchyAsZip(it) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.batch_title))
                        Text(
                            text = if (selectedPersonsCount == 0) {
                                stringResource(R.string.batch_subtitle_empty)
                            } else if (selectedItemsCount == 1) {
                                stringResource(R.string.batch_subtitle_count_one, selectedPersonsCount, selectedItemsCount)
                            } else {
                                stringResource(R.string.batch_subtitle_count_other, selectedPersonsCount, selectedItemsCount)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (allRecords.isNotEmpty()) {
                        TextButton(
                            onClick = { viewModel.selectAllInHierarchy() },
                            modifier = Modifier.testTag("batch_select_all_button"),
                        ) {
                            Text(stringResource(R.string.common_all))
                        }
                        TextButton(
                            onClick = { viewModel.clearAllInHierarchy() },
                            modifier = Modifier.testTag("batch_clear_all_button"),
                        ) {
                            Text(stringResource(R.string.common_clear))
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { viewModel.printSelectedHierarchy(context) },
                        enabled = selectedItemsCount > 0,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("batch_print_button"),
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.batch_print_count, selectedItemsCount))
                    }
                    FilledTonalButton(
                        onClick = {
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                            zipExportLauncher.launch("RecordVault_Batch_$stamp.zip")
                        },
                        enabled = selectedItemsCount > 0,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("batch_zip_button"),
                    ) {
                        Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.batch_export_zip))
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = viewModel::updateBatchSearchQuery,
                    placeholder = { Text(stringResource(R.string.batch_search_hint)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateBatchSearchQuery("") }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.batch_clear_filter_cd))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("batch_search_input"),
                )

                if (filteredRecords.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (allRecords.isEmpty()) {
                                stringResource(R.string.records_empty_title)
                            } else {
                                stringResource(R.string.records_no_matches)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(filteredRecords, key = { it.person.id }) { record ->
                            val cfg = selections[record.person.id] ?: PersonSelectionConfig.selectNone()
                            val isExpanded = record.person.id in expandedIds
                            PersonHierarchyNodeCard(
                                record = record,
                                config = cfg,
                                isExpanded = isExpanded,
                                viewModel = viewModel,
                                onToggleExpand = { viewModel.togglePersonExpanded(record.person.id) },
                                onTogglePersonAll = { viewModel.togglePersonAllInHierarchy(record) },
                                onToggleDetails = { viewModel.togglePersonDetailsInHierarchy(record) },
                                onTogglePhoto = { viewModel.togglePersonPhotoInHierarchy(record) },
                                onTogglePassbook = { viewModel.togglePersonPassbookInHierarchy(record) },
                                onToggleAadhaar = { viewModel.togglePersonAadhaarInHierarchy(record) },
                                onToggleDoc = { docId -> viewModel.toggleDocumentInHierarchy(record, docId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonHierarchyNodeCard(
    record: PersonWithDocuments,
    config: PersonSelectionConfig,
    isExpanded: Boolean,
    viewModel: VaultViewModel,
    onToggleExpand: () -> Unit,
    onTogglePersonAll: () -> Unit,
    onToggleDetails: () -> Unit,
    onTogglePhoto: () -> Unit,
    onTogglePassbook: () -> Unit,
    onToggleAadhaar: () -> Unit,
    onToggleDoc: (Long) -> Unit,
) {
    val person = record.person
    val totalAvailable = 1 +
        (if (!person.photoPath.isNullOrBlank()) 1 else 0) +
        (if (!person.passbookPath.isNullOrBlank()) 1 else 0) +
        (if (!person.aadhaarPath.isNullOrBlank()) 1 else 0) +
        record.documents.size
    val selectedCount = config.selectedCount(record)

    val triState = when {
        selectedCount == 0 -> ToggleableState.Off
        selectedCount >= totalAvailable -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selectedCount > 0) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hierarchy_person_${person.id}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Parent Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TriStateCheckbox(
                    state = triState,
                    onClick = onTogglePersonAll,
                    modifier = Modifier.testTag("hierarchy_tristate_${person.id}"),
                )
                PersonAvatar(
                    name = person.name,
                    photoPath = person.photoPath,
                    mediaStorage = viewModel.mediaStorage,
                    size = 40.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = person.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = listOf(person.village, person.taluka, person.district)
                        .filter { it.isNotBlank() }
                        .joinToString(" • ")
                    Text(
                        text = if (subtitle.isNotBlank()) subtitle else stringResource(R.string.batch_tap_to_expand),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = "$selectedCount/$totalAvailable",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.testTag("hierarchy_expand_${person.id}"),
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) {
                            stringResource(R.string.batch_collapse_cd, person.name)
                        } else {
                            stringResource(R.string.batch_expand_cd, person.name)
                        },
                    )
                }
            }

            // Child Hierarchy Items
            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp, end = 12.dp, bottom = 10.dp),
                ) {
                    HorizontalDivider(modifier = Modifier.padding(bottom = 6.dp))

                    HierarchyChildRow(
                        checked = config.includeDetails,
                        icon = Icons.Default.Badge,
                        title = stringResource(R.string.batch_personal_bank_title),
                        subtitle = stringResource(R.string.batch_personal_bank_subtitle),
                        onToggle = onToggleDetails,
                    )

                    if (!person.photoPath.isNullOrBlank()) {
                        HierarchyChildRow(
                            checked = config.includePhoto,
                            icon = Icons.Default.Person,
                            title = stringResource(R.string.batch_profile_photo_title),
                            subtitle = stringResource(R.string.batch_profile_photo_subtitle),
                            onToggle = onTogglePhoto,
                        )
                    }

                    if (!person.passbookPath.isNullOrBlank()) {
                        HierarchyChildRow(
                            checked = config.includePassbook,
                            icon = Icons.Default.AccountBalanceWallet,
                            title = stringResource(R.string.common_bank_passbook),
                            subtitle = stringResource(R.string.batch_passbook_subtitle),
                            onToggle = onTogglePassbook,
                        )
                    }

                    if (!person.aadhaarPath.isNullOrBlank()) {
                        HierarchyChildRow(
                            checked = config.includeAadhaar,
                            icon = Icons.Default.Badge,
                            title = stringResource(R.string.common_aadhaar_card),
                            subtitle = stringResource(R.string.batch_aadhaar_subtitle),
                            onToggle = onToggleAadhaar,
                        )
                    }

                    record.documents.forEach { doc ->
                        val docType = if (doc.isPdf) stringResource(R.string.common_pdf) else stringResource(R.string.common_image)
                        HierarchyChildRow(
                            checked = doc.id in config.selectedDocumentIds,
                            icon = if (doc.isPdf) Icons.Default.PictureAsPdf else Icons.Default.Image,
                            title = doc.title,
                            subtitle = "$docType • ${formatFileSize(doc.fileSizeBytes)}",
                            onToggle = { onToggleDoc(doc.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HierarchyChildRow(
    checked: Boolean,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = { onToggle() },
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
