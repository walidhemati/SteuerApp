package de.hemati.steuerapp.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TaxProfileDao {

    /** Upsert the single-row profile (fixed id). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: TaxProfileEntity)

    @Query("SELECT * FROM tax_profile WHERE id = :id LIMIT 1")
    fun observe(id: Int = TaxProfileEntity.FIXED_ID): Flow<TaxProfileEntity?>

    @Query("SELECT * FROM tax_profile WHERE id = :id LIMIT 1")
    suspend fun get(id: Int = TaxProfileEntity.FIXED_ID): TaxProfileEntity?

    @Query("DELETE FROM tax_profile")
    suspend fun deleteAll()
}
