package de.hemati.steuerapp.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.VerdictSource

/**
 * Stored metadata for a single captured receipt.
 *
 * Monetary values are stored as integer cents ([grossAmountCents],
 * [vatAmountCents]) to avoid floating-point rounding errors. The receipt image
 * itself lives on disk encrypted at rest; only its path is stored here
 * ([imagePathEncrypted]). [ocrText] is the on-device OCR output — it stays on the
 * device unless the user opted into the AI analysis, and the image bytes are never
 * transmitted at all.
 *
 * [verdictSource] records which engine produced the verdict fields, so a row's
 * provenance can never be inferred wrongly from its content.
 */
@Entity(tableName = "receipts")
data class ReceiptEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    /** Absolute path to the Tink-encrypted image file on device storage. */
    val imagePathEncrypted: String,

    /** Receipt date in ISO-8601 form (yyyy-MM-dd). */
    val date: String,

    val vendor: String,

    val grossAmountCents: Long,

    val vatAmountCents: Long?,

    val category: DeductionCategory,

    val deductible: Boolean,

    /** Verdict confidence in [0,1] as reported by [verdictSource], null if unavailable. */
    val confidence: Float?,

    /** The § cited by the deductibility verdict, e.g. "§9 EStG". */
    val citedParagraph: String?,

    /** Human-readable justification from the verdict. */
    val reason: String?,

    val taxYear: Int,

    val notes: String?,

    /** Raw on-device OCR text. Leaves the device only on the opt-in AI path. */
    val ocrText: String,

    @ColumnInfo(defaultValue = "0")
    val createdAt: Long = System.currentTimeMillis(),

    /**
     * Which engine produced the verdict fields above.
     *
     * The SQL default is 'AI' because every row written before schema v3 came from
     * `ReceiptAnalyzer`; the KOTLIN default is LOCAL because that is what a newly
     * constructed entity gets when the caller says nothing. The asymmetry is
     * deliberate — stamping legacy rows LOCAL would make the new provenance label lie
     * about real history, which is the exact failure this column exists to prevent.
     *
     * The Kotlin default is also load-bearing: `RulesEngineTest`'s all-named-args
     * `receipt(...)` helper must keep compiling untouched.
     */
    @ColumnInfo(defaultValue = "'AI'")
    val verdictSource: VerdictSource = VerdictSource.LOCAL,

    /**
     * The separately stated Arbeitskosten (labour) share of the invoice in cents,
     * or null when the invoice does not state one / it was not recognised.
     *
     * §35a Abs. 2 and 3 EStG subsidise only labour, never material: a €3.000
     * boiler invoice with €600 of labour yields a €120 Steuerermäßigung, not
     * €600. Before this column existed the engine used [grossAmountCents] and
     * the credit was a five-fold overstatement flagged only by a red warning —
     * which is exactly the kind of bogus euro figure that must not reach the PDF
     * the user hands to the Finanzamt.
     *
     * Null therefore keeps its old meaning (fall back to the gross amount AND
     * raise the warning), and a value here removes the warning for that receipt.
     * The statute also requires the split to be *stated on the invoice*, so this
     * is a transcription field, never an estimate the user should invent.
     */
    val labourCostCents: Long? = null,
)
