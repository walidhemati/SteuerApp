package de.hemati.steuerapp.data.model

/**
 * Which engine produced a stored verdict.
 *
 * The wire names are the enum constant names and are persisted verbatim in
 * `receipts.verdictSource` — never rename a constant without a migration. The column is
 * TEXT, so adding a constant needs no schema change at all; that is why [MANUAL] could be
 * introduced here without touching [de.hemati.steuerapp.data.db.AppDatabase].
 */
enum class VerdictSource {
    /** Offline rules engine ([de.hemati.steuerapp.tax.LocalClassifier]). The default. */
    LOCAL,

    /** Claude answered and its verdict was adopted (opt-in AI path). */
    AI,

    /**
     * The user overrode the verdict by hand.
     *
     * No write site exists yet: the detail screen currently only edits free-text notes,
     * never the category or the deductible flag. The constant is defined now so that the
     * label, the type converter and the provenance row are already correct on the day an
     * override control is added — and so a stored "MANUAL" from a future build is never
     * silently downgraded to LOCAL by [de.hemati.steuerapp.data.db.Converters].
     */
    MANUAL,
}
