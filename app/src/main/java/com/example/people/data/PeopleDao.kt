package com.example.people.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PeopleDao {

    @Query("SELECT * FROM people WHERE isHidden = 0 AND faceCount > 0 ORDER BY faceCount DESC, updatedAt DESC")
    fun observeVisiblePeople(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM people ORDER BY faceCount DESC, updatedAt DESC")
    suspend fun getAllPeople(): List<PersonEntity>

    @Query("SELECT * FROM people WHERE id = :personId LIMIT 1")
    suspend fun getPersonById(personId: String): PersonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPerson(person: PersonEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeople(people: List<PersonEntity>)

    @Update
    suspend fun updatePerson(person: PersonEntity)

    @Query("UPDATE people SET name = :name, updatedAt = :updatedAt WHERE id = :personId")
    suspend fun renamePerson(personId: String, name: String?, updatedAt: Long)

    @Query("UPDATE people SET isHidden = :isHidden, updatedAt = :updatedAt WHERE id = :personId")
    suspend fun setPersonHidden(personId: String, isHidden: Boolean, updatedAt: Long)

    @Query("DELETE FROM people WHERE id = :personId")
    suspend fun deletePersonById(personId: String)

    @Query("SELECT * FROM face_instances")
    suspend fun getAllFaces(): List<FaceInstanceEntity>

    @Query("SELECT * FROM face_instances WHERE personId = :personId ORDER BY photoTimestampMs DESC")
    suspend fun getFacesForPerson(personId: String): List<FaceInstanceEntity>

    @Query("SELECT * FROM face_instances WHERE personId = :personId ORDER BY photoTimestampMs DESC")
    fun observeFacesForPerson(personId: String): Flow<List<FaceInstanceEntity>>

    @Query("SELECT DISTINCT photoKey FROM face_instances WHERE personId = :personId ORDER BY photoTimestampMs DESC")
    fun observePhotoKeysForPerson(personId: String): Flow<List<String>>

    @Query("SELECT * FROM face_instances WHERE photoKey = :photoKey")
    suspend fun getFacesForPhoto(photoKey: String): List<FaceInstanceEntity>

    @Query("SELECT * FROM face_instances WHERE photoKey = :photoKey AND personId = :personId")
    suspend fun getFacesForPhotoAndPerson(photoKey: String, personId: String): List<FaceInstanceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFaces(faces: List<FaceInstanceEntity>)

    @Update
    suspend fun updateFace(face: FaceInstanceEntity)

    @Query("DELETE FROM face_instances WHERE photoKey = :photoKey")
    suspend fun deleteFacesForPhoto(photoKey: String)

    @Query("DELETE FROM face_instances WHERE photoKey IN (:photoKeys)")
    suspend fun deleteFacesForPhotos(photoKeys: List<String>)

    @Query("SELECT COUNT(DISTINCT photoKey) FROM face_instances WHERE personId = :personId")
    suspend fun countDistinctPhotosForPerson(personId: String): Int

    @Query("UPDATE face_instances SET personId = :targetPersonId, isManuallyAssigned = 1 WHERE personId = :sourcePersonId")
    suspend fun reassignFacesFromPerson(sourcePersonId: String, targetPersonId: String)

    @Query("SELECT * FROM face_scan_state")
    suspend fun getAllScanStates(): List<FaceScanStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScanState(state: FaceScanStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScanStates(states: List<FaceScanStateEntity>)

    @Query("DELETE FROM face_scan_state WHERE photoKey IN (:photoKeys)")
    suspend fun deleteScanStates(photoKeys: List<String>)

    @Query("SELECT * FROM face_scan_meta WHERE id = 1 LIMIT 1")
    fun observeScanMeta(): Flow<FaceScanMetaEntity?>

    @Query("SELECT * FROM face_scan_meta WHERE id = 1 LIMIT 1")
    suspend fun getScanMeta(): FaceScanMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScanMeta(meta: FaceScanMetaEntity)

    @Transaction
    suspend fun applyScanBatch(
        peopleToUpsert: List<PersonEntity>,
        facesToUpsert: List<FaceInstanceEntity>,
        statesToUpsert: List<FaceScanStateEntity>,
        meta: FaceScanMetaEntity
    ) {
        if (peopleToUpsert.isNotEmpty()) upsertPeople(peopleToUpsert)
        if (facesToUpsert.isNotEmpty()) upsertFaces(facesToUpsert)
        if (statesToUpsert.isNotEmpty()) upsertScanStates(statesToUpsert)
        upsertScanMeta(meta)
    }

    @Transaction
    suspend fun replaceDeletedPhotos(photoKeys: List<String>, updatedPeople: List<PersonEntity>) {
        photoKeys.chunked(500).forEach { chunk ->
            deleteFacesForPhotos(chunk)
            deleteScanStates(chunk)
        }
        if (updatedPeople.isNotEmpty()) {
            upsertPeople(updatedPeople)
        }
    }
}
