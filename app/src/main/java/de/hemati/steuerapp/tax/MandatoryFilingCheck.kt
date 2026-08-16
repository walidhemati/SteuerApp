package de.hemati.steuerapp.tax

/**
 * "Muss ich überhaupt eine Steuererklärung abgeben?" — the Pflichtveranlagung
 * test, plus the counter-observation for everyone who does not have to.
 *
 * This is the first question a user of this app has, and it is the one question
 * where a wrong answer is expensive in both directions: a missed obligation costs
 * a Verspätungszuschlag, an assumed obligation costs an evening for nothing. The
 * catalogue encoded here is the one from the source overview — Gewinneinkünfte,
 * mehrere Arbeitgeber gleichzeitig, Steuerklassenkombination III/V oder IV mit
 * Faktor, Lohnersatzleistungen über 410 €, ein individueller Freibetrag in den
 * ELStAM, Vermietungseinkünfte, und Rentner mit Einkünften über dem
 * Grundfreibetrag — and nothing else. It is therefore a *screen*, not a complete
 * §46 EStG analysis: "keine Pflicht" only means "keiner der geprüften Gründe
 * greift", and "Pflicht" is only as good as the flags it was handed — two of the
 * grounds are booleans whose statutory trigger is an *amount* this input cannot
 * see (see [FilingObligationInput.hasRentalIncome]).
 *
 * Every threshold is read from data rather than written into a condition: the
 * Grundfreibetrag comes from [TaxYearConstants], so the pensioner test moves with
 * the year instead of silently applying a 2025 figure to 2026.
 *
 * Precision and rounding: there is deliberately none to get wrong. Every
 * threshold is compared as integer cents against integer cents, so no amount is
 * rounded before a comparison, and the only division in the file is the
 * cents→euro split of the display helper, which keeps the remainder rather than
 * dropping it. Where the module must lean, it leans towards "Pflicht": both
 * amount comparisons are strict (`>`), which is exactly what the two statutes
 * say, and the pensioner test uses the *single* Grundfreibetrag even for a
 * jointly assessed couple, so it warns too often rather than too rarely. A
 * needless warning costs an evening; a missed obligation costs a
 * Verspätungszuschlag.
 */

/**
 * The facts the Pflichtveranlagung test needs. All defaults are the
 * no-obligation case, so a caller that knows only one fact can set only that one.
 *
 * @property hasProfitIncome Gewinneinkünfte aus Land- und Forstwirtschaft,
 *   Gewerbebetrieb oder selbstständiger Arbeit (§2 Abs. 2 Nr. 1 EStG). Carries the
 *   same amount caveat as [hasRentalIncome]: alongside Arbeitslohn a small
 *   sideline only obliges above the §46 Abs. 2 Nr. 1 EStG Grenze.
 * @property multipleEmployersSimultaneously two or more employments running at
 *   the same time, i.e. Steuerklasse VI on the second wage.
 * @property taxClassCombinationIiiVOrIvWithFactor spouses on III/V or on IV with
 *   Faktorverfahren, where the monthly deduction is only a forecast.
 * @property wageReplacementBenefitsCents Lohnersatzleistungen received in the
 *   year (Arbeitslosen-, Kranken-, Elterngeld). These benefits are themselves
 *   tax-free but raise the rate on all other income through the
 *   Progressionsvorbehalt (§32b EStG), which is why anything *above* 410 € makes
 *   the return mandatory.
 * @property individualAllowanceInElstam a Freibetrag entered as an ELStAM
 *   Lohnsteuerabzugsmerkmal (e.g. high Werbungskosten registered in advance).
 * @property hasRentalIncome Einkünfte aus Vermietung und Verpachtung (§21 EStG).
 *   **Set this only when those Einkünfte — the Überschuss, not the rent received —
 *   actually exceeded [MandatoryFilingCheck.WAGE_REPLACEMENT_THRESHOLD_CENTS].**
 *   The ground is §46 Abs. 2 Nr. 1 EStG, whose entire content is that 410 € Grenze,
 *   but this input carries no amount to apply it to; a flag set for 200 € of rental
 *   profit would report an obligation that does not exist. The boolean was kept
 *   rather than turned into an amount because it is the shape the UI already holds —
 *   so the reason text names the Grenze instead, and the user can check it.
 * @property isPensioner true when [pensionerIncomeCents] should be tested against
 *   the Grundfreibetrag at all.
 * @property pensionerIncomeCents the pensioner's income for the year in cents.
 *   This is compared *raw* against the Grundfreibetrag: the taxable share of the
 *   pension (Rentenfreibetrag, §22 Nr. 1 Satz 3 EStG) and any Werbungskosten or
 *   Sonderausgaben would lower it, so the test errs towards "Pflicht". That is
 *   the safe direction — it tells a borderline pensioner to file, which is what a
 *   Berater would also say.
 *
 *   Zusammenveranlagung is likewise NOT modelled: a jointly assessed couple is
 *   measured against [IncomeTaxTariff.grundfreibetragJointCents], twice the figure
 *   used here, so a married pensioner couple between the two is told "Pflicht"
 *   when they may have none. That is the same conservative direction and it is why
 *   no `jointAssessment` flag was invented for this input — guessing the UI's call
 *   shape would be worse than an over-warning that this KDoc names. Whoever adds
 *   the flag must switch the comparison to the joint figure with it.
 */
data class FilingObligationInput(
    val hasProfitIncome: Boolean = false,
    val multipleEmployersSimultaneously: Boolean = false,
    val taxClassCombinationIiiVOrIvWithFactor: Boolean = false,
    val wageReplacementBenefitsCents: Long = 0L,
    val individualAllowanceInElstam: Boolean = false,
    val hasRentalIncome: Boolean = false,
    val isPensioner: Boolean = false,
    val pensionerIncomeCents: Long = 0L,
)

/**
 * The verdict.
 *
 * @property mandatory true when at least one Pflichtveranlagungsgrund applies;
 *   always equivalent to `reasons.isNotEmpty()`.
 * @property reasons one German sentence per triggering ground, each naming the
 *   ground and why it exists, in the order of the statutory catalogue. Empty when
 *   [mandatory] is false.
 * @property voluntaryNote set only when [mandatory] is false: the Antragsveranlagung
 *   is still open for four years and is usually worth the evening. Null when the
 *   return is mandatory, because "you may file voluntarily" is then misleading.
 */
data class FilingObligation(
    val mandatory: Boolean,
    val reasons: List<String>,
    val voluntaryNote: String?,
)

/** Evaluates [FilingObligationInput] against the Pflichtveranlagung catalogue. */
object MandatoryFilingCheck {

    /**
     * §46 Abs. 2 Nr. 1 EStG: the return becomes mandatory once the income subject
     * to the Progressionsvorbehalt exceeds 410 € — *exceeds*, so exactly 410 €
     * does not trigger it. The off-by-one is the whole content of the threshold.
     *
     * The same provision, and therefore the same 410 €, governs any other income
     * that was not subject to wage withholding — Gewinneinkünfte and Vermietung
     * included. The name reflects the only ground this module can actually measure
     * it against; it is the single home of the figure for all of them, and
     * [DocumentChecklist] interpolates it rather than repeating "410 €".
     */
    const val WAGE_REPLACEMENT_THRESHOLD_CENTS: Long = 41_000L

    /**
     * The Antragsveranlagung window in years. The voluntary assessment itself is
     * §46 Abs. 2 Nr. 8 EStG; the four years are the Festsetzungsfrist of
     * §169 Abs. 2 Satz 1 Nr. 2 AO, counted from the end of the tax year — which
     * is why the deadline is a 31 December and not the filing date.
     */
    const val ANTRAGSVERANLAGUNG_YEARS: Int = 4

    /**
     * Destatis: 13,2 Mio. Steuerpflichtige erhielten eine Erstattung, im
     * Durchschnitt 1.240 €. Held as a named constant so the figure appears once
     * and can be re-verified in one place; it is a statistic, not a legal amount,
     * and must never be presented as an expected result for this user.
     */
    const val AVERAGE_REFUND_CENTS: Long = 124_000L

    /**
     * Collects every applicable Pflichtveranlagungsgrund for [taxYear].
     *
     * The Grundfreibetrag for the pensioner test is read from
     * [TaxYearConstants.forYear], which falls back to the closest tabulated year
     * for years it does not know. The fallback is never silent here: the reason
     * text names the year whose figure was actually used.
     */
    fun evaluate(input: FilingObligationInput, taxYear: Int): FilingObligation {
        val tariff = TaxYearConstants.forYear(taxYear).tariff
        val reasons = mutableListOf<String>()

        if (input.hasProfitIncome) {
            reasons += "Gewinneinkünfte (selbstständige Arbeit, Gewerbebetrieb oder " +
                "Land- und Forstwirtschaft): Auf diese Einkünfte wird keine Steuer an der " +
                "Quelle einbehalten, deshalb ist die Erklärung ohne Aufforderung " +
                "abzugeben (§25 Abs. 3 EStG, §56 EStDV)."
        }

        if (input.multipleEmployersSimultaneously) {
            reasons += "Mehrere Arbeitgeber gleichzeitig: Das zweite Dienstverhältnis wird " +
                "nach Steuerklasse VI ohne Grundfreibetrag und Pauschbeträge abgerechnet; " +
                "erst die Veranlagung führt die Löhne zu einem Jahreseinkommen zusammen " +
                "(§46 Abs. 2 Nr. 2 EStG)."
        }

        if (input.taxClassCombinationIiiVOrIvWithFactor) {
            reasons += "Steuerklassenkombination III/V oder IV mit Faktor: Der monatliche " +
                "Lohnsteuerabzug unterstellt eine bestimmte Einkommensverteilung zwischen " +
                "den Ehegatten; ob sie zutraf, prüft erst die Jahresveranlagung " +
                "(§46 Abs. 2 Nr. 3a EStG)."
        }

        // The Grenze is printed from the constant and nowhere written out as "410 €":
        // a sentence that names the figure twice can end up disagreeing with itself.
        if (input.wageReplacementBenefitsCents > WAGE_REPLACEMENT_THRESHOLD_CENTS) {
            reasons += "Lohnersatzleistungen über der Grenze (Arbeitslosen-, Kranken-, " +
                "Elterngeld): bezogen ${formatEuro(input.wageReplacementBenefitsCents)}, " +
                "Grenze ${formatEuro(WAGE_REPLACEMENT_THRESHOLD_CENTS)}. Die Leistungen " +
                "selbst bleiben steuerfrei, erhöhen über den Progressionsvorbehalt aber " +
                "den Steuersatz auf die übrigen Einkünfte (§32b EStG, " +
                "§46 Abs. 2 Nr. 1 EStG)."
        }

        if (input.individualAllowanceInElstam) {
            reasons += "Individueller Freibetrag in den ELStAM: Ein eingetragener " +
                "Freibetrag mindert die Lohnsteuer schon im Laufe des Jahres, weshalb das " +
                "Finanzamt anschließend prüft, ob er in dieser Höhe zustand " +
                "(§46 Abs. 2 Nr. 4 EStG)."
        }

        // §46 Abs. 2 Nr. 1 EStG obliges only ABOVE the Grenze, and this input has no
        // rental amount to test (see FilingObligationInput.hasRentalIncome). The
        // reason therefore states the Grenze instead of asserting the obligation
        // unconditionally — claiming "Pflicht" for 200 € of rental profit would be a
        // false positive, and those are worse here than a miss.
        if (input.hasRentalIncome) {
            reasons += "Einkünfte aus Vermietung und Verpachtung: Mieteinnahmen unterliegen " +
                "keinem Steuerabzug an der Quelle. Übersteigt der Überschuss — nicht die " +
                "vereinnahmte Miete — ${formatEuro(WAGE_REPLACEMENT_THRESHOLD_CENTS)}, ist " +
                "die Erklärung mit der Anlage V abzugeben (§21 EStG, " +
                "§46 Abs. 2 Nr. 1 EStG); ohne Arbeitslohn folgt die Pflicht aus " +
                "§25 Abs. 3 EStG, §56 EStDV, sobald das Einkommen den Grundfreibetrag " +
                "übersteigt."
        }

        if (input.isPensioner && input.pensionerIncomeCents > tariff.grundfreibetragCents) {
            reasons += buildString {
                append("Rentnerin oder Rentner mit Einkünften über dem Grundfreibetrag: ")
                append(formatEuro(input.pensionerIncomeCents))
                append(" übersteigen den Grundfreibetrag von ")
                append(formatEuro(tariff.grundfreibetragCents))
                append(" (")
                append(tariff.taxYear)
                // §32a explains why tax ARISES; it obliges nobody to file. The duty
                // comes from §25 Abs. 3 EStG / §56 EStDV — the same pair this file
                // already cites for Gewinneinkünfte. Citing the tariff as the source
                // of the obligation would be a wrong § in user-facing legal text.
                append("), damit entsteht Einkommensteuer und die Erklärung ist abzugeben (")
                append(tariff.paragraph)
                append(" für den Grundfreibetrag; die Abgabepflicht selbst folgt aus ")
                append("§25 Abs. 3 EStG, §56 EStDV).")
                if (!TaxRuleTable.isTabulated(taxYear)) {
                    append(" Für ")
                    append(taxYear)
                    append(" sind keine eigenen Tarifwerte hinterlegt — verwendet wurde ")
                    append("der Grundfreibetrag des Jahres ")
                    append(tariff.taxYear)
                    append(".")
                }
            }
        }

        return FilingObligation(
            mandatory = reasons.isNotEmpty(),
            reasons = reasons.toList(),
            voluntaryNote = if (reasons.isEmpty()) voluntaryNote(taxYear) else null,
        )
    }

    /**
     * The message for everyone without an obligation. It carries the deadline
     * because "vier Jahre" is useless without the date it lands on, and the
     * Destatis average because that number is what actually gets people to file.
     *
     * The date is stated with its §108 Abs. 3 AO caveat rather than as a bare
     * 31 December: this module is clock-free and has no calendar, while the
     * FilingDeadlines module resolves the same Antragsveranlagung date and shifts
     * it off a weekend. Two modules printing one deadline differently is how a UI
     * ends up showing 31.12.2028 next to 02.01.2029 — that day really is a Sunday.
     * FilingDeadlines is the authority for the exact date; this sentence only has
     * to avoid contradicting it. The window may also be long gone for an old year,
     * which no clock-free function can know, hence "sofern … noch nicht abgelaufen".
     */
    private fun voluntaryNote(taxYear: Int): String =
        "Keiner der geprüften Pflichtgründe greift — Sie müssen keine Erklärung abgeben. " +
            "Freiwillig lohnt sie sich meist trotzdem: Die Antragsveranlagung ist " +
            "$ANTRAGSVERANLAGUNG_YEARS Jahre rückwirkend möglich, für $taxYear also bis " +
            "zum 31.12.${taxYear + ANTRAGSVERANLAGUNG_YEARS}, sofern diese Frist noch " +
            "nicht abgelaufen ist; fällt der 31.12. auf ein Wochenende oder einen " +
            "Feiertag, endet sie erst am nächsten Werktag (§108 Abs. 3 AO). " +
            "Rechtsgrundlagen: §46 Abs. 2 Nr. 8 EStG und die Festsetzungsfrist des " +
            "§169 Abs. 2 Satz 1 Nr. 2 AO. Nach Angaben des Statistischen Bundesamts " +
            "erhielten 13,2 Millionen Steuerpflichtige eine Erstattung, im Durchschnitt " +
            "${formatEuro(AVERAGE_REFUND_CENTS)} — ein Durchschnitt, keine Zusage."

    /**
     * Formats integer cents as a German-style Euro string, e.g. 41000 → "€410,00".
     *
     * Nothing is rounded: the euro part is the integer quotient and the cent part
     * the exact remainder, so no digit is lost towards either the taxpayer or the
     * Finanzamt. Non-negative input only — every call site is guarded by a strict
     * `>` against a non-negative threshold, or passes a positive constant. A
     * negative amount would come out as "€-.410,00" because of the thousands
     * grouping; that is left unhandled rather than papered over, so this copy stays
     * character-identical to the one in [RulesEngine].
     *
     * Duplicated from [RulesEngine]'s private helper rather than shared: the tax
     * package has no formatting module, and a public formatter would invite the
     * UI to bypass strings.xml for numbers it should format itself.
     */
    private fun formatEuro(cents: Long): String {
        val euros = cents / 100
        val rem = (cents % 100).toInt()
        val eurosStr = euros.toString()
            .reversed()
            .chunked(3)
            .joinToString(".")
            .reversed()
        return "€%s,%02d".format(eurosStr, rem)
    }
}
