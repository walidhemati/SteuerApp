package de.hemati.steuerapp.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TaxReturnDraftDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(draft: TaxReturnDraftEntity): Long

    @Query("SELECT * FROM tax_return_drafts ORDER BY createdAt DESC")
    fun getAll(): Flow<List<TaxReturnDraftEntity>>

    @Query("DELETE FROM tax_return_drafts")
    suspend fun deleteAll()
}
