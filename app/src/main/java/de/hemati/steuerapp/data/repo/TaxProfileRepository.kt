package de.hemati.steuerapp.data.repo

import de.hemati.steuerapp.data.db.TaxProfileDao
import de.hemati.steuerapp.data.db.TaxProfileEntity
import kotlinx.coroutines.flow.Flow

/**
 * Thin repository over [TaxProfileDao] for the single-row tax profile.
 */
class TaxProfileRepository(private val dao: TaxProfileDao) {

    val profile: Flow<TaxProfileEntity?> = dao.observe()

    suspend fun get(): TaxProfileEntity? = dao.get()

    suspend fun save(profile: TaxProfileEntity) = dao.upsert(profile)

    suspend fun deleteAll() = dao.deleteAll()
}
