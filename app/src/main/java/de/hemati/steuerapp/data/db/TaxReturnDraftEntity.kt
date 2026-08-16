package de.hemati.steuerapp.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A generated tax-return draft: the categorized PDF produced when the user taps
 * "Steuererklärung erstellen".
 *
 * [totalsJson] is a serialized snapshot of the per-category totals and their
 * mapped Anlage/field targets at generation time. [pdfPath] points at the
 * generated PDF on device storage.
 */
@Entity(tableName = "tax_return_drafts")
data class TaxReturnDraftEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    val taxYear: Int,

    val createdAt: Long = System.currentTimeMillis(),

    val pdfPath: String,

    /** JSON snapshot of per-category totals and Anlage/field mapping. */
    val totalsJson: String,
)
