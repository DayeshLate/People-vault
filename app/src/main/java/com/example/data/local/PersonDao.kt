package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonDao {
    @Transaction
    @Query("SELECT * FROM persons ORDER BY updatedAt DESC, name ASC")
    fun observeAllPersonsWithDocuments(): Flow<List<PersonWithDocuments>>

    @Transaction
    @Query("SELECT * FROM persons WHERE id = :personId")
    fun observePersonWithDocuments(personId: Long): Flow<PersonWithDocuments?>

    @Transaction
    @Query("SELECT * FROM persons ORDER BY name ASC")
    suspend fun getAllPersonsWithDocumentsOnce(): List<PersonWithDocuments>

    @Transaction
    @Query("SELECT * FROM persons WHERE id = :personId")
    suspend fun getPersonWithDocumentsOnce(personId: Long): PersonWithDocuments?

    @Query("SELECT * FROM persons WHERE uuid = :uuid LIMIT 1")
    suspend fun getPersonByUuid(uuid: String): PersonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPerson(person: PersonEntity): Long

    @Update
    suspend fun updatePerson(person: PersonEntity)

    @Query("DELETE FROM persons WHERE id = :personId")
    suspend fun deletePersonById(personId: Long)

    @Query("DELETE FROM persons")
    suspend fun clearAllPersons()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(document: PersonDocumentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocuments(documents: List<PersonDocumentEntity>)

    @Query("DELETE FROM person_documents WHERE id = :documentId")
    suspend fun deleteDocumentById(documentId: Long)

    @Query("UPDATE person_documents SET title = :title WHERE id = :documentId")
    suspend fun updateDocumentTitle(documentId: Long, title: String)

    @Query("DELETE FROM person_documents WHERE personId = :personId")
    suspend fun deleteDocumentsForPerson(personId: Long)

    @Query("SELECT DISTINCT district FROM persons WHERE district != '' ORDER BY district ASC")
    fun observeDistinctDistricts(): Flow<List<String>>

    @Query("SELECT DISTINCT taluka FROM persons WHERE taluka != '' ORDER BY taluka ASC")
    fun observeDistinctTalukas(): Flow<List<String>>

    @Query("SELECT DISTINCT village FROM persons WHERE village != '' ORDER BY village ASC")
    fun observeDistinctVillages(): Flow<List<String>>
}
