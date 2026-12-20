package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.net.Uri
import com.example.R
import com.example.data.local.PersonWithDocuments
import com.example.domain.export.BackupArchivePreview
import com.example.ui.components.BackupRestorePreviewDialog
import com.example.ui.components.PersonAvatar
import com.example.ui.components.TextOnlyPeoplePdfDialog
import com.example.ui.components.maskAadhaarNumber
import com.example.ui.components.maskBankAccount
import com.example.ui.theme.MonoFontFamily
import com.example.ui.viewmodel.VaultViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsListScreen(
    viewModel: VaultViewModel,
    onAddPerson: () -> Unit,
    onOpenDetail: (Long) -> Unit,
    onEditPerson: (Long) -> Unit,
    onOpenLandRecords: (Long) -> Unit,
    onOpenBatchWithSelection: (Set<Long>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val records by viewModel.filteredRecords.collectAsStateWithLifecycle()
    val allRecords by viewModel.allRecords.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedDistrict by viewModel.selectedDistrict.collectAsStateWithLifecycle()
    val selectedTaluka by viewModel.selectedTaluka.collectAsStateWithLifecycle()
    val districts by viewModel.distinctDistricts.collectAsStateWithLifecycle()
    val talukas by viewModel.distinctTalukas.collectAsStateWithLifecycle()
    val selectionMode by viewModel.listSelectionMode.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedListIds.collectAsStateWithLifecycle()

    var pendingDeleteTarget by remember { mutableStateOf<PersonWithDocuments?>(null) }
    var showTextOnlyPdfDialog by remember { mutableStateOf(false) }
    var textOnlyInitialIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingTextOnlyIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingTextOnlyIncludeRefs by remember { mutableStateOf(true) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestorePreview by remember { mutableStateOf<BackupArchivePreview?>(null) }

    val zipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let { viewModel.exportListSelectionAsZip(it) }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = viewModel.inspectBackupArchive(uri)
                res.onSuccess { preview ->
                    pendingRestoreUri = uri
                    pendingRestorePreview = preview
                }
            }
        }
    }

    val textOnlyPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null && pendingTextOnlyIds.isNotEmpty()) {
            viewModel.exportTextOnlyPeoplePdf(
                selectedPersonIds = pendingTextOnlyIds,
                includeLandRefs = pendingTextOnlyIncludeRefs,
                destinationUri = uri,
            )
        }
    }

    if (selectionMode) {
        BackHandler {
            viewModel.toggleListSelectionMode(false)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            if (selectionMode) {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.records_selected_count, selectedIds.size),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = { viewModel.toggleListSelectionMode(false) },
                            modifier = Modifier.testTag("close_selection_button"),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.records_exit_selection))
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.selectAllVisibleInList() },
                            modifier = Modifier.testTag("select_all_list_button"),
                        ) {
                            Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.records_select_all_visible))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = if (allRecords.size == 1) {
                                    stringResource(R.string.records_stored_one, allRecords.size)
                                } else {
                                    stringResource(R.string.records_stored_other, allRecords.size)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        if (allRecords.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    textOnlyInitialIds = allRecords.map { it.person.id }.toSet()
                                    showTextOnlyPdfDialog = true
                                },
                                modifier = Modifier.testTag("records_text_pdf_button"),
                            ) {
                                Icon(
                                    Icons.Default.PictureAsPdf,
                                    contentDescription = stringResource(R.string.records_export_text_pdf_cd),
                                )
                            }
                            IconButton(
                                onClick = { viewModel.toggleListSelectionMode(true) },
                                modifier = Modifier.testTag("toggle_multi_select_button"),
                            ) {
                                Icon(Icons.Default.Checklist, contentDescription = stringResource(R.string.records_select_multiple))
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!selectionMode) {
                ExtendedFloatingActionButton(
                    onClick = onAddPerson,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.records_add_person)) },
                    modifier = Modifier.testTag("add_person_fab"),
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(visible = selectionMode && selectedIds.isNotEmpty()) {
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { viewModel.printSelectedFromList(context) },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("list_print_selected_button"),
                        ) {
                            Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.common_print), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        FilledTonalButton(
                            onClick = {
                                textOnlyInitialIds = selectedIds
                                showTextOnlyPdfDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .height(48.dp)
                                .testTag("list_text_pdf_button"),
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.records_text_pdf), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        FilledTonalButton(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                                zipLauncher.launch("RecordVault_Export_$stamp.zip")
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier
                                .weight(0.9f)
                                .height(48.dp)
                                .testTag("list_export_zip_button"),
                        ) {
                            Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.common_zip), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                val ids = selectedIds
                                viewModel.toggleListSelectionMode(false)
                                onOpenBatchWithSelection(ids)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier
                                .weight(0.95f)
                                .height(48.dp)
                                .testTag("list_hierarchy_button"),
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.records_tree), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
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
                // Search Bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = viewModel::updateSearchQuery,
                    placeholder = {
                        Text(
                            stringResource(R.string.records_search_hint),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = stringResource(R.string.common_search)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { viewModel.updateSearchQuery("") },
                                modifier = Modifier.testTag("clear_search_button"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_clear_search))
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
                        .testTag("records_search_input"),
                )

                // Taluka & District filter chips (Thane talukas prioritized)
                val filterTalukas = remember(talukas) {
                    if (talukas.isEmpty()) emptyList() else talukas
                }
                if (filterTalukas.isNotEmpty() || districts.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedDistrict == null && selectedTaluka == null,
                            onClick = {
                                viewModel.selectDistrictFilter(null)
                                viewModel.selectTalukaFilter(null)
                            },
                            label = { Text(stringResource(R.string.common_all_count, allRecords.size)) },
                            modifier = Modifier.testTag("filter_all_chip"),
                        )
                        filterTalukas.forEach { taluka ->
                            FilterChip(
                                selected = selectedTaluka.equals(taluka, ignoreCase = true),
                                onClick = { viewModel.selectTalukaFilter(taluka) },
                                label = { Text(taluka) },
                            )
                        }
                        if (districts.size > 1) {
                            districts.forEach { district ->
                                FilterChip(
                                    selected = selectedDistrict.equals(district, ignoreCase = true),
                                    onClick = { viewModel.selectDistrictFilter(district) },
                                    label = { Text(stringResource(R.string.records_district_suffix, district)) },
                                )
                            }
                        }
                    }
                }

                if (records.isEmpty()) {
                    EmptyRecordsView(
                        isSearching = searchQuery.isNotBlank() || selectedDistrict != null || selectedTaluka != null,
                        onAddPerson = onAddPerson,
                        onRestoreBackup = {
                            restoreBackupLauncher.launch(
                                arrayOf(
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/octet-stream",
                                )
                            )
                        },
                        onClearFilters = {
                            viewModel.updateSearchQuery("")
                            viewModel.selectDistrictFilter(null)
                            viewModel.selectTalukaFilter(null)
                        },
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 96.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(records, key = { it.person.id }) { record ->
                            val isSelected = record.person.id in selectedIds
                            PersonRecordCard(
                                record = record,
                                viewModel = viewModel,
                                selectionMode = selectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (selectionMode) {
                                        viewModel.toggleListRecordSelection(record.person.id)
                                    } else {
                                        onOpenDetail(record.person.id)
                                    }
                                },
                                onLongClick = {
                                    if (!selectionMode) {
                                        viewModel.toggleListSelectionMode(true)
                                    }
                                    viewModel.toggleListRecordSelection(record.person.id)
                                },
                                onEdit = { onEditPerson(record.person.id) },
                                onOpenLandRecords = { onOpenLandRecords(record.person.id) },
                                onPrint = { viewModel.printSinglePerson(context, record) },
                                onDelete = { pendingDeleteTarget = record },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDeleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTarget = null },
            title = { Text(stringResource(R.string.records_delete_dialog_title)) },
            text = {
                Text(stringResource(R.string.records_delete_dialog_message, target.person.name))
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deletePerson(target)
                        pendingDeleteTarget = null
                    },
                    modifier = Modifier.testTag("confirm_delete_person_button"),
                ) {
                    Text(stringResource(R.string.common_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showTextOnlyPdfDialog) {
        TextOnlyPeoplePdfDialog(
            records = allRecords,
            initialSelectedIds = textOnlyInitialIds,
            onDismiss = { showTextOnlyPdfDialog = false },
            onSavePdf = { ids, includeRefs ->
                pendingTextOnlyIds = ids
                pendingTextOnlyIncludeRefs = includeRefs
                showTextOnlyPdfDialog = false
                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                textOnlyPdfLauncher.launch("RecordVault_People_TextOnly_$stamp.pdf")
            },
            onSharePdf = { ids, includeRefs ->
                showTextOnlyPdfDialog = false
                viewModel.shareTextOnlyPeoplePdf(context, ids, includeRefs)
            },
        )
    }

    val restoreUri = pendingRestoreUri
    val restorePreview = pendingRestorePreview
    if (restoreUri != null && restorePreview != null) {
        BackupRestorePreviewDialog(
            preview = restorePreview,
            existingRecordCount = allRecords.size,
            onDismiss = {
                pendingRestoreUri = null
                pendingRestorePreview = null
            },
            onRebuildReplace = {
                viewModel.restoreLocalBackupZip(restoreUri, replaceExisting = true)
                pendingRestoreUri = null
                pendingRestorePreview = null
            },
            onMerge = {
                viewModel.restoreLocalBackupZip(restoreUri, replaceExisting = false)
                pendingRestoreUri = null
                pendingRestorePreview = null
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun PersonRecordCard(
    record: PersonWithDocuments,
    viewModel: VaultViewModel,
    selectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onEdit: () -> Unit,
    onOpenLandRecords: () -> Unit,
    onPrint: () -> Unit,
    onDelete: () -> Unit,
) {
    val person = record.person
    var menuExpanded by remember { mutableStateOf(false) }

    val totalDocs = record.documents.size +
        (if (!person.photoPath.isNullOrBlank()) 1 else 0) +
        (if (!person.passbookPath.isNullOrBlank()) 1 else 0) +
        (if (!person.aadhaarPath.isNullOrBlank()) 1 else 0)
    val locationLine = listOf(person.village, person.taluka, person.district)
        .filter { it.isNotBlank() }
        .joinToString(" • ")

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 3.dp else 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .testTag("person_card_${person.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }

            PersonAvatar(
                name = person.name,
                photoPath = person.photoPath,
                mediaStorage = viewModel.mediaStorage,
                size = 54.dp,
            )

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = person.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (locationLine.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.LocationOn,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = locationLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (person.phoneNumber.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Phone,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = person.phoneNumber,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    if (person.bankAccountNumber.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.AccountBalance,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.tertiary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = maskBankAccount(person.bankAccountNumber),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    if (person.aadhaarNumber.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Badge,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = maskAadhaarNumber(person.aadhaarNumber),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                if (totalDocs > 0) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.Description,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Spacer(Modifier.width(4.dp))
                            val summaryText = buildList {
                                if (!person.photoPath.isNullOrBlank()) add(stringResource(R.string.common_photo))
                                if (!person.passbookPath.isNullOrBlank()) add(stringResource(R.string.common_passbook))
                                if (!person.aadhaarPath.isNullOrBlank()) add(stringResource(R.string.common_aadhaar))
                                if (record.documents.isNotEmpty()) {
                                    add(
                                        if (record.documents.size == 1) {
                                            stringResource(R.string.records_doc_one, record.documents.size)
                                        } else {
                                            stringResource(R.string.records_doc_other, record.documents.size)
                                        }
                                    )
                                }
                            }.joinToString(" • ")
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            if (!selectionMode) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("card_menu_${person.id}"),
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.common_more_actions_for, person.name),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.records_menu_land)) },
                            leadingIcon = { Icon(Icons.Default.Landscape, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onOpenLandRecords()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_edit)) },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.records_menu_print_dossier)) },
                            leadingIcon = { Icon(Icons.Default.Print, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onPrint()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_delete)) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyRecordsView(
    isSearching: Boolean,
    onAddPerson: () -> Unit,
    onRestoreBackup: () -> Unit,
    onClearFilters: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (!isSearching) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_records),
                contentDescription = stringResource(R.string.records_empty_illustration_cd),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .height(190.dp)
                    .clip(MaterialTheme.shapes.large),
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.records_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onAddPerson,
                modifier = Modifier.testTag("empty_add_person_button"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.records_empty_add_first))
            }
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(
                onClick = onRestoreBackup,
                modifier = Modifier.testTag("empty_restore_backup_button"),
            ) {
                Icon(Icons.Default.Restore, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.records_empty_restore))
            }
        } else {
            Icon(
                Icons.Default.Search,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.records_no_matches),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(16.dp))
            AssistChip(
                onClick = onClearFilters,
                label = { Text(stringResource(R.string.records_clear_filters)) },
            )
        }
    }
}
