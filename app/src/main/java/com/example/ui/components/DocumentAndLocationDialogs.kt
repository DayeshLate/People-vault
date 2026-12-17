package com.example.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.location.ThaneLocationData
import com.example.data.storage.CameraCaptureHelper
import com.example.data.storage.ImportedMediaResult
import com.example.data.storage.MediaStorageManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThaneLocationSection(
    district: String,
    taluka: String,
    village: String,
    savedDistricts: List<String>,
    savedTalukas: List<String>,
    savedVillages: List<String>,
    onDistrictChange: (String) -> Unit,
    onTalukaChange: (String) -> Unit,
    onVillageChange: (String) -> Unit,
) {
    val isThane = ThaneLocationData.isThaneDistrict(district)
    val districtOptions = remember(savedDistricts) {
        (listOf(ThaneLocationData.DEFAULT_DISTRICT) + savedDistricts).distinct()
    }
    val talukaOptions = remember(district, savedTalukas) {
        if (ThaneLocationData.isThaneDistrict(district)) {
            (ThaneLocationData.thaneTalukas + savedTalukas).distinct()
        } else {
            savedTalukas.distinct()
        }
    }
    val villageOptions = remember(district, taluka, savedVillages) {
        val thaneVillages = ThaneLocationData.villagesFor(district, taluka)
        (thaneVillages + savedVillages).distinct()
    }

    var districtExpanded by remember { mutableStateOf(false) }
    var talukaExpanded by remember { mutableStateOf(false) }
    var villageExpanded by remember { mutableStateOf(false) }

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
                    text = "Location",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (isThane) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = "Thane District Directory",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // District Selector
            ExposedDropdownMenuBox(
                expanded = districtExpanded,
                onExpandedChange = { districtExpanded = !districtExpanded },
            ) {
                OutlinedTextField(
                    value = district,
                    onValueChange = {
                        onDistrictChange(it)
                        districtExpanded = true
                    },
                    label = { Text("District") },
                    leadingIcon = { Icon(Icons.Default.LocationCity, contentDescription = null) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = districtExpanded) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryEditable)
                        .testTag("input_district"),
                )
                val filteredDistricts = districtOptions.filter {
                    district.isBlank() || it.contains(district, ignoreCase = true)
                }
                if (filteredDistricts.isNotEmpty()) {
                    ExposedDropdownMenu(
                        expanded = districtExpanded,
                        onDismissRequest = { districtExpanded = false },
                    ) {
                        filteredDistricts.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    onDistrictChange(option)
                                    districtExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            // Taluka Cascading Dropdown
            ExposedDropdownMenuBox(
                expanded = talukaExpanded,
                onExpandedChange = { talukaExpanded = !talukaExpanded },
            ) {
                OutlinedTextField(
                    value = taluka,
                    onValueChange = {
                        onTalukaChange(it)
                        talukaExpanded = true
                    },
                    label = { Text(if (isThane) "Taluka (Select from Thane)" else "Taluka") },
                    placeholder = { Text("Tap to choose Taluka") },
                    leadingIcon = { Icon(Icons.Default.Map, contentDescription = null) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = talukaExpanded) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryEditable)
                        .testTag("input_taluka"),
                )
                if (talukaOptions.isNotEmpty()) {
                    ExposedDropdownMenu(
                        expanded = talukaExpanded,
                        onDismissRequest = { talukaExpanded = false },
                    ) {
                        talukaOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    if (!option.equals(taluka, ignoreCase = true)) {
                                        onTalukaChange(option)
                                        // Clear village if switching taluka so user picks from new taluka's villages
                                        val nextValid = ThaneLocationData.villagesFor(district, option)
                                        if (village.isNotBlank() && nextValid.none { it.equals(village, ignoreCase = true) }) {
                                            onVillageChange("")
                                        }
                                    }
                                    talukaExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            // Quick Taluka chips when Thane district is active
            if (isThane) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThaneLocationData.thaneTalukas.forEach { t ->
                        AssistChip(
                            onClick = {
                                if (!t.equals(taluka, ignoreCase = true)) {
                                    onTalukaChange(t)
                                    val nextValid = ThaneLocationData.villagesFor(district, t)
                                    if (village.isNotBlank() && nextValid.none { it.equals(village, ignoreCase = true) }) {
                                        onVillageChange("")
                                    }
                                }
                            },
                            label = { Text(t) },
                        )
                    }
                }
            }

            // Village Cascading Searchable Dropdown (filtered by chosen Taluka!)
            val filteredVillages = remember(villageOptions, village) {
                if (village.isBlank()) {
                    villageOptions
                } else {
                    val exactMatch = villageOptions.any { it.equals(village.trim(), ignoreCase = true) }
                    if (exactMatch) villageOptions else villageOptions.filter {
                        it.contains(village.trim(), ignoreCase = true)
                    }
                }
            }

            ExposedDropdownMenuBox(
                expanded = villageExpanded,
                onExpandedChange = { villageExpanded = !villageExpanded },
            ) {
                OutlinedTextField(
                    value = village,
                    onValueChange = {
                        onVillageChange(it)
                        villageExpanded = true
                    },
                    label = {
                        Text(
                            if (taluka.isNotBlank() && isThane) {
                                "Village in $taluka"
                            } else {
                                "Village"
                            }
                        )
                    },
                    placeholder = {
                        Text(
                            if (taluka.isBlank() && isThane) {
                                "Select a Taluka first, or type village"
                            } else {
                                "Tap to pick or type custom village"
                            }
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Place, contentDescription = null) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = villageExpanded) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryEditable)
                        .testTag("input_village"),
                )
                if (filteredVillages.isNotEmpty()) {
                    ExposedDropdownMenu(
                        expanded = villageExpanded,
                        onDismissRequest = { villageExpanded = false },
                    ) {
                        filteredVillages.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    onVillageChange(option)
                                    villageExpanded = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AttachmentSlotCard(
    title: String,
    subtitle: String,
    storedPath: String?,
    mediaStorage: MediaStorageManager,
    onPickImage: () -> Unit,
    onImportPdfOrFile: () -> Unit,
    onRemove: () -> Unit,
    testTagPrefix: String,
    onTakeCameraPhoto: (() -> Unit)? = null,
) {
    val resolvedFile = remember(storedPath) { mediaStorage.resolveSafeFile(storedPath) }
    val isPdf = remember(storedPath) { storedPath?.endsWith(".pdf", ignoreCase = true) == true }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
        )
        if (resolvedFile != null) {
            if (isPdf) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Default.PictureAsPdf,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "$title (PDF)",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = formatFileSize(resolvedFile.length()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    AsyncImage(
                        model = resolvedFile,
                        contentDescription = "$title preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onTakeCameraPhoto != null) {
                    OutlinedButton(
                        onClick = onTakeCameraPhoto,
                        modifier = Modifier.testTag("${testTagPrefix}_replace_camera"),
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Camera")
                    }
                }
                OutlinedButton(
                    onClick = onPickImage,
                    modifier = Modifier.testTag("${testTagPrefix}_replace_image"),
                ) {
                    Text("Change Photo")
                }
                OutlinedButton(
                    onClick = onImportPdfOrFile,
                    modifier = Modifier.testTag("${testTagPrefix}_replace_pdf"),
                ) {
                    Text("Import PDF")
                }
                TextButton(onClick = onRemove) {
                    Text("Remove")
                }
            }
        } else {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onTakeCameraPhoto != null) {
                    OutlinedButton(
                        onClick = onTakeCameraPhoto,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${testTagPrefix}_camera"),
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Camera", maxLines = 1)
                    }
                }
                OutlinedButton(
                    onClick = onPickImage,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${testTagPrefix}_pick_image"),
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Photo", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onImportPdfOrFile,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${testTagPrefix}_import_file"),
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("PDF / File", maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun TitledDocumentImportDialog(
    personUuid: String,
    importMedia: suspend (Uri, String, String) -> ImportedMediaResult,
    onDismiss: () -> Unit,
    onConfirm: (title: String, imported: ImportedMediaResult) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var importedFile by remember { mutableStateOf<ImportedMediaResult?>(null) }
    var titleError by remember { mutableStateOf<String?>(null) }
    var fileError by remember { mutableStateOf<String?>(null) }
    var pendingCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    val presetTitles = remember {
        listOf(
            "PAN Card",
            "Ration Card",
            "Voter ID",
            "7/12 Extract",
            "Income Certificate",
            "Caste Certificate",
            "Domicile Certificate",
            "Electricity Bill",
        )
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val capturedUri = pendingCameraUri
        pendingCameraUri = null
        if (success && capturedUri != null) {
            scope.launch {
                val res = importMedia(capturedUri, personUuid, "doc")
                importedFile = res
                fileError = null
                if (title.isBlank()) {
                    title = "Scanned Document"
                }
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let {
            scope.launch {
                val res = importMedia(it, personUuid, "doc")
                importedFile = res
                fileError = null
                if (title.isBlank()) {
                    title = res.displayName
                }
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            scope.launch {
                val res = importMedia(it, personUuid, "doc")
                importedFile = res
                fileError = null
                if (title.isBlank()) {
                    title = res.displayName
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Titled Document") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        titleError = null
                    },
                    label = { Text("Document Title *") },
                    placeholder = { Text("e.g. Ration Card, PAN Card, 7/12...") },
                    isError = titleError != null,
                    supportingText = titleError?.let { err -> { Text(err) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_doc_title_input"),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presetTitles.forEach { preset ->
                        AssistChip(
                            onClick = {
                                title = preset
                                titleError = null
                            },
                            label = { Text(preset) },
                        )
                    }
                }

                Text(
                    text = "Attach File (Camera, Photo, or PDF)",
                    style = MaterialTheme.typography.labelLarge,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (!CameraCaptureHelper.hasCameraApp(context)) {
                                Toast.makeText(context, "No camera app available on this device", Toast.LENGTH_SHORT).show()
                                return@OutlinedButton
                            }
                            val uri = CameraCaptureHelper.createTempCaptureUri(context, "doc")
                            pendingCameraUri = uri
                            runCatching { cameraLauncher.launch(uri) }.onFailure {
                                pendingCameraUri = null
                                Toast.makeText(context, "Unable to open camera", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dialog_camera_btn"),
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Camera", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dialog_pick_image_btn"),
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Image", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            filePicker.launch(arrayOf("application/pdf", "image/*"))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dialog_pick_pdf_btn"),
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("PDF", maxLines = 1)
                    }
                }

                val attached = importedFile
                if (attached != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "${attached.displayName} (${formatFileSize(attached.sizeBytes)})",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                if (fileError != null) {
                    Text(
                        text = fileError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedTitle = title.trim()
                    val file = importedFile
                    if (trimmedTitle.isEmpty()) {
                        titleError = "Please enter a title for this document"
                        return@Button
                    }
                    if (file == null) {
                        fileError = "Please select an image or PDF file"
                        return@Button
                    }
                    onConfirm(trimmedTitle, file)
                },
                modifier = Modifier.testTag("dialog_save_titled_doc_btn"),
            ) {
                Text("Store Document")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
