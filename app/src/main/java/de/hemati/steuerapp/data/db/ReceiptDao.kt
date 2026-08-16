package de.hemati.steuerapp.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ReceiptDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(receipt: ReceiptEntity): Long

    @Update
    suspend fun update(receipt: ReceiptEntity)

    @Delete
    suspend fun delete(receipt: ReceiptEntity)

    @Query("SELECT * FROM receipts ORDER BY date DESC, id DESC")
    fun getAll(): Flow<List<ReceiptEntity>>

    @Query("SELECT * FROM receipts WHERE taxYear = :taxYear ORDER BY date DESC, id DESC")
    fun getByYear(taxYear: Int): Flow<List<ReceiptEntity>>

    @Query("SELECT * FROM receipts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ReceiptEntity?

    @Query("DELETE FROM receipts")
    suspend fun deleteAll()
}
