package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.PersonDocumentEntity
import com.example.data.local.PersonWithDocuments
import com.example.data.storage.CameraCaptureHelper
import com.example.data.storage.MediaStorageManager
import com.example.domain.export.PersonSelectionConfig
import com.example.domain.export.RecordsPrintDocumentAdapter
import com.example.domain.scraper.PortalTarget
import com.example.ui.components.MahabhulekhPortalView
import com.example.ui.components.formatFileSize
import com.example.ui.viewmodel.VaultViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonLandRecordsScreen(
    personId: Long,
    viewModel: VaultViewModel,
    onNavigateBack: () -> Unit,
    onOpenDocumentViewer: (title: String, relativePath: String, mimeType: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val record by viewModel.observePerson(personId).collectAsStateWithLifecycle(initialValue = null)

    var mainModeTab by remember { mutableIntStateOf(0) } // 0 = Saved Extracts, 1 = Live Web Scraper
    var initialPortal by remember { mutableStateOf(PortalTarget.MAHABHULEKH) }
    var selectedTab by remember { mutableStateOf("ALL") } // ALL, 7/12, 8A
    var addDialogCategory by remember { mutableStateOf<String?>(null) }
    var docPendingDelete by remember { mutableStateOf<PersonDocumentEntity?>(null) }

    var pendingExportPath by remember { mutableStateOf<String?>(null) }
    var pendingExportLabel by remember { mutableStateOf("LandRecord") }

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val path = pendingExportPath ?: return@rememberLauncherForActivityResult
        uri?.let { viewModel.exportStoredFileToUri(path, it, pendingExportLabel) }
        pendingExportPath = null
    }

    val folderScanLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val current = record ?: return@rememberLauncherForActivityResult
        treeUri?.let {
            viewModel.importMatchingLandRecordsFromFolder(current, it)
        }
    }

    val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.land_title), maxLines = 1)
                        record?.let {
                            Text(
                                text = it.person.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("land_records_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    val current = record
                    val landDocs = current?.documents?.filter { it.isLandRecord }.orEmpty()
                    if (current != null && landDocs.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                val printManager = context.getSystemService(Context.PRINT_SERVICE) as? android.print.PrintManager
                                if (printManager != null) {
                                    val cfg = PersonSelectionConfig(
                                        includeDetails = true,
                                        includePhoto = false,
                                        includePassbook = false,
                                        includeAadhaar = false,
                                        selectedDocumentIds = landDocs.map { it.id }.toSet(),
                                    )
                                    val jobName = "LandRecords_${MediaStorageManager.sanitizeSegment(current.person.name)}"
                                    val adapter = RecordsPrintDocumentAdapter(
                                        context = context,
                                        pdfExportEngine = viewModel.pdfEngine,
                                        jobName = jobName,
                                        records = listOf(current),
                                        selections = mapOf(current.person.id to cfg),
                                    )
                                    printManager.print(
                                        jobName,
                                        adapter,
                                        android.print.PrintAttributes.Builder()
                                            .setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4)
                                            .build(),
                                    )
                                }
                            },
                            modifier = Modifier.testTag("print_land_records_button"),
                        ) {
                            Icon(Icons.Default.Print, contentDescription = stringResource(R.string.land_print_all_cd))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        val current = record
        if (current == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.land_loading))
            }
            return@Scaffold
        }

        val person = current.person
        val allLandDocs = remember(current.documents) {
            current.documents.filter { it.isLandRecord }
        }
        val docs712 = remember(allLandDocs) { allLandDocs.filter { it.isSatbara712 } }
        val docs8A = remember(allLandDocs) { allLandDocs.filter { it.isKhate8A && !it.isSatbara712 } }

        val displayedDocs = remember(allLandDocs, docs712, docs8A, selectedTab) {
            when (selectedTab) {
                PersonDocumentEntity.CATEGORY_7_12 -> docs712
                PersonDocumentEntity.CATEGORY_8_A -> docs8A
                else -> allLandDocs
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!(mainModeTab == 1 && isKeyboardOpen)) {
                PrimaryTabRow(selectedTabIndex = mainModeTab) {
                    Tab(
                        selected = mainModeTab == 0,
                        onClick = { mainModeTab = 0 },
                        text = { Text(stringResource(R.string.land_tab_saved_count, allLandDocs.size)) },
                        modifier = Modifier.testTag("land_tab_saved"),
                    )
                    Tab(
                        selected = mainModeTab == 1,
                        onClick = { mainModeTab = 1 },
                        text = { Text(stringResource(R.string.land_tab_scraper)) },
                        modifier = Modifier.testTag("land_tab_scraper"),
                    )
                }
            }

            if (mainModeTab == 1) {
                BackHandler { mainModeTab = 0 }
                MahabhulekhPortalView(
                    record = current,
                    initialPortal = initialPortal,
                    viewModel = viewModel,
                    onSavedExtract = { mainModeTab = 0 },
                    modifier = Modifier.weight(1f),
                )
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 680.dp),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Person & Location Details Card
                        item {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                ),
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Default.Landscape,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = person.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    val loc = listOfNotNull(
                                        person.village.takeIf { it.isNotBlank() }?.let {
                                            stringResource(R.string.land_loc_village, it)
                                        },
                                        person.taluka.takeIf { it.isNotBlank() }?.let {
                                            stringResource(R.string.land_loc_taluka, it)
                                        },
                                        person.district.takeIf { it.isNotBlank() }?.let {
                                            stringResource(R.string.land_loc_district, it)
                                        },
                                    ).joinToString("  •  ")
                                    Text(
                                        text = loc.ifBlank { stringResource(R.string.land_loc_not_set) },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        AssistChip(
                                            onClick = {
                                                copyLandText(context, context.getString(R.string.common_name), person.name)
                                            },
                                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text(stringResource(R.string.land_copy_name)) },
                                        )
                                        if (person.village.isNotBlank()) {
                                            AssistChip(
                                                onClick = {
                                                    copyLandText(context, context.getString(R.string.common_village), person.village)
                                                },
                                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                                label = { Text(stringResource(R.string.land_copy_village)) },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Embedded Portal Web Scraper Card
                        item {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                                ),
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.land_portals_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Button(
                                            onClick = {
                                                initialPortal = PortalTarget.MAHABHULEKH
                                                mainModeTab = 1
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("open_mahabhulekh_scraper_btn"),
                                        ) {
                                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.land_portal_mahabhulekh), maxLines = 1)
                                        }
                                        FilledTonalButton(
                                            onClick = {
                                                initialPortal = PortalTarget.DIGITAL_SATBARA
                                                mainModeTab = 1
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("open_digitalsatbara_scraper_btn"),
                                        ) {
                                            Icon(Icons.Default.TravelExplore, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.land_portal_digital_satbara), maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }

                        // Add & Import Actions Card
                        item {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                                ),
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.land_import_local_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Button(
                                            onClick = { addDialogCategory = PersonDocumentEntity.CATEGORY_7_12 },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("add_712_button"),
                                        ) {
                                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.common_712))
                                        }
                                        FilledTonalButton(
                                            onClick = { addDialogCategory = PersonDocumentEntity.CATEGORY_8_A },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("add_8a_button"),
                                        ) {
                                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.common_8a))
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { folderScanLauncher.launch(null) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("scan_folder_land_records_btn"),
                                    ) {
                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.land_scan_folder))
                                    }
                                }
                            }
                        }

                        // Category Filter Chips
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = selectedTab == "ALL",
                                    onClick = { selectedTab = "ALL" },
                                    label = { Text(stringResource(R.string.common_all_count, allLandDocs.size)) },
                                )
                                FilterChip(
                                    selected = selectedTab == PersonDocumentEntity.CATEGORY_7_12,
                                    onClick = { selectedTab = PersonDocumentEntity.CATEGORY_7_12 },
                                    label = { Text(stringResource(R.string.land_chip_712_count, docs712.size)) },
                                )
                                FilterChip(
                                    selected = selectedTab == PersonDocumentEntity.CATEGORY_8_A,
                                    onClick = { selectedTab = PersonDocumentEntity.CATEGORY_8_A },
                                    label = { Text(stringResource(R.string.land_chip_8a_count, docs8A.size)) },
                                )
                            }
                        }

                        if (displayedDocs.isEmpty()) {
                            item {
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                                    ),
                                    shape = MaterialTheme.shapes.large,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.Landscape,
                                            contentDescription = null,
                                            modifier = Modifier.size(44.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = stringResource(R.string.land_empty),
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                }
                            }
                        } else {
                            items(displayedDocs, key = { it.id }) { doc ->
                                LandRecordDocCard(
                                    doc = doc,
                                    onView = {
                                        onOpenDocumentViewer(doc.title, doc.filePath, doc.mimeType)
                                    },
                                    onExport = {
                                        pendingExportPath = doc.filePath
                                        pendingExportLabel = doc.title
                                        val ext = viewModel.mediaStorage.resolveSafeFile(doc.filePath)?.extension
                                            ?: if (doc.isPdf) "pdf" else "jpg"
                                        exportDocLauncher.launch("${MediaStorageManager.sanitizeSegment(doc.title)}.$ext")
                                    },
                                    onShare = {
                                        viewModel.shareStoredFile(context, doc.filePath, doc.mimeType, doc.title)
                                    },
                                    onDelete = { docPendingDelete = doc },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    addDialogCategory?.let { category ->
        record?.let { current ->
            AddLandRecordBatchDialog(
                category = category,
                record = current,
                onDismiss = { addDialogCategory = null },
                onImportFiles = { refNo, customTitle, uris ->
                    viewModel.addBatchLandRecordDocuments(
                        record = current,
                        category = category,
                        referenceNumber = refNo,
                        customTitle = customTitle,
                        uris = uris,
                    )
                    addDialogCategory = null
                },
            )
        }
    }

    docPendingDelete?.let { doc ->
        AlertDialog(
            onDismissRequest = { docPendingDelete = null },
            title = { Text(stringResource(R.string.land_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.land_delete_message,
                        doc.title,
                        record?.person?.name ?: stringResource(R.string.land_this_person),
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteDocument(doc)
                        docPendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { docPendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun LandRecordDocCard(
    doc: PersonDocumentEntity,
    onView: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val badgeLabel = if (doc.isSatbara712) stringResource(R.string.common_712) else stringResource(R.string.common_8a)
    val badgeBg = if (doc.isSatbara712) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.tertiaryContainer
    }
    val badgeFg = if (doc.isSatbara712) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onView)
            .testTag("land_doc_card_${doc.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = badgeFg,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val refPrefix = if (doc.referenceNumber.isNotBlank()) {
                    if (doc.isSatbara712) {
                        stringResource(R.string.land_meta_gat, doc.referenceNumber)
                    } else {
                        stringResource(R.string.land_meta_khata, doc.referenceNumber)
                    }
                } else {
                    ""
                }
                val typeLabel = if (doc.isPdf) stringResource(R.string.common_pdf) else stringResource(R.string.common_image)
                Text(
                    text = "$refPrefix$typeLabel • ${formatFileSize(doc.fileSizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onExport) {
                Icon(Icons.Default.Download, contentDescription = stringResource(R.string.common_export_cd, doc.title))
            }
            IconButton(onClick = onShare) {
                Icon(Icons.Default.Share, contentDescription = stringResource(R.string.common_share_cd, doc.title))
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.common_delete_cd, doc.title),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun AddLandRecordBatchDialog(
    category: String,
    record: PersonWithDocuments,
    onDismiss: () -> Unit,
    onImportFiles: (refNo: String, customTitle: String, uris: List<Uri>) -> Unit,
) {
    val context = LocalContext.current
    val is712 = category == PersonDocumentEntity.CATEGORY_7_12
    var refNo by remember { mutableStateOf("") }
    var customTitle by remember { mutableStateOf("") }
    var pendingCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) {
            onImportFiles(refNo, customTitle, listOf(uri))
        }
    }

    val multiFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFiles(refNo, customTitle, uris)
        }
    }

    val multiPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFiles(refNo, customTitle, uris)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (is712) stringResource(R.string.land_add_712_title)
                else stringResource(R.string.land_add_8a_title)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(
                        R.string.land_for_person,
                        record.person.name,
                        record.person.village.ifBlank { record.person.taluka },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = refNo,
                    onValueChange = { refNo = it },
                    label = {
                        Text(
                            if (is712) stringResource(R.string.land_ref_gat_label)
                            else stringResource(R.string.land_ref_khata_label)
                        )
                    },
                    placeholder = {
                        Text(
                            if (is712) stringResource(R.string.land_ref_gat_hint)
                            else stringResource(R.string.land_ref_khata_hint)
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("land_ref_input"),
                )
                OutlinedTextField(
                    value = customTitle,
                    onValueChange = { customTitle = it },
                    label = { Text(stringResource(R.string.land_custom_title_label)) },
                    placeholder = {
                        Text(
                            "$category — ${record.person.village.ifBlank { record.person.name }}"
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("land_title_input"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (!CameraCaptureHelper.hasCameraApp(context)) {
                                Toast.makeText(context, context.getString(R.string.common_no_camera_app), Toast.LENGTH_SHORT).show()
                                return@OutlinedButton
                            }
                            val uri = CameraCaptureHelper.createTempCaptureUri(
                                context,
                                if (is712) "satbara_7_12" else "khate_8a",
                            )
                            pendingCameraUri = uri
                            runCatching { cameraLauncher.launch(uri) }.onFailure {
                                pendingCameraUri = null
                                Toast.makeText(context, context.getString(R.string.common_camera_open_error), Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("land_camera_btn"),
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.common_camera), maxLines = 1)
                    }
                    Button(
                        onClick = {
                            multiFilePicker.launch(arrayOf("application/pdf", "image/*"))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("land_pick_pdf_btn"),
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.common_pdf), maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = {
                            multiPhotoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("land_pick_images_btn"),
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.common_photos), maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

private fun copyLandText(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, context.getString(R.string.common_copied, label), Toast.LENGTH_SHORT).show()
}
