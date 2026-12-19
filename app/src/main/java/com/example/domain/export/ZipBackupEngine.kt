package com.example.domain.export

import android.content.Context
import android.net.Uri
import com.example.data.local.PersonDocumentEntity
import com.example.data.local.PersonEntity
import com.example.data.local.PersonWithDocuments
import com.example.data.storage.MediaStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupManifest(
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val persons: List<BackupPerson> = emptyList(),
)

@Serializable
data class BackupPerson(
    val uuid: String,
    val name: String,
    val phoneNumber: String,
    val district: String,
    val taluka: String,
    val village: String,
    val bankAccountNumber: String,
    val aadhaarNumber: String = "",
    val photoPath: String? = null,
    val passbookPath: String? = null,
    val aadhaarPath: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val documents: List<BackupDocument> = emptyList(),
)

@Serializable
data class BackupDocument(
    val uuid: String,
    val title: String,
    val filePath: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val docCategory: String = PersonDocumentEntity.CATEGORY_GENERAL,
    val referenceNumber: String = "",
    val createdAt: Long,
)

data class BackupArchivePreview(
    val exportedAt: Long,
    val personCount: Int,
    val documentCount: Int,
    val satbara712Count: Int,
    val khate8ACount: Int,
    val photoCount: Int,
    val passbookCount: Int,
    val aadhaarCount: Int,
    val mediaEntriesPresent: Int,
    val sampleNames: List<String>,
)

class ZipBackupEngine(
    private val context: Context,
    private val mediaStorage: MediaStorageManager,
    private val pdfExportEngine: PdfExportEngine,
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    /**
     * Batch-exports selected persons and their chosen documents into an organized folder ZIP.
     */
    suspend fun exportSelectionAsZip(
        records: List<PersonWithDocuments>,
        selections: Map<Long, PersonSelectionConfig>,
        destinationUri: Uri,
    ): Int = withContext(Dispatchers.IO) {
        val activeRecords = records.filter { record ->
            val cfg = selections[record.person.id] ?: PersonSelectionConfig.selectAllFor(record)
            cfg.hasAnySelected(record)
        }
        var exportedFilesCount = 0

        context.contentResolver.openOutputStream(destinationUri)?.use { rawOut ->
            ZipOutputStream(BufferedOutputStream(rawOut)).use { zipOut ->
                val usedPaths = mutableSetOf<String>()

                activeRecords.forEachIndexed { index, record ->
                    val cfg = selections[record.person.id] ?: PersonSelectionConfig.selectAllFor(record)
                    val safeName = MediaStorageManager.sanitizeSegment(record.person.name)
                    val folder = "${String.format(java.util.Locale.US, "%02d", index + 1)}_$safeName"

                    // 1. Details PDF (with selected summary for that person)
                    if (cfg.includeDetails) {
                        val tempPdf = File(context.cacheDir, "zip_dossier_${UUID.randomUUID()}.pdf")
                        try {
                            pdfExportEngine.exportSelectionToFile(
                                records = listOf(record),
                                selections = mapOf(
                                    record.person.id to PersonSelectionConfig(
                                        includeDetails = true,
                                        includePhoto = cfg.includePhoto,
                                        includePassbook = false,
                                        selectedDocumentIds = emptySet(),
                                    )
                                ),
                                targetFile = tempPdf,
                            )
                            val entryName = uniqueEntry("$folder/details.pdf", usedPaths)
                            zipOut.putNextEntry(ZipEntry(entryName))
                            tempPdf.inputStream().use { it.copyTo(zipOut) }
                            zipOut.closeEntry()
                            exportedFilesCount++
                        } finally {
                            tempPdf.delete()
                        }
                    }

                    // 2. Profile Photo
                    if (cfg.includePhoto && !record.person.photoPath.isNullOrBlank()) {
                        mediaStorage.resolveSafeFile(record.person.photoPath)?.let { photoFile ->
                            val ext = photoFile.extension.ifBlank { "jpg" }
                            val entryName = uniqueEntry("$folder/photo.$ext", usedPaths)
                            zipOut.putNextEntry(ZipEntry(entryName))
                            photoFile.inputStream().use { it.copyTo(zipOut) }
                            zipOut.closeEntry()
                            exportedFilesCount++
                        }
                    }

                    // 3. Bank Passbook
                    if (cfg.includePassbook && !record.person.passbookPath.isNullOrBlank()) {
                        mediaStorage.resolveSafeFile(record.person.passbookPath)?.let { passbookFile ->
                            val ext = passbookFile.extension.ifBlank { "jpg" }
                            val entryName = uniqueEntry("$folder/bank_passbook.$ext", usedPaths)
                            zipOut.putNextEntry(ZipEntry(entryName))
                            passbookFile.inputStream().use { it.copyTo(zipOut) }
                            zipOut.closeEntry()
                            exportedFilesCount++
                        }
                    }

                    // 4. Aadhaar Card
                    if (cfg.includeAadhaar && !record.person.aadhaarPath.isNullOrBlank()) {
                        mediaStorage.resolveSafeFile(record.person.aadhaarPath)?.let { aadhaarFile ->
                            val ext = aadhaarFile.extension.ifBlank { "jpg" }
                            val entryName = uniqueEntry("$folder/aadhaar_card.$ext", usedPaths)
                            zipOut.putNextEntry(ZipEntry(entryName))
                            aadhaarFile.inputStream().use { it.copyTo(zipOut) }
                            zipOut.closeEntry()
                            exportedFilesCount++
                        }
                    }

                    // 4. Other Selected Documents
                    val selectedDocs = record.documents.filter { it.id in cfg.selectedDocumentIds }
                    selectedDocs.forEach { doc ->
                        mediaStorage.resolveSafeFile(doc.filePath)?.let { docFile ->
                            val safeTitle = MediaStorageManager.sanitizeSegment(doc.title)
                            val ext = docFile.extension.ifBlank {
                                if (doc.isPdf) "pdf" else "bin"
                            }
                            val entryName = uniqueEntry("$folder/documents/$safeTitle.$ext", usedPaths)
                            zipOut.putNextEntry(ZipEntry(entryName))
                            docFile.inputStream().use { it.copyTo(zipOut) }
                            zipOut.closeEntry()
                            exportedFilesCount++
                        }
                    }
                }
            }
        } ?: throw IOException("Could not open destination file")

        exportedFilesCount
    }

    /**
     * Creates a full portable local backup ZIP containing backup.json + all media files.
     */
    suspend fun createFullBackupZip(
        allRecords: List<PersonWithDocuments>,
        destinationUri: Uri,
    ): Int = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(destinationUri)?.use { rawOut ->
            writeFullBackupZipToStream(allRecords, rawOut)
        } ?: throw IOException("Unable to open backup destination")
        allRecords.size
    }

    suspend fun createFullBackupZipToFile(
        allRecords: List<PersonWithDocuments>,
        targetFile: File,
    ): Int = withContext(Dispatchers.IO) {
        FileOutputStream(targetFile).use { rawOut ->
            writeFullBackupZipToStream(allRecords, rawOut)
        }
        allRecords.size
    }

    private fun writeFullBackupZipToStream(
        allRecords: List<PersonWithDocuments>,
        rawOut: java.io.OutputStream,
    ) {
        val manifest = BackupManifest(
            schemaVersion = 1,
            exportedAt = System.currentTimeMillis(),
            persons = allRecords.map { record ->
                BackupPerson(
                    uuid = record.person.uuid,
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
                    createdAt = record.person.createdAt,
                    updatedAt = record.person.updatedAt,
                    documents = record.documents.map { doc ->
                        BackupDocument(
                            uuid = doc.uuid,
                            title = doc.title,
                            filePath = doc.filePath,
                            mimeType = doc.mimeType,
                            fileSizeBytes = doc.fileSizeBytes,
                            docCategory = doc.docCategory,
                            referenceNumber = doc.referenceNumber,
                            createdAt = doc.createdAt,
                        )
                    }
                )
            }
        )

        ZipOutputStream(BufferedOutputStream(rawOut)).use { zipOut ->
            zipOut.putNextEntry(ZipEntry("backup.json"))
            zipOut.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
            zipOut.closeEntry()

            val addedMedia = mutableSetOf<String>()
            allRecords.forEach { record ->
                listOfNotNull(
                    record.person.photoPath,
                    record.person.passbookPath,
                    record.person.aadhaarPath,
                ).forEach { rel ->
                    if (addedMedia.add(rel)) {
                        writeMediaToZip(zipOut, rel)
                    }
                }
                record.documents.forEach { doc ->
                    if (addedMedia.add(doc.filePath)) {
                        writeMediaToZip(zipOut, doc.filePath)
                    }
                }
            }
        }
    }

    /**
     * Quickly reads backup.json and counts media entries inside a backup ZIP without touching local files.
     */
    suspend fun inspectBackupZip(sourceUri: Uri): BackupArchivePreview = withContext(Dispatchers.IO) {
        var manifestJson: String? = null
        var mediaCount = 0
        val maxManifestBytes = 25 * 1024 * 1024

        context.contentResolver.openInputStream(sourceUri)?.use { rawIn ->
            ZipInputStream(BufferedInputStream(rawIn)).use { zipIn ->
                var entry = zipIn.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        if (name == "backup.json") {
                            val bytes = zipIn.readBytes()
                            if (bytes.size > maxManifestBytes) {
                                throw IOException("Backup manifest exceeds safety limit")
                            }
                            manifestJson = bytes.toString(Charsets.UTF_8)
                        } else if (name.startsWith("media/")) {
                            mediaCount++
                        }
                    }
                    zipIn.closeEntry()
                    entry = zipIn.nextEntry
                }
            }
        } ?: throw IOException("Unable to read backup file")

        val rawManifest = manifestJson
            ?: throw IOException("Not a valid RecordVault backup archive (missing backup.json)")
        val manifest = json.decodeFromString<BackupManifest>(rawManifest)

        val allDocs = manifest.persons.flatMap { it.documents }
        val count712 = allDocs.count {
            it.docCategory == PersonDocumentEntity.CATEGORY_7_12 ||
                it.title.contains("7/12", ignoreCase = true) ||
                it.title.contains("satbara", ignoreCase = true)
        }
        val count8A = allDocs.count { doc ->
            val is712 = doc.docCategory == PersonDocumentEntity.CATEGORY_7_12 ||
                doc.title.contains("7/12", ignoreCase = true) ||
                doc.title.contains("satbara", ignoreCase = true)
            !is712 && (
                doc.docCategory == PersonDocumentEntity.CATEGORY_8_A ||
                    doc.title.contains("8a", ignoreCase = true) ||
                    doc.title.contains("8-a", ignoreCase = true) ||
                    doc.title.contains("khate", ignoreCase = true)
                )
        }

        BackupArchivePreview(
            exportedAt = manifest.exportedAt,
            personCount = manifest.persons.size,
            documentCount = allDocs.size,
            satbara712Count = count712,
            khate8ACount = count8A,
            photoCount = manifest.persons.count { !it.photoPath.isNullOrBlank() },
            passbookCount = manifest.persons.count { !it.passbookPath.isNullOrBlank() },
            aadhaarCount = manifest.persons.count { !it.aadhaarPath.isNullOrBlank() },
            mediaEntriesPresent = mediaCount,
            sampleNames = manifest.persons.map { it.name }.filter { it.isNotBlank() }.take(5),
        )
    }

    /**
     * Restores a local backup ZIP safely into internal media storage and returns parsed Room entities.
     */
    suspend fun readBackupZip(
        sourceUri: Uri,
        clearMediaBeforeRestore: Boolean,
    ): List<Pair<PersonEntity, List<PersonDocumentEntity>>> = withContext(Dispatchers.IO) {
        val stagingDir = File(context.cacheDir, "restore_staging_${UUID.randomUUID()}").apply { mkdirs() }
        val stagingCanonical = stagingDir.canonicalPath
        var manifestJson: String? = null
        val maxTotalUncompressedBytes = 250L * 1024L * 1024L
        var totalBytesRead = 0L

        try {
            val extractedMedia = mutableListOf<Pair<String, File>>()

            context.contentResolver.openInputStream(sourceUri)?.use { rawIn ->
                ZipInputStream(BufferedInputStream(rawIn)).use { zipIn ->
                    var entry = zipIn.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val name = entry.name.replace('\\', '/').trimStart('/')
                            if (name == "backup.json") {
                                val bytes = zipIn.readBytes()
                                totalBytesRead += bytes.size
                                if (totalBytesRead > maxTotalUncompressedBytes) {
                                    throw IOException("Backup archive exceeds safety limit")
                                }
                                manifestJson = bytes.toString(Charsets.UTF_8)
                            } else if (name.startsWith("media/")) {
                                val relPath = name.removePrefix("media/")
                                val stagedFile = File(stagingDir, relPath)
                                val stagedCanonical = runCatching { stagedFile.canonicalPath }.getOrNull()
                                if (stagedCanonical != null && stagedCanonical.startsWith(stagingCanonical + File.separator)) {
                                    stagedFile.parentFile?.mkdirs()
                                    FileOutputStream(stagedFile).use { out ->
                                        val buffer = ByteArray(8192)
                                        var read = zipIn.read(buffer)
                                        while (read != -1) {
                                            totalBytesRead += read
                                            if (totalBytesRead > maxTotalUncompressedBytes) {
                                                throw IOException("Backup archive exceeds safety limit")
                                            }
                                            out.write(buffer, 0, read)
                                            read = zipIn.read(buffer)
                                        }
                                    }
                                    extractedMedia.add(relPath to stagedFile)
                                }
                            }
                        }
                        zipIn.closeEntry()
                        entry = zipIn.nextEntry
                    }
                }
            } ?: throw IOException("Unable to read backup file")

            val rawManifest = manifestJson ?: throw IOException("Invalid backup archive: missing backup.json")
            val manifest = json.decodeFromString<BackupManifest>(rawManifest)

            // Only modify live vault storage AFTER backup.json has been validated and decoded
            if (clearMediaBeforeRestore) {
                mediaStorage.clearAllMedia()
            }
            extractedMedia.forEach { (relPath, stagedFile) ->
                val targetFile = mediaStorage.allocateSafeTargetFile(relPath) ?: return@forEach
                stagedFile.inputStream().use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }

            manifest.persons.map { bp ->
                val person = PersonEntity(
                    uuid = bp.uuid,
                    name = bp.name,
                    phoneNumber = bp.phoneNumber,
                    district = bp.district,
                    taluka = bp.taluka,
                    village = bp.village,
                    bankAccountNumber = bp.bankAccountNumber,
                    aadhaarNumber = bp.aadhaarNumber,
                    photoPath = bp.photoPath,
                    passbookPath = bp.passbookPath,
                    aadhaarPath = bp.aadhaarPath,
                    createdAt = bp.createdAt,
                    updatedAt = bp.updatedAt,
                )
                val docs = bp.documents.map { bd ->
                    val actualSize = mediaStorage.resolveSafeFile(bd.filePath)?.length()
                        ?: bd.fileSizeBytes
                    PersonDocumentEntity(
                        personId = 0,
                        uuid = bd.uuid,
                        title = bd.title,
                        filePath = bd.filePath,
                        mimeType = bd.mimeType,
                        fileSizeBytes = if (bd.fileSizeBytes > 0L) bd.fileSizeBytes else actualSize,
                        docCategory = bd.docCategory,
                        referenceNumber = bd.referenceNumber,
                        createdAt = bd.createdAt,
                    )
                }
                person to docs
            }
        } finally {
            runCatching { stagingDir.deleteRecursively() }
        }
    }

    private fun writeMediaToZip(zipOut: ZipOutputStream, relativePath: String) {
        val file = mediaStorage.resolveSafeFile(relativePath) ?: return
        val cleanRel = relativePath.replace('\\', '/').trimStart('/')
        zipOut.putNextEntry(ZipEntry("media/$cleanRel"))
        file.inputStream().use { it.copyTo(zipOut) }
        zipOut.closeEntry()
    }

    private fun uniqueEntry(desired: String, used: MutableSet<String>): String {
        if (used.add(desired)) return desired
        val dot = desired.lastIndexOf('.')
        val base = if (dot > 0) desired.substring(0, dot) else desired
        val ext = if (dot > 0) desired.substring(dot) else ""
        var counter = 2
        while (true) {
            val candidate = "${base}_$counter$ext"
            if (used.add(candidate)) return candidate
            counter++
        }
    }
}
