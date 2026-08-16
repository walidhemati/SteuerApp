package de.hemati.steuerapp.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Single-row table (fixed [id] == [FIXED_ID]) holding the user's tax profile.
 *
 * [steuerklasse] is the German tax class I–VI (stored 1..6). [taxpayerType] and
 * [maritalStatus] are stored as the string name of their respective enums
 * (see [TaxpayerType] / [MaritalStatus]) for forward compatibility.
 *
 * [commuteOneWayKm] and [commuteDaysPerYear] drive the Entfernungspauschale
 * (§9 EStG), which for most employees is the single largest Werbungskosten item —
 * without it the Pauschbetrag comparison is wrong for the typical user. Both are
 * nullable: when either is absent no commute allowance is computed at all.
 *
 * The v4 fields exist to turn deductions into euros instead of leaving the user
 * with a raw sum: [annualTaxableIncomeCents] feeds the §32a tariff, and
 * [bundesland] / [churchTaxLiable] / [numberOfChildren] complete the annex taxes
 * and the §33 Abs. 3 threshold. Every one of them is optional by design — the
 * app must stay fully usable for someone who does not want to type their income
 * into it, and it degrades by omitting the estimate, never by guessing at it.
 */
@Entity(tableName = "tax_profile")
data class TaxProfileEntity(
    @PrimaryKey
    val id: Int = FIXED_ID,

    /** German tax class (Steuerklasse) 1..6. */
    val steuerklasse: Int,

    /** One of [TaxpayerType] names. */
    val taxpayerType: String,

    /** One of [MaritalStatus] names. */
    val maritalStatus: String,

    /**
     * One-way distance home → erste Tätigkeitsstätte in whole kilometres.
     * §9 EStG counts the simple (one-way) distance, not the round trip.
     */
    val commuteOneWayKm: Int? = null,

    /** Number of days per year the commute was actually made. */
    val commuteDaysPerYear: Int? = null,

    /**
     * Estimated annual zu versteuerndes Einkommen in cents, or null when the
     * user has not entered it.
     *
     * This is the input to the §32a tariff, and therefore the difference between
     * telling the user "€1.738 Werbungskosten" and telling them "≈ €490 zurück".
     * Null is a first-class state: without it the app shows the deduction sums
     * and openly says no euro estimate is possible, which is the honest answer.
     *
     * It is the *taxable* income (after Werbungskosten, Sonderausgaben and
     * allowances), not the gross salary — the UI must say so, because feeding a
     * gross salary in here overstates the marginal rate and thus the refund.
     */
    val annualTaxableIncomeCents: Long? = null,

    /**
     * One of [de.hemati.steuerapp.tax.Bundesland]'s names, or null if unset.
     * Needed only for the Kirchensteuer rate (8 % in BY/BW, 9 % elsewhere).
     */
    val bundesland: String? = null,

    /**
     * Whether the user pays Kirchensteuer. Stored NOT NULL with a false default
     * because "unknown" and "not liable" produce the same, conservative estimate
     * (no church tax added), and a tri-state here would buy nothing.
     */
    @ColumnInfo(defaultValue = "0")
    val churchTaxLiable: Boolean = false,

    /**
     * Children with a §32 Abs. 6 EStG Freibetrag or Kindergeld entitlement.
     * Lowers the §33 Abs. 3 zumutbare Belastung, so 0 is the conservative
     * default: it produces the *highest* threshold and the smallest deduction.
     */
    @ColumnInfo(defaultValue = "0")
    val numberOfChildren: Int = 0,

    /**
     * Days worked entirely from home, for the §4 Abs. 5 Satz 1 Nr. 6c EStG
     * Tagespauschale (6 €/day, max. 1.260 €/year). Null when not recorded.
     */
    val homeOfficeDaysPerYear: Int? = null,

    /**
     * Annual Gewerkschafts-/Berufsverbandsbeiträge in cents. Held separately
     * from receipt-based Werbungskosten because from 2026 they are deductible
     * *in addition to* the Arbeitnehmer-Pauschbetrag, which is arithmetic the
     * engine can only do if it knows which part of the total they are.
     */
    val unionDuesCents: Long? = null,
) {
    companion object {
        const val FIXED_ID = 1

        /**
         * Upper sanity bound on commuting days. The Finanzamt expects a plausible
         * figure (roughly 220–230 for a five-day week); anything beyond a year is
         * rejected outright by the input layer.
         */
        const val MAX_COMMUTE_DAYS = 366

        /**
         * Upper sanity bound on home-office days. Deliberately the same calendar
         * bound as [MAX_COMMUTE_DAYS] rather than the 210 days at which the
         * €1.260 ceiling bites: the statute caps the *amount*, not the days, and
         * silently rejecting day 211 would look like a bug to a user who really
         * did work 230 days at home.
         */
        const val MAX_HOME_OFFICE_DAYS = 366
    }
}

enum class TaxpayerType {
    EMPLOYEE,
    FREELANCER,
    SELF_EMPLOYED,
    PENSIONER,
}

enum class MaritalStatus {
    SINGLE,
    MARRIED,
    DIVORCED,
    WIDOWED,
}
