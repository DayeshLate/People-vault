package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.PersonDocumentEntity
import com.example.data.storage.MediaStorageManager
import com.example.ui.components.PersonAvatar
import com.example.ui.components.TitledDocumentImportDialog
import com.example.ui.components.formatFileSize
import com.example.ui.components.maskAadhaarNumber
import com.example.ui.components.maskBankAccount
import com.example.ui.theme.MonoFontFamily
import com.example.ui.viewmodel.VaultViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonDetailScreen(
    personId: Long,
    viewModel: VaultViewModel,
    onNavigateBack: () -> Unit,
    onEditPerson: (Long) -> Unit,
    onOpenLandRecords: (Long) -> Unit,
    onOpenDocumentViewer: (title: String, relativePath: String, mimeType: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recordState by viewModel.observePerson(personId).collectAsStateWithLifecycle(initialValue = null)
    val record = recordState

    var showFullAccount by remember { mutableStateOf(false) }
    var showFullAadhaar by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showDeletePersonDialog by remember { mutableStateOf(false) }
    var showAddTitledDocDialog by remember { mutableStateOf(false) }
    var docPendingDelete by remember { mutableStateOf<PersonDocumentEntity?>(null) }
    var docPendingRename by remember { mutableStateOf<PersonDocumentEntity?>(null) }
    var renameText by remember { mutableStateOf("") }

    // Pending single-file export state
    var pendingExportPath by remember { mutableStateOf<String?>(null) }
    var pendingExportLabel by remember { mutableStateOf("Document") }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val current = record ?: return@rememberLauncherForActivityResult
        uri?.let { viewModel.exportPersonDossierPdf(current, it) }
    }

    val exportSingleDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val path = pendingExportPath ?: return@rememberLauncherForActivityResult
        uri?.let { viewModel.exportStoredFileToUri(path, it, pendingExportLabel) }
        pendingExportPath = null
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(record?.person?.name ?: stringResource(R.string.detail_title_fallback), maxLines = 1) },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("detail_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    if (record != null) {
                        IconButton(
                            onClick = { onEditPerson(record.person.id) },
                            modifier = Modifier.testTag("detail_edit_button"),
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.detail_edit_cd))
                        }
                        IconButton(
                            onClick = { viewModel.printSinglePerson(context, record) },
                            modifier = Modifier.testTag("detail_print_button"),
                        ) {
                            Icon(Icons.Default.Print, contentDescription = stringResource(R.string.detail_print_cd))
                        }
                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier.testTag("detail_more_button"),
                            ) {
                                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.common_more_options))
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.detail_export_dossier_pdf)) },
                                    leadingIcon = { Icon(Icons.Default.PictureAsPdf, contentDescription = null) },
                                    onClick = {
                                        showMoreMenu = false
                                        val safeName = MediaStorageManager.sanitizeSegment(record.person.name)
                                        exportPdfLauncher.launch("${safeName}_Dossier.pdf")
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.detail_share_dossier_pdf)) },
                                    leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.sharePersonPdf(context, record)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.detail_delete_record)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        showDeletePersonDialog = true
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (record == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.detail_loading), style = MaterialTheme.typography.bodyLarge)
            }
            return@Scaffold
        }

        val person = record.person

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Hero Profile Card
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Box(
                                modifier = Modifier.clickable(enabled = !person.photoPath.isNullOrBlank()) {
                                    person.photoPath?.let { path ->
                                        onOpenDocumentViewer(
                                            "${person.name} — ${context.getString(R.string.common_photo)}",
                                            path,
                                            "image/jpeg",
                                        )
                                    }
                                },
                            ) {
                                PersonAvatar(
                                    name = person.name,
                                    photoPath = person.photoPath,
                                    mediaStorage = viewModel.mediaStorage,
                                    size = 76.dp,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = person.name,
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                                val loc = listOf(person.village, person.taluka, person.district)
                                    .filter { it.isNotBlank() }
                                    .joinToString(", ")
                                if (loc.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Default.LocationOn,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = loc,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider()

                        if (person.phoneNumber.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    Text(
                                        text = stringResource(R.string.common_phone_number),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = person.phoneNumber,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFontFamily),
                                    )
                                }
                                Row {
                                    IconButton(
                                        onClick = {
                                            copyText(context, context.getString(R.string.common_phone), person.phoneNumber)
                                        },
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.detail_copy_phone_cd))
                                    }
                                    IconButton(
                                        onClick = {
                                            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${person.phoneNumber}"))
                                            runCatching { context.startActivity(dialIntent) }
                                        },
                                    ) {
                                        Icon(
                                            Icons.Default.Call,
                                            contentDescription = stringResource(R.string.detail_call_cd, person.name),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            DetailMetricBox(stringResource(R.string.common_district), person.district.ifBlank { "—" }, Modifier.weight(1f))
                            DetailMetricBox(stringResource(R.string.common_taluka), person.taluka.ifBlank { "—" }, Modifier.weight(1f))
                            DetailMetricBox(stringResource(R.string.common_village), person.village.ifBlank { "—" }, Modifier.weight(1f))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Default.AccountBalance,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                Text(
                                        text = stringResource(R.string.common_bank_account_no),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = if (person.bankAccountNumber.isBlank()) {
                                            "—"
                                        } else if (showFullAccount) {
                                            person.bankAccountNumber
                                        } else {
                                            maskBankAccount(person.bankAccountNumber)
                                        },
                                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
                                    )
                                }
                            }
                            if (person.bankAccountNumber.isNotBlank()) {
                                Row {
                                    IconButton(onClick = { showFullAccount = !showFullAccount }) {
                                        Icon(
                                            imageVector = if (showFullAccount) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (showFullAccount) {
                                                stringResource(R.string.detail_hide_account_cd)
                                            } else {
                                                stringResource(R.string.detail_show_account_cd)
                                            },
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            copyText(context, context.getString(R.string.common_bank_account), person.bankAccountNumber)
                                        },
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.detail_copy_account_cd))
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Default.Badge,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = stringResource(R.string.common_aadhaar_card_no),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = if (person.aadhaarNumber.isBlank()) {
                                            "—"
                                        } else if (showFullAadhaar) {
                                            person.aadhaarNumber
                                        } else {
                                            maskAadhaarNumber(person.aadhaarNumber)
                                        },
                                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
                                    )
                                }
                            }
                            if (person.aadhaarNumber.isNotBlank()) {
                                Row {
                                    IconButton(onClick = { showFullAadhaar = !showFullAadhaar }) {
                                        Icon(
                                            imageVector = if (showFullAadhaar) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (showFullAadhaar) {
                                                stringResource(R.string.detail_hide_aadhaar_cd)
                                            } else {
                                                stringResource(R.string.detail_show_aadhaar_cd)
                                            },
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            copyText(context, context.getString(R.string.common_aadhaar_card_no), person.aadhaarNumber)
                                        },
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.detail_copy_aadhaar_cd))
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { viewModel.printSinglePerson(context, record) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("detail_print_dossier_btn"),
                            ) {
                                Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.detail_print_dossier))
                            }
                            FilledTonalButton(
                                onClick = {
                                    val safeName = MediaStorageManager.sanitizeSegment(person.name)
                                    exportPdfLauncher.launch("${safeName}_Dossier.pdf")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("detail_export_pdf_btn"),
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.detail_export_pdf))
                            }
                        }

                        val count712 = record.documents.count { it.isSatbara712 }
                        val count8A = record.documents.count { it.isKhate8A && !it.isSatbara712 }
                        OutlinedButton(
                            onClick = { onOpenLandRecords(person.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_land_records_btn"),
                        ) {
                            Icon(Icons.Default.Landscape, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (count712 + count8A > 0) {
                                    stringResource(R.string.detail_land_records_counts, count712, count8A)
                                } else {
                                    stringResource(R.string.detail_land_records_empty)
                                }
                            )
                        }
                    }
                }

                val notAddedText = stringResource(R.string.detail_not_added)

                // Photo Card
                val photoTitle = stringResource(R.string.common_photo)
                PrimaryAttachmentCard(
                    sectionTitle = photoTitle,
                    emptyMessage = notAddedText,
                    storedPath = person.photoPath,
                    personName = person.name,
                    exportFileBase = "${MediaStorageManager.sanitizeSegment(person.name)}_photo",
                    viewModel = viewModel,
                    onView = { path, mime ->
                        onOpenDocumentViewer("${person.name} — $photoTitle", path, mime)
                    },
                    onExport = { path, suggestedName ->
                        pendingExportPath = path
                        pendingExportLabel = photoTitle
                        exportSingleDocLauncher.launch(suggestedName)
                    },
                    onShare = { path, mime ->
                        viewModel.shareStoredFile(context, path, mime, "${person.name} $photoTitle")
                    },
                    contentScale = ContentScale.Fit,
                    testTagPrefix = "detail_photo",
                )

                // Bank Passbook Card
                val passbookTitle = stringResource(R.string.common_bank_passbook)
                PrimaryAttachmentCard(
                    sectionTitle = passbookTitle,
                    emptyMessage = notAddedText,
                    storedPath = person.passbookPath,
                    personName = person.name,
                    exportFileBase = "${MediaStorageManager.sanitizeSegment(person.name)}_passbook",
                    viewModel = viewModel,
                    onView = { path, mime ->
                        onOpenDocumentViewer("${person.name} — $passbookTitle", path, mime)
                    },
                    onExport = { path, suggestedName ->
                        pendingExportPath = path
                        pendingExportLabel = passbookTitle
                        exportSingleDocLauncher.launch(suggestedName)
                    },
                    onShare = { path, mime ->
                        viewModel.shareStoredFile(context, path, mime, "${person.name} $passbookTitle")
                    },
                )

                // Aadhaar Card Card
                val aadhaarTitle = stringResource(R.string.common_aadhaar_card)
                PrimaryAttachmentCard(
                    sectionTitle = aadhaarTitle,
                    emptyMessage = notAddedText,
                    storedPath = person.aadhaarPath,
                    personName = person.name,
                    exportFileBase = "${MediaStorageManager.sanitizeSegment(person.name)}_aadhaar",
                    viewModel = viewModel,
                    onView = { path, mime ->
                        onOpenDocumentViewer("${person.name} — $aadhaarTitle", path, mime)
                    },
                    onExport = { path, suggestedName ->
                        pendingExportPath = path
                        pendingExportLabel = aadhaarTitle
                        exportSingleDocLauncher.launch(suggestedName)
                    },
                    onShare = { path, mime ->
                        viewModel.shareStoredFile(context, path, mime, "${person.name} $aadhaarTitle")
                    },
                )

                // Other Titled Documents Card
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
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.detail_other_documents_count, record.documents.size),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            FilledTonalIconButton(
                                onClick = { showAddTitledDocDialog = true },
                                modifier = Modifier.testTag("detail_import_doc_button"),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.detail_add_document_cd))
                            }
                        }

                        if (record.documents.isEmpty()) {
                            Text(
                                text = stringResource(R.string.detail_no_documents),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            record.documents.forEach { doc ->
                                DocumentRowCard(
                                    doc = doc,
                                    onView = {
                                        onOpenDocumentViewer(doc.title, doc.filePath, doc.mimeType)
                                    },
                                    onRename = {
                                        docPendingRename = doc
                                        renameText = doc.title
                                    },
                                    onExport = {
                                        pendingExportPath = doc.filePath
                                        pendingExportLabel = doc.title
                                        val ext = viewModel.mediaStorage.resolveSafeFile(doc.filePath)?.extension
                                            ?: if (doc.isPdf) "pdf" else "jpg"
                                        exportSingleDocLauncher.launch("${MediaStorageManager.sanitizeSegment(doc.title)}.$ext")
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

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showAddTitledDocDialog && record != null) {
        TitledDocumentImportDialog(
            personUuid = record.person.uuid,
            importMedia = { uri, uuid, role -> viewModel.importMediaForDraft(uri, uuid, role) },
            onDismiss = { showAddTitledDocDialog = false },
            onConfirm = { title, imported ->
                scope.launch {
                    viewModel.repository.mediaStorage.resolveSafeFile(imported.relativePath)
                    // Insert directly using DAO via repository helper
                    val newDoc = com.example.data.local.PersonDocumentEntity(
                        personId = record.person.id,
                        title = title,
                        filePath = imported.relativePath,
                        mimeType = imported.mimeType,
                        fileSizeBytes = imported.sizeBytes,
                    )
                    viewModel.repository.savePersonWithDocuments(
                        existingId = record.person.id,
                        existingUuid = record.person.uuid,
                        name = record.person.name,
                        phoneNumber = record.person.phoneNumber,
                        district = record.person.district,
                        taluka = record.person.taluka,
                        village = record.person.village,
                        bankAccountNumber = record.person.bankAccountNumber,
                        aadhaarNumber = record.person.aadhaarNumber,
                        photoPath = record.person.photoPath,
                        passbookPath = record.person.passbookPath,
                        aadhaarPath = record.person.aadhaarPath,
                        pendingDocuments = listOf(
                            com.example.data.repository.PendingDocDraft(
                                existingDocId = null,
                                title = newDoc.title,
                                relativePath = newDoc.filePath,
                                mimeType = newDoc.mimeType,
                                sizeBytes = newDoc.fileSizeBytes,
                            )
                        ),
                        removedDocIds = emptySet(),
                        removedMediaPaths = emptySet(),
                    )
                }
                showAddTitledDocDialog = false
            },
        )
    }

    docPendingRename?.let { doc ->
        AlertDialog(
            onDismissRequest = { docPendingRename = null },
            title = { Text(stringResource(R.string.detail_rename_doc_title)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text(stringResource(R.string.detail_doc_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateDocumentTitle(doc.id, renameText)
                        docPendingRename = null
                    },
                ) {
                    Text(stringResource(R.string.common_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { docPendingRename = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showDeletePersonDialog && record != null) {
        AlertDialog(
            onDismissRequest = { showDeletePersonDialog = false },
            title = { Text(stringResource(R.string.detail_delete_person_title, record.person.name)) },
            text = { Text(stringResource(R.string.detail_delete_person_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        showDeletePersonDialog = false
                        viewModel.deletePerson(record, onDeleted = onNavigateBack)
                    },
                ) {
                    Text(stringResource(R.string.common_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeletePersonDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    docPendingDelete?.let { doc ->
        AlertDialog(
            onDismissRequest = { docPendingDelete = null },
            title = { Text(stringResource(R.string.detail_remove_doc_title)) },
            text = { Text(stringResource(R.string.detail_remove_doc_message, doc.title)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteDocument(doc)
                        docPendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_remove))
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
private fun PrimaryAttachmentCard(
    sectionTitle: String,
    emptyMessage: String,
    storedPath: String?,
    personName: String,
    exportFileBase: String,
    viewModel: VaultViewModel,
    onView: (path: String, mimeType: String) -> Unit,
    onExport: (path: String, suggestedName: String) -> Unit,
    onShare: (path: String, mimeType: String) -> Unit,
    contentScale: ContentScale = ContentScale.Crop,
    testTagPrefix: String? = null,
) {
    val file = remember(storedPath) { viewModel.mediaStorage.resolveSafeFile(storedPath) }
    val isPdf = remember(storedPath) { storedPath?.endsWith(".pdf", ignoreCase = true) == true }
    val mimeType = if (isPdf) "application/pdf" else "image/jpeg"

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
                text = sectionTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (file != null && storedPath != null) {
                if (isPdf) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onView(storedPath, mimeType) },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Default.PictureAsPdf,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(32.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("$personName — $sectionTitle.pdf", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = stringResource(R.string.detail_pdf_tap_preview, formatFileSize(file.length())),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    AsyncImage(
                        model = file,
                        contentDescription = stringResource(R.string.common_image_cd, sectionTitle),
                        contentScale = contentScale,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { onView(storedPath, mimeType) }
                            .then(
                                if (testTagPrefix != null) Modifier.testTag("${testTagPrefix}_image")
                                else Modifier
                            ),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onView(storedPath, mimeType) },
                        modifier = if (testTagPrefix != null) Modifier.testTag("${testTagPrefix}_view_btn") else Modifier,
                    ) {
                        Text(stringResource(R.string.detail_view_full))
                    }
                    OutlinedButton(
                        onClick = {
                            val ext = file.extension.ifBlank { if (isPdf) "pdf" else "jpg" }
                            onExport(storedPath, "$exportFileBase.$ext")
                        },
                        modifier = if (testTagPrefix != null) Modifier.testTag("${testTagPrefix}_export_btn") else Modifier,
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.common_export))
                    }
                    IconButton(
                        onClick = { onShare(storedPath, mimeType) },
                        modifier = if (testTagPrefix != null) Modifier.testTag("${testTagPrefix}_share_btn") else Modifier,
                    ) {
                        Icon(Icons.Default.Share, contentDescription = stringResource(R.string.common_share_cd, sectionTitle))
                    }
                }
            } else {
                Text(
                    text = emptyMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DetailMetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun DocumentRowCard(
    doc: PersonDocumentEntity,
    onView: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onView)
            .testTag("doc_row_${doc.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (doc.isPdf) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.primaryContainer
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (doc.isPdf) Icons.Default.PictureAsPdf else Icons.Default.Image,
                    contentDescription = null,
                    tint = if (doc.isPdf) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.titleSmall,
                )
                val typeLabel = if (doc.isPdf) {
                    stringResource(R.string.common_pdf_document)
                } else {
                    stringResource(R.string.common_image)
                }
                Text(
                    text = "$typeLabel • ${formatFileSize(doc.fileSizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRename) {
                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.common_rename_cd, doc.title))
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

private fun copyText(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, context.getString(R.string.common_copied, label), Toast.LENGTH_SHORT).show()
}
