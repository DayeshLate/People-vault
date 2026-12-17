package com.example.domain.export

import com.example.data.local.PersonWithDocuments

data class PersonSelectionConfig(
    val includeDetails: Boolean = true,
    val includePhoto: Boolean = true,
    val includePassbook: Boolean = true,
    val includeAadhaar: Boolean = true,
    val selectedDocumentIds: Set<Long> = emptySet(),
) {
    fun hasAnySelected(record: PersonWithDocuments): Boolean {
        val hasPhoto = includePhoto && !record.person.photoPath.isNullOrBlank()
        val hasPassbook = includePassbook && !record.person.passbookPath.isNullOrBlank()
        val hasAadhaar = includeAadhaar && !record.person.aadhaarPath.isNullOrBlank()
        val hasDocs = record.documents.any { it.id in selectedDocumentIds }
        return includeDetails || hasPhoto || hasPassbook || hasAadhaar || hasDocs
    }

    fun selectedCount(record: PersonWithDocuments): Int {
        var count = 0
        if (includeDetails) count++
        if (includePhoto && !record.person.photoPath.isNullOrBlank()) count++
        if (includePassbook && !record.person.passbookPath.isNullOrBlank()) count++
        if (includeAadhaar && !record.person.aadhaarPath.isNullOrBlank()) count++
        count += record.documents.count { it.id in selectedDocumentIds }
        return count
    }

    companion object {
        fun selectAllFor(record: PersonWithDocuments): PersonSelectionConfig {
            return PersonSelectionConfig(
                includeDetails = true,
                includePhoto = !record.person.photoPath.isNullOrBlank(),
                includePassbook = !record.person.passbookPath.isNullOrBlank(),
                includeAadhaar = !record.person.aadhaarPath.isNullOrBlank(),
                selectedDocumentIds = record.documents.map { it.id }.toSet(),
            )
        }

        fun selectNone(): PersonSelectionConfig {
            return PersonSelectionConfig(
                includeDetails = false,
                includePhoto = false,
                includePassbook = false,
                includeAadhaar = false,
                selectedDocumentIds = emptySet(),
            )
        }
    }
}
