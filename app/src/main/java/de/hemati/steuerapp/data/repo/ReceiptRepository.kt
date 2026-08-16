package de.hemati.steuerapp.data.repo

import de.hemati.steuerapp.data.db.ReceiptDao
import de.hemati.steuerapp.data.db.ReceiptEntity
import kotlinx.coroutines.flow.Flow

/**
 * Thin repository over [ReceiptDao] exposing the suspend/Flow API used by
 * ViewModels. Keeps Room details out of the presentation layer.
 */
class ReceiptRepository(private val dao: ReceiptDao) {

    val allReceipts: Flow<List<ReceiptEntity>> = dao.getAll()

    fun receiptsForYear(taxYear: Int): Flow<List<ReceiptEntity>> = dao.getByYear(taxYear)

    suspend fun getById(id: Long): ReceiptEntity? = dao.getById(id)

    suspend fun insert(receipt: ReceiptEntity): Long = dao.insert(receipt)

    suspend fun update(receipt: ReceiptEntity) = dao.update(receipt)

    suspend fun delete(receipt: ReceiptEntity) = dao.delete(receipt)

    suspend fun deleteAll() = dao.deleteAll()
}
