package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.model.DeductionCategory

/**
 * Maps a [DeductionCategory] onto the ELSTER form section (Anlage) the user
 * should transfer the total into.
 *
 * @property anlageName the German Anlage name.
 * @property hint guidance for where within the Anlage the value belongs. No
 *   specific Zeile (line) numbers are asserted, because line numbering changes
 *   between form years and must be checked against the current form.
 */
data class AnlageTarget(
    val anlageName: String,
    val hint: String,
)

/**
 * Returns the [AnlageTarget] for a deduction [category]. Non-deductible receipts
 * have no target.
 */
fun anlageFor(category: DeductionCategory): AnlageTarget? = when (category) {
    DeductionCategory.WERBUNGSKOSTEN -> AnlageTarget(
        anlageName = "Anlage N",
        hint = "Werbungskosten-Abschnitt; genaue Zeile im aktuellen Formular prüfen.",
    )
    DeductionCategory.SONDERAUSGABEN -> AnlageTarget(
        anlageName = "Anlage Sonderausgaben",
        hint = "Sonderausgaben eintragen; genaue Zeile im aktuellen Formular prüfen.",
    )
    DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN -> AnlageTarget(
        anlageName = "Anlage Außergewöhnliche Belastungen",
        hint = "Außergewöhnliche Belastungen eintragen; genaue Zeile im aktuellen " +
            "Formular prüfen.",
    )
    DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
    DeductionCategory.HANDWERKERLEISTUNGEN -> AnlageTarget(
        anlageName = "Anlage Haushaltsnahe Aufwendungen (§35a)",
        hint = "Haushaltsnahe Dienstleistungen bzw. Handwerkerleistungen (§35a) " +
            "eintragen; genaue Zeile im aktuellen Formular prüfen.",
    )
    DeductionCategory.NICHT_ABSETZBAR -> null
}
