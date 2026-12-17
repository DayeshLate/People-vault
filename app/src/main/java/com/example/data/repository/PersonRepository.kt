package com.example.data.repository

import android.net.Uri
import com.example.data.local.PersonDao
import com.example.data.local.PersonDocumentEntity
import com.example.data.local.PersonEntity
import com.example.data.local.PersonWithDocuments
import com.example.data.storage.ImportedMediaResult
import com.example.data.storage.MediaStorageManager
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class PersonRepository(
    private val personDao: PersonDao,
    val mediaStorage: MediaStorageManager,
) {
    val allPersonsWithDocuments: Flow<List<PersonWithDocuments>> =
        personDao.observeAllPersonsWithDocuments()

    val distinctDistricts: Flow<List<String>> = personDao.observeDistinctDistricts()
    val distinctTalukas: Flow<List<String>> = personDao.observeDistinctTalukas()
    val distinctVillages: Flow<List<String>> = personDao.observeDistinctVillages()

    fun observePerson(personId: Long): Flow<PersonWithDocuments?> =
        personDao.observePersonWithDocuments(personId)

    suspend fun getAllOnce(): List<PersonWithDocuments> =
        personDao.getAllPersonsWithDocumentsOnce()

    suspend fun getPersonOnce(personId: Long): PersonWithDocuments? =
        personDao.getPersonWithDocumentsOnce(personId)

    suspend fun savePersonWithDocuments(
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
    ): Long {
        val now = System.currentTimeMillis()
        val uuid = existingUuid ?: UUID.randomUUID().toString()

        removedMediaPaths.forEach { mediaStorage.deleteRelativeFile(it) }
        removedDocIds.forEach { docId -> personDao.deleteDocumentById(docId) }

        val personId = if (existingId != null && existingId > 0L) {
            val existing = personDao.getPersonWithDocumentsOnce(existingId)?.person
            val updated = PersonEntity(
                id = existingId,
                uuid = existing?.uuid ?: uuid,
                name = name.trim(),
                phoneNumber = phoneNumber.trim(),
                district = district.trim(),
                taluka = taluka.trim(),
                village = village.trim(),
                bankAccountNumber = bankAccountNumber.trim(),
                aadhaarNumber = aadhaarNumber.trim(),
                photoPath = photoPath,
                passbookPath = passbookPath,
                aadhaarPath = aadhaarPath,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            personDao.updatePerson(updated)
            existingId
        } else {
            val inserted = PersonEntity(
                uuid = uuid,
                name = name.trim(),
                phoneNumber = phoneNumber.trim(),
                district = district.trim(),
                taluka = taluka.trim(),
                village = village.trim(),
                bankAccountNumber = bankAccountNumber.trim(),
                aadhaarNumber = aadhaarNumber.trim(),
                photoPath = photoPath,
                passbookPath = passbookPath,
                aadhaarPath = aadhaarPath,
                createdAt = now,
                updatedAt = now,
            )
            personDao.insertPerson(inserted)
        }

        // Persist title edits on existing documents
        pendingDocuments.filter { it.existingDocId != null }.forEach { draft ->
            val docId = draft.existingDocId!!
            personDao.updateDocumentTitle(docId, draft.title.trim().ifBlank { "Document" })
        }

        val newDocs = pendingDocuments.filter { it.existingDocId == null }.map { draft ->
            PersonDocumentEntity(
                personId = personId,
                uuid = UUID.randomUUID().toString(),
                title = draft.title.trim().ifBlank { "Document" },
                filePath = draft.relativePath,
                mimeType = draft.mimeType,
                fileSizeBytes = draft.sizeBytes,
                docCategory = draft.docCategory,
                referenceNumber = draft.referenceNumber.trim(),
                createdAt = now,
            )
        }
        if (newDocs.isNotEmpty()) {
            personDao.insertDocuments(newDocs)
        }

        return personId
    }

    suspend fun addDocumentToPerson(
        personId: Long,
        personUuid: String,
        uri: Uri,
        customTitle: String? = null,
        docCategory: String = PersonDocumentEntity.CATEGORY_GENERAL,
        referenceNumber: String = "",
    ): PersonDocumentEntity {
        val prefix = when (docCategory) {
            PersonDocumentEntity.CATEGORY_7_12 -> "satbara_7_12"
            PersonDocumentEntity.CATEGORY_8_A -> "khate_8a"
            else -> "doc"
        }
        val imported = mediaStorage.importUriToPersonMedia(
            uri = uri,
            personUuid = personUuid,
            rolePrefix = prefix,
        )
        val doc = PersonDocumentEntity(
            personId = personId,
            title = customTitle?.trim()?.takeIf { it.isNotEmpty() } ?: imported.displayName,
            filePath = imported.relativePath,
            mimeType = imported.mimeType,
            fileSizeBytes = imported.sizeBytes,
            docCategory = docCategory,
            referenceNumber = referenceNumber.trim(),
        )
        val id = personDao.insertDocument(doc)
        return doc.copy(id = id)
    }

    suspend fun insertDirectDocument(doc: PersonDocumentEntity): Long {
        return personDao.insertDocument(doc)
    }

    suspend fun importMediaForDraft(
        uri: Uri,
        personUuid: String,
        rolePrefix: String,
    ): ImportedMediaResult = mediaStorage.importUriToPersonMedia(uri, personUuid, rolePrefix)

    suspend fun deleteDocument(doc: PersonDocumentEntity) {
        mediaStorage.deleteRelativeFile(doc.filePath)
        personDao.deleteDocumentById(doc.id)
    }

    suspend fun updateDocumentTitle(docId: Long, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isNotEmpty()) {
            personDao.updateDocumentTitle(docId, cleaned)
        }
    }

    suspend fun deletePerson(personWithDocs: PersonWithDocuments) {
        mediaStorage.deletePersonDirectory(personWithDocs.person.uuid)
        personDao.deletePersonById(personWithDocs.person.id)
    }

    suspend fun replaceAllFromBackup(records: List<Pair<PersonEntity, List<PersonDocumentEntity>>>) {
        personDao.clearAllPersons()
        records.forEach { (person, docs) ->
            val newPersonId = personDao.insertPerson(person.copy(id = 0))
            if (docs.isNotEmpty()) {
                personDao.insertDocuments(docs.map { it.copy(id = 0, personId = newPersonId) })
            }
        }
    }

    suspend fun mergeFromBackup(records: List<Pair<PersonEntity, List<PersonDocumentEntity>>>): Int {
        var mergedCount = 0
        records.forEach { (person, docs) ->
            val existing = personDao.getPersonByUuid(person.uuid)
            val targetPersonId = if (existing != null) {
                personDao.updatePerson(person.copy(id = existing.id))
                personDao.deleteDocumentsForPerson(existing.id)
                existing.id
            } else {
                personDao.insertPerson(person.copy(id = 0))
            }
            if (docs.isNotEmpty()) {
                personDao.insertDocuments(docs.map { it.copy(id = 0, personId = targetPersonId) })
            }
            mergedCount++
        }
        return mergedCount
    }
}

data class PendingDocDraft(
    val existingDocId: Long? = null,
    val tempKey: String = UUID.randomUUID().toString(),
    val title: String,
    val relativePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val docCategory: String = PersonDocumentEntity.CATEGORY_GENERAL,
    val referenceNumber: String = "",
) {
    val isPdf: Boolean
        get() = mimeType.equals("application/pdf", ignoreCase = true) ||
            relativePath.endsWith(".pdf", ignoreCase = true)
}
