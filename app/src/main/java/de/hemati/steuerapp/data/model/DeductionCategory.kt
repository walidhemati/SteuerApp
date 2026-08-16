package de.hemati.steuerapp.data.model

/**
 * German income-tax deduction categories used to classify a receipt.
 *
 * [displayName] is the human-facing German label shown in the UI and PDF.
 * [effect] states whether the category reduces taxable income or the tax owed —
 * amounts from categories with different effects must never be summed together.
 * [fromClaudeString] maps the free-form category string returned by the Claude
 * structured-output verdict onto a stable enum value (defaults to
 * [NICHT_ABSETZBAR] when unrecognised).
 */
enum class DeductionCategory(
    val displayName: String,
    val effect: TaxEffect,
) {
    WERBUNGSKOSTEN("Werbungskosten", TaxEffect.INCOME_DEDUCTION),
    SONDERAUSGABEN("Sonderausgaben", TaxEffect.INCOME_DEDUCTION),
    AUSSERGEWOEHNLICHE_BELASTUNGEN(
        "Außergewöhnliche Belastungen",
        TaxEffect.INCOME_DEDUCTION,
    ),

    // §35a EStG grants a Steuerermäßigung — a direct reduction of the tax owed,
    // NOT a reduction of taxable income.
    HAUSHALTSNAHE_DIENSTLEISTUNGEN(
        "Haushaltsnahe Dienstleistungen",
        TaxEffect.TAX_CREDIT,
    ),
    HANDWERKERLEISTUNGEN("Handwerkerleistungen", TaxEffect.TAX_CREDIT),

    NICHT_ABSETZBAR("Nicht absetzbar", TaxEffect.NONE);

    companion object {
        /**
         * Maps the category string from the Claude verdict onto an enum value.
         * Matching is case-insensitive and tolerant of umlaut spellings and the
         * enum name itself. Unknown values fall back to [NICHT_ABSETZBAR].
         */
        fun fromClaudeString(raw: String?): DeductionCategory {
            if (raw == null) return NICHT_ABSETZBAR
            val normalized = raw.trim()
                .lowercase()
                .replace("ä", "ae")
                .replace("ö", "oe")
                .replace("ü", "ue")
                .replace("ß", "ss")
                .replace(" ", "")
                .replace("_", "")
                .replace("-", "")
                .replace("/", "")

            return when {
                normalized.contains("werbungskosten") -> WERBUNGSKOSTEN
                normalized.contains("sonderausgaben") -> SONDERAUSGABEN
                normalized.contains("aussergewoehnliche") ||
                    normalized.contains("belastung") -> AUSSERGEWOEHNLICHE_BELASTUNGEN
                normalized.contains("handwerker") -> HANDWERKERLEISTUNGEN
                normalized.contains("haushaltsnah") ||
                    normalized.contains("dienstleistung") -> HAUSHALTSNAHE_DIENSTLEISTUNGEN
                normalized.contains("nichtabsetzbar") ||
                    normalized.contains("keine") ||
                    normalized.isEmpty() -> NICHT_ABSETZBAR
                else -> runCatching { valueOf(raw.trim().uppercase()) }
                    .getOrDefault(NICHT_ABSETZBAR)
            }
        }
    }
}
