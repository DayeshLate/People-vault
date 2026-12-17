package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import java.util.UUID

@Entity(
    tableName = "persons",
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["name"]),
        Index(value = ["district"]),
    ]
)
data class PersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uuid: String = UUID.randomUUID().toString(),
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
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "person_documents",
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [
        Index(value = ["personId"]),
        Index(value = ["uuid"], unique = true),
    ]
)
data class PersonDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val personId: Long,
    val uuid: String = UUID.randomUUID().toString(),
    val title: String,
    val filePath: String,
    val mimeType: String,
    val fileSizeBytes: Long = 0L,
    val docCategory: String = CATEGORY_GENERAL,
    val referenceNumber: String = "",
    val createdAt: Long = System.currentTimeMillis(),
) {
    val isPdf: Boolean
        get() = mimeType.equals("application/pdf", ignoreCase = true) ||
            filePath.endsWith(".pdf", ignoreCase = true)

    val isSatbara712: Boolean
        get() = docCategory == CATEGORY_7_12 ||
            title.contains("7/12", ignoreCase = true) ||
            title.contains("satbara", ignoreCase = true)

    val isKhate8A: Boolean
        get() = docCategory == CATEGORY_8_A ||
            title.contains("8a", ignoreCase = true) ||
            title.contains("8-a", ignoreCase = true) ||
            title.contains("khate", ignoreCase = true)

    val isLandRecord: Boolean
        get() = isSatbara712 || isKhate8A

    companion object {
        const val CATEGORY_GENERAL = "GENERAL"
        const val CATEGORY_7_12 = "7/12"
        const val CATEGORY_8_A = "8A"
    }
}

data class PersonWithDocuments(
    @Embedded val person: PersonEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "personId",
    )
    val documents: List<PersonDocumentEntity> = emptyList(),
)
