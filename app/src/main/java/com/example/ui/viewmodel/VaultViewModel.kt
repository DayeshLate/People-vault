package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import com.example.data.local.PersonDocumentEntity
import com.example.data.local.PersonWithDocuments
import com.example.data.preferences.AppLanguage
import com.example.data.preferences.AppPreferences
import com.example.data.preferences.ThemeMode
import com.example.data.repository.PendingDocDraft
import com.example.data.repository.PersonRepository
import com.example.data.storage.MediaStorageManager
import com.example.domain.export.PdfExportEngine
import com.example.domain.export.PersonSelectionConfig
import com.example.domain.export.RecordsPrintDocumentAdapter
import com.example.domain.export.BackupArchivePreview
import com.example.domain.export.ZipBackupEngine
import com.example.domain.update.AppUpdateChecker
import com.example.domain.update.AppUpdateStatus
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import com.example.domain.scraper.MahabhulekhWebScraper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class VaultViewModel(application: Application) : AndroidViewModel(application) {

    val mediaStorage = MediaStorageManager(application)
    private val appPreferences = AppPreferences(application)
    private val dao = AppDatabase.getInstance(application).personDao()
    val repository = PersonRepository(dao, mediaStorage)
    val pdfEngine = PdfExportEngine(application, mediaStorage)
    val zipBackupEngine = ZipBackupEngine(application, mediaStorage, pdfEngine)

    val themeMode: StateFlow<ThemeMode> = appPreferences.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.SYSTEM)

    val appLanguage: StateFlow<AppLanguage> = appPreferences.appLanguage
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            if (java.util.Locale.getDefault().language == "mr") AppLanguage.MARATHI else AppLanguage.ENGLISH,
        )

    val githubRepo: StateFlow<String> = appPreferences.githubRepo
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    private val _updateStatus = MutableStateFlow<AppUpdateStatus>(AppUpdateStatus.Idle)
    val updateStatus: StateFlow<AppUpdateStatus> = _updateStatus.asStateFlow()

    val allRecords: StateFlow<List<PersonWithDocuments>> = repository.allPersonsWithDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val distinctDistricts: StateFlow<List<String>> = repository.distinctDistricts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val distinctTalukas: StateFlow<List<String>> = repository.distinctTalukas
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val distinctVillages: StateFlow<List<String>> = repository.distinctVillages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedDistrict = MutableStateFlow<String?>(null)
    val selectedDistrict: StateFlow<String?> = _selectedDistrict.asStateFlow()

    private val _selectedTaluka = MutableStateFlow<String?>(null)
    val selectedTaluka: StateFlow<String?> = _selectedTaluka.asStateFlow()

    val filteredRecords: StateFlow<List<PersonWithDocuments>> = combine(
        allRecords,
        _searchQuery,
        _selectedDistrict,
        _selectedTaluka,
    ) { records, query, district, taluka ->
        val q = query.trim().lowercase()
        records.filter { item ->
            val p = item.person
            val matchesDistrict = district == null || p.district.equals(district, ignoreCase = true)
            val matchesTaluka = taluka == null || p.taluka.equals(taluka, ignoreCase = true)
            val matchesQuery = q.isBlank() ||
                p.name.lowercase().contains(q) ||
                p.phoneNumber.lowercase().contains(q) ||
                p.district.lowercase().contains(q) ||
                p.taluka.lowercase().contains(q) ||
                p.village.lowercase().contains(q) ||
                p.bankAccountNumber.lowercase().contains(q) ||
                p.aadhaarNumber.lowercase().contains(q) ||
                item.documents.any { it.title.lowercase().contains(q) }
            matchesDistrict && matchesTaluka && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Multi-select on Records list
    private val _listSelectionMode = MutableStateFlow(false)
    val listSelectionMode: StateFlow<Boolean> = _listSelectionMode.asStateFlow()

    private val _selectedListIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedListIds: StateFlow<Set<Long>> = _selectedListIds.asStateFlow()

    // Hierarchical selection for Print & Batch ZIP Export screen
    private val _hierarchicalSelections = MutableStateFlow<Map<Long, PersonSelectionConfig>>(emptyMap())
    val hierarchicalSelections: StateFlow<Map<Long, PersonSelectionConfig>> = _hierarchicalSelections.asStateFlow()

    private val _expandedPersonIds = MutableStateFlow<Set<Long>>(emptySet())
    val expandedPersonIds: StateFlow<Set<Long>> = _expandedPersonIds.asStateFlow()

    private val _batchSearchQuery = MutableStateFlow("")
    val batchSearchQuery: StateFlow<String> = _batchSearchQuery.asStateFlow()

    private val _totalMediaBytes = MutableStateFlow(0L)
    val totalMediaBytes: StateFlow<Long> = _totalMediaBytes.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            allRecords.collect { records ->
                _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
                // Clean up stale IDs in hierarchical selections while preserving existing choices
                val validIds = records.associateBy { it.person.id }
                _hierarchicalSelections.update { current ->
                    current.filterKeys { it in validIds }.mapValues { (id, cfg) ->
                        val rec = validIds[id]!!
                        val validDocIds = rec.documents.map { it.id }.toSet()
                        cfg.copy(selectedDocumentIds = cfg.selectedDocumentIds.intersect(validDocIds))
                    }
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            appPreferences.setThemeMode(mode)
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch {
            appPreferences.setAppLanguage(language)
        }
    }

    fun setGithubRepo(repoSlug: String) {
        viewModelScope.launch {
            appPreferences.setGithubRepo(repoSlug)
        }
    }

    fun checkForAppUpdate(repoSlugInput: String) {
        viewModelScope.launch {
            val normalized = AppPreferences.normalizeRepoSlug(repoSlugInput)
            if (normalized.isEmpty()) {
                _updateStatus.value = AppUpdateStatus.Error(
                    "Enter a valid GitHub repository like username/RecordVault."
                )
                return@launch
            }
            appPreferences.setGithubRepo(normalized)
            _updateStatus.value = AppUpdateStatus.Checking
            val result = AppUpdateChecker.checkLatestRelease(normalized)
            _updateStatus.value = result
        }
    }

    fun selectDistrictFilter(district: String?) {
        _selectedDistrict.value = if (_selectedDistrict.value == district) null else district
    }

    fun selectTalukaFilter(taluka: String?) {
        _selectedTaluka.value = if (_selectedTaluka.value == taluka) null else taluka
    }

    fun updateBatchSearchQuery(query: String) {
        _batchSearchQuery.value = query
    }

    fun toggleListSelectionMode(enabled: Boolean? = null) {
        val next = enabled ?: !_listSelectionMode.value
        _listSelectionMode.value = next
        if (!next) {
            _selectedListIds.value = emptySet()
        }
    }

    fun toggleListRecordSelection(personId: Long) {
        _selectedListIds.update { current ->
            if (personId in current) current - personId else current + personId
        }
    }

    fun selectAllVisibleInList() {
        _listSelectionMode.value = true
        _selectedListIds.value = filteredRecords.value.map { it.person.id }.toSet()
    }

    fun preselectInBatchCenter(personIds: Set<Long>) {
        val map = mutableMapOf<Long, PersonSelectionConfig>()
        allRecords.value.filter { it.person.id in personIds }.forEach { record ->
            map[record.person.id] = PersonSelectionConfig.selectAllFor(record)
        }
        _hierarchicalSelections.value = map
        _expandedPersonIds.value = personIds.take(3).toSet()
    }

    fun togglePersonExpanded(personId: Long) {
        _expandedPersonIds.update { current ->
            if (personId in current) current - personId else current + personId
        }
    }

    fun togglePersonAllInHierarchy(record: PersonWithDocuments) {
        val id = record.person.id
        _hierarchicalSelections.update { current ->
            val existing = current[id]
            val isAnySelected = existing?.hasAnySelected(record) == true
            if (isAnySelected) {
                current - id
            } else {
                current + (id to PersonSelectionConfig.selectAllFor(record))
            }
        }
    }

    fun togglePersonDetailsInHierarchy(record: PersonWithDocuments) {
        updatePersonConfig(record) { cfg ->
            cfg.copy(includeDetails = !cfg.includeDetails)
        }
    }

    fun togglePersonPhotoInHierarchy(record: PersonWithDocuments) {
        updatePersonConfig(record) { cfg ->
            cfg.copy(includePhoto = !cfg.includePhoto)
        }
    }

    fun togglePersonPassbookInHierarchy(record: PersonWithDocuments) {
        updatePersonConfig(record) { cfg ->
            cfg.copy(includePassbook = !cfg.includePassbook)
        }
    }

    fun togglePersonAadhaarInHierarchy(record: PersonWithDocuments) {
        updatePersonConfig(record) { cfg ->
            cfg.copy(includeAadhaar = !cfg.includeAadhaar)
        }
    }

    fun toggleDocumentInHierarchy(record: PersonWithDocuments, docId: Long) {
        updatePersonConfig(record) { cfg ->
            val nextDocs = if (docId in cfg.selectedDocumentIds) {
                cfg.selectedDocumentIds - docId
            } else {
                cfg.selectedDocumentIds + docId
            }
            cfg.copy(selectedDocumentIds = nextDocs)
        }
    }

    private fun updatePersonConfig(
        record: PersonWithDocuments,
        transform: (PersonSelectionConfig) -> PersonSelectionConfig,
    ) {
        val id = record.person.id
        _hierarchicalSelections.update { current ->
            val base = current[id] ?: PersonSelectionConfig.selectNone()
            val updated = transform(base)
            if (updated.hasAnySelected(record)) {
                current + (id to updated)
            } else {
                current - id
            }
        }
    }

    fun selectAllInHierarchy() {
        val next = allRecords.value.associate { it.person.id to PersonSelectionConfig.selectAllFor(it) }
        _hierarchicalSelections.value = next
    }

    fun clearAllInHierarchy() {
        _hierarchicalSelections.value = emptyMap()
    }

    fun observePerson(personId: Long) = repository.observePerson(personId)

    suspend fun getPersonOnce(personId: Long): PersonWithDocuments? = repository.getPersonOnce(personId)

    suspend fun importMediaForDraft(
        uri: Uri,
        personUuid: String,
        rolePrefix: String,
    ) = repository.importMediaForDraft(uri, personUuid, rolePrefix)

    fun savePerson(
        existingId: Long?,
        existingUuid: String?,
        name: String,
        phoneNumber: String,
        district: String,
        taluka: String,
        village: String,
        bankAccountNumber: String,
        aadhaarNumber: String,
        photoPath: String?,
        passbookPath: String?,
        aadhaarPath: String?,
        pendingDocuments: List<PendingDocDraft>,
        removedDocIds: Set<Long>,
        removedMediaPaths: Set<String>,
        onSaved: (Long) -> Unit,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val id = repository.savePersonWithDocuments(
                    existingId = existingId,
                    existingUuid = existingUuid,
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
                    pendingDocuments = pendingDocuments,
                    removedDocIds = removedDocIds,
                    removedMediaPaths = removedMediaPaths,
                )
                _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
                _snackbarEvents.tryEmit("Record saved")
                onSaved(id)
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Failed to save: ${e.message ?: "Unknown error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun addDocumentToExistingPerson(
        personId: Long,
        personUuid: String,
        uri: Uri,
        customTitle: String? = null,
        docCategory: String = PersonDocumentEntity.CATEGORY_GENERAL,
        referenceNumber: String = "",
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.addDocumentToPerson(
                    personId = personId,
                    personUuid = personUuid,
                    uri = uri,
                    customTitle = customTitle,
                    docCategory = docCategory,
                    referenceNumber = referenceNumber,
                )
                _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
                _snackbarEvents.tryEmit("Document added")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Failed to import document: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun addBatchLandRecordDocuments(
        record: PersonWithDocuments,
        category: String,
        referenceNumber: String,
        customTitle: String,
        uris: List<Uri>,
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val p = record.person
                val locationTag = p.village.ifBlank { p.taluka }.ifBlank { p.district }
                val ref = referenceNumber.trim()
                uris.forEachIndexed { idx, uri ->
                    val resolvedTitle = when {
                        customTitle.isNotBlank() && uris.size == 1 -> customTitle.trim()
                        customTitle.isNotBlank() -> "${customTitle.trim()} (${idx + 1})"
                        else -> buildString {
                            append(category)
                            if (locationTag.isNotBlank()) append(" — $locationTag")
                            if (ref.isNotBlank()) append(" ($ref)")
                            if (uris.size > 1) append(" #${idx + 1}")
                        }
                    }
                    repository.addDocumentToPerson(
                        personId = p.id,
                        personUuid = p.uuid,
                        uri = uri,
                        customTitle = resolvedTitle,
                        docCategory = category,
                        referenceNumber = ref,
                    )
                }
                _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
                _snackbarEvents.tryEmit("Added ${uris.size} $category document${if (uris.size > 1) "s" else ""}")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Failed to add $category: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun importMatchingLandRecordsFromFolder(
        record: PersonWithDocuments,
        treeUri: Uri,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val p = record.person
                val nameTokens = p.name.trim()
                    .lowercase()
                    .split(Regex("\\s+"))
                    .filter { it.length >= 3 }

                val importedCount = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
                    val projection = arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    )

                    val matchedFiles = mutableListOf<Triple<Uri, String, String>>()
                    resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        while (cursor.moveToNext()) {
                            val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                            val displayName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                            val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                            val isSupportedFile = mime.equals("application/pdf", ignoreCase = true) ||
                                mime.startsWith("image/", ignoreCase = true) ||
                                displayName.endsWith(".pdf", ignoreCase = true) ||
                                displayName.endsWith(".jpg", ignoreCase = true) ||
                                displayName.endsWith(".jpeg", ignoreCase = true) ||
                                displayName.endsWith(".png", ignoreCase = true)
                            if (!isSupportedFile) continue

                            val lowerName = displayName.lowercase()
                            val matchesPerson = nameTokens.isEmpty() || nameTokens.any { token ->
                                lowerName.contains(token)
                            }
                            if (!matchesPerson) continue

                            val category = when {
                                lowerName.contains("8a") || lowerName.contains("8-a") || lowerName.contains("khate") ->
                                    PersonDocumentEntity.CATEGORY_8_A
                                lowerName.contains("7_12") || lowerName.contains("7-12") ||
                                    lowerName.contains("712") || lowerName.contains("satbara") ->
                                    PersonDocumentEntity.CATEGORY_7_12
                                else -> null
                            } ?: continue

                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            matchedFiles.add(Triple(docUri, displayName, category))
                        }
                    }

                    matchedFiles.forEach { (docUri, displayName, category) ->
                        val cleanTitle = displayName.substringBeforeLast('.').ifBlank { "$category — ${p.name}" }
                        repository.addDocumentToPerson(
                            personId = p.id,
                            personUuid = p.uuid,
                            uri = docUri,
                            customTitle = cleanTitle,
                            docCategory = category,
                        )
                    }
                    matchedFiles.size
                }

                _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
                if (importedCount > 0) {
                    _snackbarEvents.tryEmit("Imported $importedCount matching 7/12 & 8A file${if (importedCount > 1) "s" else ""}")
                } else {
                    _snackbarEvents.tryEmit("No files matching ${p.name} with 7/12 or 8A found in folder")
                }
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Folder scan failed: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun deleteDocument(doc: PersonDocumentEntity) {
        viewModelScope.launch {
            repository.deleteDocument(doc)
            _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
            _snackbarEvents.tryEmit("Document removed")
        }
    }

    fun updateDocumentTitle(docId: Long, newTitle: String) {
        viewModelScope.launch {
            repository.updateDocumentTitle(docId, newTitle)
            _snackbarEvents.tryEmit("Document title updated")
        }
    }

    fun deletePerson(record: PersonWithDocuments, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deletePerson(record)
            _selectedListIds.update { it - record.person.id }
            _hierarchicalSelections.update { it - record.person.id }
            _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
            _snackbarEvents.tryEmit("Deleted ${record.person.name}")
            onDeleted()
        }
    }

    fun exportStoredFileToUri(relativePath: String, destinationUri: Uri, label: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val ok = mediaStorage.exportFileToUri(relativePath, destinationUri)
                _snackbarEvents.tryEmit(if (ok) "Exported $label" else "Export failed")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Export error: ${e.message ?: "Unknown"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportPersonDossierPdf(record: PersonWithDocuments, destinationUri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val selections = mapOf(record.person.id to PersonSelectionConfig.selectAllFor(record))
                val ok = pdfEngine.exportSelectionToUri(listOf(record), selections, destinationUri)
                _snackbarEvents.tryEmit(if (ok) "Exported PDF for ${record.person.name}" else "Failed to write PDF")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("PDF export error: ${e.message ?: "Unknown"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportAllRecordsPdf(destinationUri: Uri) {
        viewModelScope.launch {
            val records = allRecords.value
            if (records.isEmpty()) {
                _snackbarEvents.tryEmit("No records to export")
                return@launch
            }
            _isBusy.value = true
            try {
                val selections = records.associate { it.person.id to PersonSelectionConfig.selectAllFor(it) }
                val ok = pdfEngine.exportSelectionToUri(records, selections, destinationUri)
                _snackbarEvents.tryEmit(if (ok) "Exported Master PDF (${records.size} records)" else "Failed to write PDF")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("PDF export error: ${e.message ?: "Unknown"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportTextOnlyPeoplePdf(
        selectedPersonIds: Set<Long>,
        includeLandRefs: Boolean,
        destinationUri: Uri,
    ) {
        viewModelScope.launch {
            val chosen = allRecords.value.filter { it.person.id in selectedPersonIds }
            if (chosen.isEmpty()) {
                _snackbarEvents.tryEmit("Select at least one person")
                return@launch
            }
            _isBusy.value = true
            try {
                val ok = pdfEngine.exportTextOnlyDirectoryToUri(chosen, includeLandRefs, destinationUri)
                _snackbarEvents.tryEmit(
                    if (ok) "Exported text-only PDF (${chosen.size} persons)" else "Failed to write PDF"
                )
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("PDF export error: ${e.message ?: "Unknown"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun shareTextOnlyPeoplePdf(
        context: Context,
        selectedPersonIds: Set<Long>,
        includeLandRefs: Boolean,
    ) {
        viewModelScope.launch {
            val chosen = allRecords.value.filter { it.person.id in selectedPersonIds }
            if (chosen.isEmpty()) {
                _snackbarEvents.tryEmit("Select at least one person")
                return@launch
            }
            _isBusy.value = true
            try {
                val outFile = File(
                    context.cacheDir,
                    "RecordVault_People_TextOnly_${UUID.randomUUID().toString().take(6)}.pdf"
                )
                pdfEngine.exportTextOnlyDirectoryToFile(chosen, includeLandRefs, outFile)
                withContext(Dispatchers.Main) {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        outFile,
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "RecordVault People Directory (${chosen.size} persons)")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share People Summary PDF"))
                }
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Unable to share PDF: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportSelectedHierarchyAsZip(destinationUri: Uri) {
        viewModelScope.launch {
            val records = allRecords.value
            val selections = _hierarchicalSelections.value
            if (selections.isEmpty()) {
                _snackbarEvents.tryEmit("Select at least one item to export")
                return@launch
            }
            _isBusy.value = true
            try {
                val fileCount = zipBackupEngine.exportSelectionAsZip(records, selections, destinationUri)
                _snackbarEvents.tryEmit("Exported ZIP archive ($fileCount files)")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("ZIP export failed: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportListSelectionAsZip(destinationUri: Uri) {
        viewModelScope.launch {
            val ids = _selectedListIds.value
            val chosen = allRecords.value.filter { it.person.id in ids }
            if (chosen.isEmpty()) {
                _snackbarEvents.tryEmit("Select at least one record")
                return@launch
            }
            _isBusy.value = true
            try {
                val selections = chosen.associate { it.person.id to PersonSelectionConfig.selectAllFor(it) }
                val fileCount = zipBackupEngine.exportSelectionAsZip(chosen, selections, destinationUri)
                _snackbarEvents.tryEmit("Exported ZIP archive ($fileCount files)")
                toggleListSelectionMode(false)
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("ZIP export failed: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun createLocalBackupZip(destinationUri: Uri) {
        viewModelScope.launch {
            val records = allRecords.value
            if (records.isEmpty()) {
                _snackbarEvents.tryEmit("No records to back up")
                return@launch
            }
            _isBusy.value = true
            try {
                val count = zipBackupEngine.createFullBackupZip(records, destinationUri)
                _snackbarEvents.tryEmit("Local backup saved ($count records)")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Backup failed: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun shareLocalBackupZip(context: Context) {
        viewModelScope.launch {
            val records = allRecords.value
            if (records.isEmpty()) {
                _snackbarEvents.tryEmit("No records to back up")
                return@launch
            }
            _isBusy.value = true
            try {
                val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.getDefault())
                    .format(java.util.Date())
                val outFile = File(context.cacheDir, "RecordVault_Backup_$stamp.zip")
                zipBackupEngine.createFullBackupZipToFile(records, outFile)
                withContext(Dispatchers.Main) {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        outFile,
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "RecordVault Full Backup ($stamp)")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Send Backup Archive (.zip)"))
                }
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Unable to share backup: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    suspend fun inspectBackupArchive(sourceUri: Uri): Result<BackupArchivePreview> {
        _isBusy.value = true
        return try {
            Result.success(zipBackupEngine.inspectBackupZip(sourceUri))
        } catch (e: Exception) {
            val msg = e.message ?: "Invalid backup archive"
            _snackbarEvents.tryEmit(msg)
            Result.failure(e)
        } finally {
            _isBusy.value = false
        }
    }

    fun restoreLocalBackupZip(sourceUri: Uri, replaceExisting: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val parsed = zipBackupEngine.readBackupZip(
                    sourceUri = sourceUri,
                    clearMediaBeforeRestore = replaceExisting,
                )
                if (replaceExisting) {
                    repository.replaceAllFromBackup(parsed)
                } else {
                    repository.mergeFromBackup(parsed)
                }
                _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
                _snackbarEvents.tryEmit("Restored ${parsed.size} records from backup")
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Restore failed: ${e.message ?: "Invalid backup archive"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun printSinglePerson(context: Context, record: PersonWithDocuments) {
        val selections = mapOf(record.person.id to PersonSelectionConfig.selectAllFor(record))
        launchPrintJob(
            context = context,
            jobName = "RecordVault_${MediaStorageManager.sanitizeSegment(record.person.name)}",
            records = listOf(record),
            selections = selections,
        )
    }

    fun printSelectedFromList(context: Context) {
        val ids = _selectedListIds.value
        val chosen = allRecords.value.filter { it.person.id in ids }
        if (chosen.isEmpty()) {
            _snackbarEvents.tryEmit("Select at least one record to print")
            return
        }
        val selections = chosen.associate { it.person.id to PersonSelectionConfig.selectAllFor(it) }
        launchPrintJob(
            context = context,
            jobName = "RecordVault_Selected_${chosen.size}",
            records = chosen,
            selections = selections,
        )
    }

    fun printSelectedHierarchy(context: Context) {
        val selections = _hierarchicalSelections.value
        val records = allRecords.value
        if (selections.isEmpty()) {
            _snackbarEvents.tryEmit("Select at least one item in the hierarchy to print")
            return
        }
        launchPrintJob(
            context = context,
            jobName = "RecordVault_BatchPrint",
            records = records,
            selections = selections,
        )
    }

    fun printAllRecords(context: Context) {
        val records = allRecords.value
        if (records.isEmpty()) {
            _snackbarEvents.tryEmit("No records to print")
            return
        }
        val selections = records.associate { it.person.id to PersonSelectionConfig.selectAllFor(it) }
        launchPrintJob(
            context = context,
            jobName = "RecordVault_All_${records.size}",
            records = records,
            selections = selections,
        )
    }

    private fun launchPrintJob(
        context: Context,
        jobName: String,
        records: List<PersonWithDocuments>,
        selections: Map<Long, PersonSelectionConfig>,
    ) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (printManager == null) {
            _snackbarEvents.tryEmit("Print service unavailable on this device")
            return
        }
        val adapter = RecordsPrintDocumentAdapter(
            context = context,
            pdfExportEngine = pdfEngine,
            jobName = jobName,
            records = records,
            selections = selections,
        )
        printManager.print(
            jobName,
            adapter,
            PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .build()
        )
    }

    fun shareStoredFile(context: Context, relativePath: String, mimeType: String, title: String) {
        val file = mediaStorage.resolveSafeFile(relativePath)
        if (file == null) {
            _snackbarEvents.tryEmit("File not found")
            return
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share $title"))
    }

    fun sharePersonPdf(context: Context, record: PersonWithDocuments) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val safeName = MediaStorageManager.sanitizeSegment(record.person.name)
                val outFile = File(context.cacheDir, "${safeName}_dossier_${UUID.randomUUID().toString().take(6)}.pdf")
                val selections = mapOf(record.person.id to PersonSelectionConfig.selectAllFor(record))
                pdfEngine.exportSelectionToFile(listOf(record), selections, outFile)
                withContext(Dispatchers.Main) {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        outFile,
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "${record.person.name} Dossier")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share ${record.person.name} PDF"))
                }
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Unable to share PDF: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun saveScrapedWebExtractBitmapAsPdf(
        record: PersonWithDocuments,
        bitmap: Bitmap,
        category: String,
        referenceNumber: String,
        sourcePortalName: String,
        preferLandscape: Boolean = false,
        onSaved: (PersonDocumentEntity) -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
                    _snackbarEvents.tryEmit("Captured image was empty")
                    return@launch
                }
                val p = record.person
                val safeCategory = if (category == PersonDocumentEntity.CATEGORY_8_A) {
                    PersonDocumentEntity.CATEGORY_8_A
                } else {
                    PersonDocumentEntity.CATEGORY_7_12
                }
                val prefix = if (safeCategory == PersonDocumentEntity.CATEGORY_8_A) "khate_8a" else "satbara_7_12"
                val safeDir = MediaStorageManager.sanitizeSegment(p.uuid)
                val relPath = "persons/$safeDir/${prefix}_web_${UUID.randomUUID().toString().take(8)}.pdf"
                val targetFile = mediaStorage.allocateSafeTargetFile(relPath)
                    ?: throw IllegalStateException("Unable to allocate storage file")

                val ref = referenceNumber.trim()
                val locationTag = p.village.ifBlank { p.taluka }.ifBlank { p.district }
                val docTitle = buildString {
                    append(safeCategory)
                    if (locationTag.isNotBlank()) append(" — $locationTag")
                    if (ref.isNotBlank()) append(" ($ref)")
                    append(" [$sourcePortalName]")
                }

                withContext(Dispatchers.IO) {
                    val pdfDoc = PdfDocument()
                    try {
                        val useLandscape = preferLandscape || bitmap.width > bitmap.height
                        val pageW = if (useLandscape) PdfExportEngine.PAGE_HEIGHT else PdfExportEngine.PAGE_WIDTH
                        val pageH = if (useLandscape) PdfExportEngine.PAGE_WIDTH else PdfExportEngine.PAGE_HEIGHT
                        val margin = 18f
                        val drawW = pageW - (margin * 2)
                        val drawH = pageH - (margin * 2)

                        val scale = drawW / bitmap.width.toFloat().coerceAtLeast(1f)
                        val sliceHeightPx = (drawH / scale).toInt().coerceAtLeast(100)

                        var offsetY = 0
                        var pageNum = 1
                        while (offsetY < bitmap.height && pageNum <= 16) {
                            val currentSliceH = (bitmap.height - offsetY).coerceAtMost(sliceHeightPx)
                            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum++).create()
                            val page = pdfDoc.startPage(pageInfo)
                            page.canvas.drawColor(Color.WHITE)

                            val srcRect = Rect(0, offsetY, bitmap.width, offsetY + currentSliceH)
                            val destHeightPts = currentSliceH * scale
                            val dstRect = RectF(margin, margin, margin + drawW, margin + destHeightPts)
                            page.canvas.drawBitmap(bitmap, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))

                            pdfDoc.finishPage(page)
                            offsetY += currentSliceH
                        }

                        FileOutputStream(targetFile).use { out ->
                            pdfDoc.writeTo(out)
                        }
                    } finally {
                        pdfDoc.close()
                        if (!bitmap.isRecycled) {
                            bitmap.recycle()
                        }
                    }
                }

                val entity = PersonDocumentEntity(
                    personId = p.id,
                    title = docTitle,
                    filePath = relPath,
                    mimeType = "application/pdf",
                    fileSizeBytes = targetFile.length(),
                    docCategory = safeCategory,
                    referenceNumber = ref,
                )
                val id = repository.insertDirectDocument(entity)
                val saved = entity.copy(id = id)
                _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
                _snackbarEvents.tryEmit("Saved scraped $safeCategory extract to ${p.name}")
                onSaved(saved)
            } catch (e: Exception) {
                if (!bitmap.isRecycled) bitmap.recycle()
                _snackbarEvents.tryEmit("Failed to save scraped extract: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun saveCapturedPortalBlob(
        record: PersonWithDocuments,
        base64Data: String,
        mimeType: String,
        suggestedFileName: String,
        category: String,
        referenceNumber: String,
        onSaved: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val bytes = withContext(Dispatchers.Default) {
                    Base64.decode(base64Data, Base64.DEFAULT)
                }
                if (bytes.isEmpty() || bytes.size > 15 * 1024 * 1024) {
                    _snackbarEvents.tryEmit("Captured file is empty or too large")
                    return@launch
                }
                savePortalBytesToPerson(
                    record = record,
                    bytes = bytes,
                    mimeType = mimeType,
                    suggestedFileName = suggestedFileName,
                    category = category,
                    referenceNumber = referenceNumber,
                )
                onSaved()
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Could not save portal file: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun downloadPortalUrlToPersonDocuments(
        record: PersonWithDocuments,
        urlString: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeTypeHint: String?,
        category: String,
        referenceNumber: String,
    ) {
        val parsedUri = runCatching { Uri.parse(urlString) }.getOrNull()
        if (!MahabhulekhWebScraper.isAllowedPortalUri(parsedUri)) {
            _snackbarEvents.tryEmit("Blocked download from unverified external host")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val (bytes, resolvedMime, fileName) = withContext(Dispatchers.IO) {
                    var currentUrl = urlString
                    var redirects = 0
                    var connection: HttpURLConnection? = null
                    try {
                        while (redirects < 4) {
                            val uri = Uri.parse(currentUrl)
                            if (!MahabhulekhWebScraper.isAllowedPortalUri(uri)) {
                                throw SecurityException("Redirected to non-allowlisted host")
                            }
                            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                                instanceFollowRedirects = false
                                connectTimeout = 15_000
                                readTimeout = 20_000
                                val cookie = CookieManager.getInstance().getCookie(currentUrl)
                                if (!cookie.isNullOrBlank()) {
                                    setRequestProperty("Cookie", cookie)
                                }
                                if (!userAgent.isNullOrBlank()) {
                                    setRequestProperty("User-Agent", userAgent)
                                }
                            }
                            connection = conn
                            val code = conn.responseCode
                            if (code in 300..399) {
                                val loc = conn.getHeaderField("Location")
                                conn.disconnect()
                                if (loc.isNullOrBlank()) break
                                currentUrl = URL(URL(currentUrl), loc).toString()
                                redirects++
                                continue
                            }
                            break
                        }

                        val activeConn = connection ?: throw IllegalStateException("No connection")
                        if (activeConn.responseCode !in 200..299) {
                            throw IllegalStateException("Portal returned HTTP ${activeConn.responseCode}")
                        }
                        val headerMime = activeConn.contentType
                            ?.substringBefore(';')
                            ?.trim()
                            ?.lowercase()
                            ?: mimeTypeHint?.lowercase()
                            ?: "application/pdf"

                        val maxBytes = 20 * 1024 * 1024
                        val out = ByteArrayOutputStream()
                        activeConn.inputStream.use { input ->
                            val buf = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                total += read
                                if (total > maxBytes) throw IllegalStateException("File exceeds 20 MB limit")
                                out.write(buf, 0, read)
                            }
                        }
                        val guessedName = android.webkit.URLUtil.guessFileName(currentUrl, contentDisposition, headerMime)
                        Triple(out.toByteArray(), headerMime, guessedName)
                    } finally {
                        connection?.disconnect()
                    }
                }

                if (bytes.isEmpty()) {
                    _snackbarEvents.tryEmit("Downloaded file was empty")
                    return@launch
                }
                val finalMime = if (resolvedMime == "application/pdf" || resolvedMime.startsWith("image/")) {
                    resolvedMime
                } else if (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()) {
                    "application/pdf"
                } else {
                    _snackbarEvents.tryEmit("Portal returned HTML instead of PDF — tap Scrape & Save instead")
                    return@launch
                }

                savePortalBytesToPerson(
                    record = record,
                    bytes = bytes,
                    mimeType = finalMime,
                    suggestedFileName = fileName,
                    category = category,
                    referenceNumber = referenceNumber,
                )
            } catch (e: Exception) {
                _snackbarEvents.tryEmit("Portal download failed: ${e.message ?: "Error"}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    private suspend fun savePortalBytesToPerson(
        record: PersonWithDocuments,
        bytes: ByteArray,
        mimeType: String,
        suggestedFileName: String,
        category: String,
        referenceNumber: String,
    ) {
        val p = record.person
        val safeCategory = if (category == PersonDocumentEntity.CATEGORY_8_A ||
            suggestedFileName.contains("8a", ignoreCase = true)
        ) {
            PersonDocumentEntity.CATEGORY_8_A
        } else {
            PersonDocumentEntity.CATEGORY_7_12
        }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?: if (mimeType.contains("pdf")) "pdf" else "jpg"
        val prefix = if (safeCategory == PersonDocumentEntity.CATEGORY_8_A) "khate_8a" else "satbara_7_12"
        val safeDir = MediaStorageManager.sanitizeSegment(p.uuid)
        val relPath = "persons/$safeDir/${prefix}_${UUID.randomUUID().toString().take(8)}.$ext"
        val targetFile = mediaStorage.allocateSafeTargetFile(relPath)
            ?: throw IllegalStateException("Unable to allocate storage path")

        withContext(Dispatchers.IO) {
            targetFile.writeBytes(bytes)
        }

        val ref = referenceNumber.trim()
        val locationTag = p.village.ifBlank { p.taluka }.ifBlank { p.district }
        val cleanBase = suggestedFileName.substringBeforeLast('.').take(40).ifBlank { safeCategory }
        val title = buildString {
            append(safeCategory)
            if (locationTag.isNotBlank()) append(" — $locationTag")
            if (ref.isNotBlank()) append(" ($ref)")
            else if (!cleanBase.equals(safeCategory, ignoreCase = true)) append(" ($cleanBase)")
        }

        val doc = PersonDocumentEntity(
            personId = p.id,
            title = title,
            filePath = relPath,
            mimeType = mimeType,
            fileSizeBytes = targetFile.length(),
            docCategory = safeCategory,
            referenceNumber = ref,
        )
        repository.insertDirectDocument(doc)
        _totalMediaBytes.value = mediaStorage.calculateTotalMediaBytes()
        _snackbarEvents.tryEmit("Downloaded $safeCategory directly into ${p.name}'s documents")
    }
}
