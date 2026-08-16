package de.hemati.steuerapp.data.model

/**
 * How a deduction category actually affects the tax bill.
 *
 * This distinction is NOT cosmetic: the two effects are measured in different
 * units and must never be added together.
 *
 * - [INCOME_DEDUCTION] reduces the *taxable income* (zu versteuerndes Einkommen).
 *   €1.000 here saves only €1.000 × marginal rate in actual tax (~€300 at a 30 %
 *   marginal rate).
 * - [TAX_CREDIT] reduces the *tax owed* directly (Steuerermäßigung, e.g. §35a
 *   EStG). €1.000 here saves a full €1.000.
 *
 * Summing an income deduction and a tax credit into one "total" figure produces
 * a meaningless number that overstates the benefit — see
 * [de.hemati.steuerapp.tax.TaxReturnSummary], which therefore keeps two separate
 * totals.
 */
enum class TaxEffect {
    /** Reduces taxable income (Werbungskosten, Sonderausgaben, §33 EStG). */
    INCOME_DEDUCTION,

    /** Reduces the tax owed directly (Steuerermäßigung, §35a EStG). */
    TAX_CREDIT,

    /** No tax effect at all. */
    NONE,
}
