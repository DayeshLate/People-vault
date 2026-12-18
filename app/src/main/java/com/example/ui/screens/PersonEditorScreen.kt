package com.example.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.location.ThaneLocationData
import com.example.data.repository.PendingDocDraft
import com.example.data.storage.CameraCaptureHelper
import com.example.ui.components.AttachmentSlotCard
import com.example.ui.components.PersonAvatar
import com.example.ui.components.ThaneLocationSection
import com.example.ui.components.TitledDocumentImportDialog
import com.example.ui.components.formatFileSize
import com.example.ui.viewmodel.VaultViewModel
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonEditorScreen(
    personId: Long?,
    viewModel: VaultViewModel,
    onNavigateBack: () -> Unit,
    onSaved: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val distinctDistricts by viewModel.distinctDistricts.collectAsStateWithLifecycle()
    val distinctTalukas by viewModel.distinctTalukas.collectAsStateWithLifecycle()
    val distinctVillages by viewModel.distinctVillages.collectAsStateWithLifecycle()

    var loaded by rememberSaveable { mutableStateOf(personId == null) }
    var draftUuid by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }

    var name by rememberSaveable { mutableStateOf("") }
    var phoneNumber by rememberSaveable { mutableStateOf("") }
    var district by rememberSaveable {
        mutableStateOf(if (personId == null) ThaneLocationData.DEFAULT_DISTRICT else "")
    }
    var taluka by rememberSaveable { mutableStateOf("") }
    var village by rememberSaveable { mutableStateOf("") }
    var bankAccountNumber by rememberSaveable { mutableStateOf("") }
    var aadhaarNumber by rememberSaveable { mutableStateOf("") }
    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var passbookPath by rememberSaveable { mutableStateOf<String?>(null) }
    var aadhaarPath by rememberSaveable { mutableStateOf<String?>(null) }

    val pendingDocs = remember { mutableStateListOf<PendingDocDraft>() }
    val removedDocIds = remember { mutableSetOf<Long>() }
    val removedMediaPaths = remember { mutableSetOf<String>() }

    var nameError by remember { mutableStateOf<String?>(null) }
    var showAddTitledDocDialog by remember { mutableStateOf(false) }

    var pendingCameraTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    LaunchedEffect(personId) {
        if (personId != null && !loaded) {
            val existing = viewModel.getPersonOnce(personId)
            if (existing != null) {
                val p = existing.person
                draftUuid = p.uuid
                name = p.name
                phoneNumber = p.phoneNumber
                district = p.district
                taluka = p.taluka
                village = p.village
                bankAccountNumber = p.bankAccountNumber
                aadhaarNumber = p.aadhaarNumber
                photoPath = p.photoPath
                passbookPath = p.passbookPath
                aadhaarPath = p.aadhaarPath
                pendingDocs.clear()
                pendingDocs.addAll(
                    existing.documents.map { doc ->
                        PendingDocDraft(
                            existingDocId = doc.id,
                            tempKey = doc.uuid,
                            title = doc.title,
                            relativePath = doc.filePath,
                            mimeType = doc.mimeType,
                            sizeBytes = doc.fileSizeBytes,
                        )
                    }
                )
            }
            loaded = true
        }
    }

    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val capturedUri = pendingCameraUri
        val target = pendingCameraTarget
        pendingCameraUri = null
        pendingCameraTarget = null
        if (success && capturedUri != null && target != null) {
            scope.launch {
                val res = viewModel.importMediaForDraft(capturedUri, draftUuid, target)
                when (target) {
                    "photo" -> {
                        photoPath?.let { old -> removedMediaPaths.add(old) }
                        photoPath = res.relativePath
                    }
                    "passbook" -> {
                        passbookPath?.let { old -> removedMediaPaths.add(old) }
                        passbookPath = res.relativePath
                    }
                    "aadhaar" -> {
                        aadhaarPath?.let { old -> removedMediaPaths.add(old) }
                        aadhaarPath = res.relativePath
                    }
                }
            }
        }
    }

    fun launchCameraFor(target: String) {
        if (!CameraCaptureHelper.hasCameraApp(context)) {
            Toast.makeText(context, "No camera app available on this device", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = CameraCaptureHelper.createTempCaptureUri(context, target)
        pendingCameraTarget = target
        pendingCameraUri = uri
        runCatching { cameraCaptureLauncher.launch(uri) }.onFailure {
            pendingCameraTarget = null
            pendingCameraUri = null
            Toast.makeText(context, "Unable to open camera", Toast.LENGTH_SHORT).show()
        }
    }

    // Profile Photo Picker
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let {
            scope.launch {
                val res = viewModel.importMediaForDraft(it, draftUuid, "photo")
                photoPath?.let { old -> removedMediaPaths.add(old) }
                photoPath = res.relativePath
            }
        }
    }

    // Bank Passbook Pickers (Photo or PDF/File)
    val passbookPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let {
            scope.launch {
                val res = viewModel.importMediaForDraft(it, draftUuid, "passbook")
                passbookPath?.let { old -> removedMediaPaths.add(old) }
                passbookPath = res.relativePath
            }
        }
    }
    val passbookFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            scope.launch {
                val res = viewModel.importMediaForDraft(it, draftUuid, "passbook")
                passbookPath?.let { old -> removedMediaPaths.add(old) }
                passbookPath = res.relativePath
            }
        }
    }

    // Aadhaar Card Pickers (Photo or PDF/File)
    val aadhaarPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let {
            scope.launch {
                val res = viewModel.importMediaForDraft(it, draftUuid, "aadhaar")
                aadhaarPath?.let { old -> removedMediaPaths.add(old) }
                aadhaarPath = res.relativePath
            }
        }
    }
    val aadhaarFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            scope.launch {
                val res = viewModel.importMediaForDraft(it, draftUuid, "aadhaar")
                aadhaarPath?.let { old -> removedMediaPaths.add(old) }
                aadhaarPath = res.relativePath
            }
        }
    }

    fun attemptSave() {
        if (name.trim().isEmpty()) {
            nameError = "Please enter the person's name"
            return
        }
        nameError = null
        viewModel.savePerson(
            existingId = personId,
            existingUuid = draftUuid,
            name = name,
            phoneNumber = phoneNumber,
            district = district,
            taluka = taluka,
            village = village,
            bankAccountNumber = bankAccountNumber,
            aadhaarNumber = aadhaarNumber,
            photoPath = photoPath,
            passbookPath = passbookPath,
            aadhaarPath = aadhaarPath,
            pendingDocuments = pendingDocs.toList(),
            removedDocIds = removedDocIds.toSet(),
            removedMediaPaths = removedMediaPaths.toSet(),
            onSaved = onSaved,
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(if (personId == null) "Add Person" else "Edit Record")
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("editor_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { attemptSave() },
                        modifier = Modifier.testTag("editor_save_top_button"),
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save")
                    }
                },
            )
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
                    .widthIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Card 1: Photo & Identity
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
                        Text(
                            text = "Personal Details",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                    .testTag("pick_photo_avatar"),
                            ) {
                                PersonAvatar(
                                    name = name.ifBlank { "P" },
                                    photoPath = photoPath,
                                    mediaStorage = viewModel.mediaStorage,
                                    size = 76.dp,
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = {
                                            photoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        modifier = Modifier.testTag("pick_photo_button"),
                                    ) {
                                        Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (photoPath == null) "Gallery" else "Change")
                                    }
                                    OutlinedButton(
                                        onClick = { launchCameraFor("photo") },
                                        modifier = Modifier.testTag("camera_photo_button"),
                                    ) {
                                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Camera")
                                    }
                                }
                                if (photoPath != null) {
                                    TextButton(
                                        onClick = {
                                            photoPath?.let { removedMediaPaths.add(it) }
                                            photoPath = null
                                        },
                                    ) {
                                        Text("Remove Photo")
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = name,
                            onValueChange = {
                                name = it
                                if (nameError != null) nameError = null
                            },
                            label = { Text("Full Name *") },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                            isError = nameError != null,
                            supportingText = nameError?.let { err -> { Text(err) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_name"),
                        )

                        OutlinedTextField(
                            value = phoneNumber,
                            onValueChange = { phoneNumber = it },
                            label = { Text("Phone Number") },
                            leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_phone"),
                        )
                    }
                }

                // Card 2: Cascading Thane District -> Talukas -> Villages
                ThaneLocationSection(
                    district = district,
                    taluka = taluka,
                    village = village,
                    savedDistricts = distinctDistricts,
                    savedTalukas = distinctTalukas,
                    savedVillages = distinctVillages,
                    onDistrictChange = { district = it },
                    onTalukaChange = { taluka = it },
                    onVillageChange = { village = it },
                )

                // Card 3: Bank, Aadhaar & Custom Titled Documents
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
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            text = "Bank & Identity Documents",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        OutlinedTextField(
                            value = bankAccountNumber,
                            onValueChange = { bankAccountNumber = it },
                            label = { Text("Bank Account / Passbook No (Optional)") },
                            supportingText = { Text("Optional — leave blank if not available") },
                            leadingIcon = { Icon(Icons.Default.AccountBalance, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_bank_account"),
                        )

                        OutlinedTextField(
                            value = aadhaarNumber,
                            onValueChange = { input ->
                                val filtered = input.filter { it.isDigit() || it == ' ' || it == '-' }
                                if (filtered.count { it.isDigit() } <= 12) {
                                    aadhaarNumber = filtered
                                }
                            },
                            label = { Text("Aadhaar Card No (Optional)") },
                            placeholder = { Text("12-digit Aadhaar number") },
                            supportingText = { Text("Optional — leave blank if not available") },
                            leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_aadhaar_number"),
                        )

                        HorizontalDivider()

                        AttachmentSlotCard(
                            title = "Bank Passbook",
                            subtitle = "Attach front page photo, camera snap, or PDF of bank passbook",
                            storedPath = passbookPath,
                            mediaStorage = viewModel.mediaStorage,
                            onTakeCameraPhoto = { launchCameraFor("passbook") },
                            onPickImage = {
                                passbookPhotoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onImportPdfOrFile = {
                                passbookFilePicker.launch(arrayOf("application/pdf", "image/*"))
                            },
                            onRemove = {
                                passbookPath?.let { removedMediaPaths.add(it) }
                                passbookPath = null
                            },
                            testTagPrefix = "passbook",
                        )

                        HorizontalDivider()

                        AttachmentSlotCard(
                            title = "Aadhaar Card",
                            subtitle = "Attach Aadhaar Card photo, camera snap, or e-Aadhaar PDF",
                            storedPath = aadhaarPath,
                            mediaStorage = viewModel.mediaStorage,
                            onTakeCameraPhoto = { launchCameraFor("aadhaar") },
                            onPickImage = {
                                aadhaarPhotoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onImportPdfOrFile = {
                                aadhaarFilePicker.launch(arrayOf("application/pdf", "image/*"))
                            },
                            onRemove = {
                                aadhaarPath?.let { removedMediaPaths.add(it) }
                                aadhaarPath = null
                            },
                            testTagPrefix = "aadhaar",
                        )

                        HorizontalDivider()

                        // Custom-Titled Additional Documents
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Other Documents (${pendingDocs.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "Give any custom title and store PDF or image",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = { showAddTitledDocDialog = true },
                                modifier = Modifier.testTag("add_other_doc_button"),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add Doc")
                            }
                        }

                        pendingDocs.forEachIndexed { idx, doc ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                shape = MaterialTheme.shapes.medium,
                                tonalElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = if (doc.isPdf) Icons.Default.PictureAsPdf else Icons.Default.AttachFile,
                                        contentDescription = null,
                                        tint = if (doc.isPdf) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        OutlinedTextField(
                                            value = doc.title,
                                            onValueChange = { newTitle ->
                                                pendingDocs[idx] = doc.copy(title = newTitle)
                                            },
                                            label = { Text("Document Title") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "${if (doc.isPdf) "PDF" else "Image"} • ${formatFileSize(doc.sizeBytes)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            doc.existingDocId?.let { removedDocIds.add(it) }
                                            removedMediaPaths.add(doc.relativePath)
                                            pendingDocs.removeAt(idx)
                                        },
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Remove ${doc.title}",
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = { attemptSave() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("editor_save_bottom_button"),
                ) {
                    Icon(Icons.Default.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (personId == null) "Save Person Record" else "Update Record")
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showAddTitledDocDialog) {
        TitledDocumentImportDialog(
            personUuid = draftUuid,
            importMedia = { uri, uuid, role -> viewModel.importMediaForDraft(uri, uuid, role) },
            onDismiss = { showAddTitledDocDialog = false },
            onConfirm = { docTitle, imported ->
                pendingDocs.add(
                    PendingDocDraft(
                        existingDocId = null,
                        title = docTitle,
                        relativePath = imported.relativePath,
                        mimeType = imported.mimeType,
                        sizeBytes = imported.sizeBytes,
                    )
                )
                showAddTitledDocDialog = false
            },
        )
    }
}
