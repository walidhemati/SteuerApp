package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.model.DeductionCategory

/**
 * Versioned, year-keyed table of German income-tax rules.
 *
 * Rules are grouped by assessment year so future years can be added without
 * touching prior years. Numeric anchors are only marked [TaxRule.verified] when
 * they were checked against a primary source (EStG on gesetze-im-internet.de or
 * a BMF publication); unverified entries carry a TODO in their [TaxRule.sourceNote]
 * and MUST be re-checked against the primary source for the relevant tax year
 * before being used in a filing.
 *
 * When adding a year, also add it to [knownYears] — [rulesFor] falls back to the
 * closest tabulated year, and callers use [isTabulated] to warn the user that
 * the figures are not the ones enacted for their year.
 */
object TaxRuleTable {

    /** Set of tax years for which an explicit, curated rule set exists. */
    val knownYears: Set<Int> = setOf(2025, 2026)

    /** True when [taxYear] has its own curated rule set (no fallback needed). */
    fun isTabulated(taxYear: Int): Boolean = taxYear in knownYears

    /**
     * The year whose rules [rulesFor] will actually return for [taxYear]. Equals
     * [taxYear] when tabulated, otherwise the closest tabulated year (ties go to
     * the later year). Callers should surface a warning whenever this differs
     * from the requested year.
     */
    fun effectiveYear(taxYear: Int): Int =
        if (isTabulated(taxYear)) taxYear
        // Closest tabulated year; on a tie prefer the later one.
        else knownYears.sortedWith(
            compareBy<Int> { kotlin.math.abs(it - taxYear) }.thenByDescending { it },
        ).first()

    /**
     * Rules for the given [taxYear], falling back to the closest tabulated year
     * when [taxYear] is not curated. The fallback is deliberately explicit rather
     * than silent: check [isTabulated] and warn the user, because rates do change
     * between years (the Entfernungspauschale changed for 2026, for example).
     */
    fun rulesFor(taxYear: Int): List<TaxRule> = when (effectiveYear(taxYear)) {
        2025 -> RULES_2025
        2026 -> RULES_2026
        else -> RULES_2026
    }

    /**
     * Curated 2025 rule set. Verified anchors (from primary EStG/BMF sources):
     *  - Arbeitnehmer-Pauschbetrag €1.230 (§9a EStG) — the lump-sum ALTERNATIVE,
     *    never the norm of an individual receipt; that is "werbungskosten_generic"
     *    (§9 Abs. 1 EStG), which is what the classifier cites per receipt.
     *  - Handwerkerleistungen 20 % bis €1.200 (§35a Abs. 3 EStG)
     *  - haushaltsnahe Dienstleistungen 20 % bis €4.000 (§35a Abs. 2 EStG)
     *  - Entfernungspauschale 30 ct (km 1–20) / 38 ct (ab km 21) (§9 Abs. 1 Nr. 4 EStG)
     */
    val RULES_2025: List<TaxRule> = listOf(
        TaxRule(
            taxYear = 2025,
            id = "arbeitnehmer_pauschbetrag",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§9a EStG",
            description = "Arbeitnehmer-Pauschbetrag (Werbungskosten-Pauschale). " +
                "Wird automatisch gewährt, wenn die tatsächlichen Werbungskosten " +
                "niedriger sind.",
            capCents = 123000L, // €1.230,00
            ratePercent = null,
            isFlatAllowance = true,
            verified = true,
            sourceNote = "BMF LStH 2025; §9a EStG.",
        ),
        TaxRule(
            taxYear = 2025,
            id = "werbungskosten_generic",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§9 Abs. 1 EStG",
            description = "Werbungskosten: Aufwendungen zur Erwerbung, Sicherung und " +
                "Erhaltung der Einnahmen (Arbeitsmittel, Fachliteratur, Fortbildung, " +
                "Beiträge zu Berufsverbänden, Reisekosten, Bewerbungskosten). " +
                "Einzeln nachzuweisen; wirken sich nur aus, soweit sie den " +
                "Arbeitnehmer-Pauschbetrag übersteigen.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__9.html. Dies ist " +
                "die Norm für den EINZELNEN Beleg. §9a EStG ist nur die " +
                "Pauschbetrags-Alternative zum Einzelnachweis und darf nicht als " +
                "Fundstelle eines einzelnen Arbeitsmittels zitiert werden.",
        ),
        TaxRule(
            taxYear = 2025,
            id = "handwerkerleistungen_35a3",
            category = DeductionCategory.HANDWERKERLEISTUNGEN,
            paragraph = "§35a Abs. 3 EStG",
            description = "Handwerkerleistungen: 20 % der Arbeitskosten (nicht Material), " +
                "höchstens €1.200 Steuerermäßigung pro Jahr.",
            capCents = 120000L, // €1.200,00 Höchstbetrag der Steuerermäßigung
            ratePercent = 20,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__35a.html. " +
                "Nur Arbeitskosten sind begünstigt — Material, Ersatzteile und " +
                "Baustoffe sind ausdrücklich ausgenommen und müssen auf der Rechnung " +
                "getrennt ausgewiesen sein. Unbare Zahlung (Überweisung, keine " +
                "Barzahlung) ist Voraussetzung.",
        ),
        TaxRule(
            taxYear = 2025,
            id = "haushaltsnahe_35a2",
            category = DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
            paragraph = "§35a Abs. 2 EStG",
            description = "Haushaltsnahe Dienstleistungen: 20 % der Aufwendungen, " +
                "höchstens €4.000 Steuerermäßigung pro Jahr.",
            capCents = 400000L, // €4.000,00 Höchstbetrag der Steuerermäßigung
            ratePercent = 20,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__35a.html.",
        ),
        TaxRule(
            taxYear = 2025,
            id = "entfernungspauschale",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§9 Abs. 1 Nr. 4 EStG",
            description = "Entfernungspauschale (Pendlerpauschale) für Wege zwischen " +
                "Wohnung und erster Tätigkeitsstätte: 0,30 € je km für die ersten " +
                "20 km, 0,38 € je km ab dem 21. km. Es zählt die einfache Entfernung.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "§9 Abs. 1 Nr. 4 EStG (Fassung für 2025). Die App berechnet " +
                "den Betrag nicht selbst, da keine Pendel-Entfernung erfasst wird; " +
                "die Sätze sind hier nur als geprüfte Referenz hinterlegt.",
            kmRates = listOf(
                KmRate(fromKm = 1, toKm = 20, centsPerKm = 30),
                KmRate(fromKm = 21, toKm = null, centsPerKm = 38),
            ),
        ),
        TaxRule(
            taxYear = 2025,
            id = "sonderausgaben_generic",
            category = DeductionCategory.SONDERAUSGABEN,
            paragraph = "§10 EStG",
            description = "Sonderausgaben (z. B. bestimmte Versicherungen, Spenden, " +
                "Kirchensteuer). Verschiedene Einzelregelungen und Höchstbeträge.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = false,
            sourceNote = "Informativ. Einzelne Höchstbeträge/Voraussetzungen sind " +
                "je Sonderausgaben-Art gegen §10 EStG und BMF zu prüfen.",
        ),
        TaxRule(
            taxYear = 2025,
            id = "aussergewoehnliche_belastungen_generic",
            category = DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN,
            paragraph = "§33 EStG",
            description = "Außergewöhnliche Belastungen (z. B. Krankheitskosten). " +
                "Abzug erst oberhalb der zumutbaren Belastung.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__33.html. Die " +
                "zumutbare Belastung wird von [ZumutbareBelastung] nach der " +
                "gestaffelten Tabelle des §33 Abs. 3 EStG berechnet, sobald " +
                "Einkünfte, Familienstand und Kinderzahl im Steuerprofil stehen; " +
                "ohne diese Angaben bleibt der Betrag ungekürzt und die UI sagt das.",
        ),
        TaxRule(
            taxYear = 2025,
            id = "homeoffice_tagespauschale",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§4 Abs. 5 Satz 1 Nr. 6c i. V. m. §9 Abs. 5 EStG",
            description = "Homeoffice-Tagespauschale: 6 € für jeden Kalendertag, an dem " +
                "die berufliche Tätigkeit überwiegend in der häuslichen Wohnung " +
                "ausgeübt und keine erste Tätigkeitsstätte aufgesucht wird, " +
                "höchstens 1.260 € im Kalenderjahr (das entspricht 210 Tagen).",
            capCents = 126000L, // €1.260,00 Jahreshöchstbetrag
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__4.html " +
                "(§4 Abs. 5 Satz 1 Nr. 6c EStG); für Arbeitnehmer über §9 Abs. 5 EStG " +
                "anwendbar. Für denselben Tag nicht zusammen mit der " +
                "Entfernungspauschale ansetzbar — die Summe aus Pendel- und " +
                "Homeoffice-Tagen muss plausibel bleiben.",
            perDayCents = 600L, // €6,00 je Tag
        ),
        TaxRule(
            taxYear = 2025,
            id = "kirchensteuer_sonderausgabe",
            category = DeductionCategory.SONDERAUSGABEN,
            paragraph = "§10 Abs. 1 Nr. 4 EStG",
            description = "Gezahlte Kirchensteuer ist in vollem Umfang als Sonderausgabe " +
                "abziehbar, gemindert um im selben Jahr erstattete Kirchensteuer. " +
                "Der Satz beträgt 8 % (Bayern, Baden-Württemberg) bzw. 9 % der " +
                "festgesetzten Einkommensteuer.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__10.html. Der Satz " +
                "selbst ist Landesrecht (Kirchensteuergesetze der Länder), nicht EStG. " +
                "Die App summiert die Kirchensteuer NICHT in die Sonderausgaben — dafür " +
                "wäre die tatsächliche Jahreszahlung nötig; sie erscheint nur als " +
                "Annexsteuer in der Steuerlast-Schätzung. Beides zu tun wäre eine " +
                "Doppelzählung.",
        ),
    )

    /**
     * Curated 2026 rule set. Differences from 2025:
     *  - Entfernungspauschale: 38 ct **ab dem ersten Kilometer** (§9 Abs. 1 Satz 3
     *    EStG, in Kraft seit 01.01.2026) — the two-tier 30/38 split is gone.
     *  - Gewerkschaftsbeiträge are deductible *in addition to* the
     *    Arbeitnehmer-Pauschbetrag when there are no other Werbungskosten.
     *  - Arbeitnehmer-Pauschbetrag unchanged at €1.230. A rise to roughly €1.430
     *    was announced in July 2026 but is not enacted; do not encode it until it is.
     */
    val RULES_2026: List<TaxRule> = listOf(
        TaxRule(
            taxYear = 2026,
            id = "arbeitnehmer_pauschbetrag",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§9a EStG",
            description = "Arbeitnehmer-Pauschbetrag (Werbungskosten-Pauschale). " +
                "Wird automatisch gewährt, wenn die tatsächlichen Werbungskosten " +
                "niedriger sind.",
            capCents = 123000L, // €1.230,00 — unverändert gegenüber 2025
            ratePercent = null,
            isFlatAllowance = true,
            verified = true,
            sourceNote = "§9a EStG. Eine Erhöhung auf rund €1.430 wurde im Juli 2026 " +
                "angekündigt, ist aber noch nicht in Kraft — daher weiterhin €1.230.",
        ),
        TaxRule(
            taxYear = 2026,
            id = "werbungskosten_generic",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§9 Abs. 1 EStG",
            description = "Werbungskosten: Aufwendungen zur Erwerbung, Sicherung und " +
                "Erhaltung der Einnahmen (Arbeitsmittel, Fachliteratur, Fortbildung, " +
                "Beiträge zu Berufsverbänden, Reisekosten, Bewerbungskosten). " +
                "Einzeln nachzuweisen; wirken sich nur aus, soweit sie den " +
                "Arbeitnehmer-Pauschbetrag übersteigen.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__9.html. Dies ist " +
                "die Norm für den EINZELNEN Beleg. §9a EStG ist nur die " +
                "Pauschbetrags-Alternative zum Einzelnachweis und darf nicht als " +
                "Fundstelle eines einzelnen Arbeitsmittels zitiert werden.",
        ),
        TaxRule(
            taxYear = 2026,
            id = "gewerkschaftsbeitraege_zusatz",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§9 EStG",
            description = "Gewerkschaftsbeiträge sind ab 2026 zusätzlich zum " +
                "Arbeitnehmer-Pauschbetrag abziehbar, wenn keine weiteren " +
                "Werbungskosten geltend gemacht werden.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "Neuregelung ab 01.01.2026. Die Zusätzlichkeit ist " +
                "rechnerisch umgesetzt: der im Steuerprofil erfasste Jahresbeitrag " +
                "bleibt aus dem Vergleich mit dem Arbeitnehmer-Pauschbetrag " +
                "herausgerechnet und wird auf das Ergebnis addiert. Für 2025 zählt " +
                "der Beitrag dagegen als gewöhnliche Werbungskosten in den Vergleich " +
                "hinein.",
        ),
        TaxRule(
            taxYear = 2026,
            id = "handwerkerleistungen_35a3",
            category = DeductionCategory.HANDWERKERLEISTUNGEN,
            paragraph = "§35a Abs. 3 EStG",
            description = "Handwerkerleistungen: 20 % der Arbeitskosten (nicht Material), " +
                "höchstens €1.200 Steuerermäßigung pro Jahr.",
            capCents = 120000L,
            ratePercent = 20,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__35a.html. " +
                "Nur Arbeitskosten sind begünstigt — Material, Ersatzteile und " +
                "Baustoffe sind ausdrücklich ausgenommen und müssen auf der Rechnung " +
                "getrennt ausgewiesen sein. Unbare Zahlung ist Voraussetzung.",
        ),
        TaxRule(
            taxYear = 2026,
            id = "haushaltsnahe_35a2",
            category = DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
            paragraph = "§35a Abs. 2 EStG",
            description = "Haushaltsnahe Dienstleistungen: 20 % der Aufwendungen, " +
                "höchstens €4.000 Steuerermäßigung pro Jahr.",
            capCents = 400000L,
            ratePercent = 20,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__35a.html.",
        ),
        TaxRule(
            taxYear = 2026,
            id = "entfernungspauschale",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§9 Abs. 1 Satz 3 EStG",
            description = "Entfernungspauschale (Pendlerpauschale) für Wege zwischen " +
                "Wohnung und erster Tätigkeitsstätte: 0,38 € je km ab dem ersten " +
                "Kilometer. Es zählt die einfache Entfernung.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "Erhöhung auf 38 ct ab dem 1. km zum 01.01.2026 " +
                "(§9 Abs. 1 Satz 3 EStG). Die App berechnet den Betrag nicht selbst, " +
                "da keine Pendel-Entfernung erfasst wird; die Sätze sind hier nur " +
                "als geprüfte Referenz hinterlegt.",
            kmRates = listOf(
                KmRate(fromKm = 1, toKm = null, centsPerKm = 38),
            ),
        ),
        TaxRule(
            taxYear = 2026,
            id = "sonderausgaben_generic",
            category = DeductionCategory.SONDERAUSGABEN,
            paragraph = "§10 EStG",
            description = "Sonderausgaben (z. B. bestimmte Versicherungen, Spenden, " +
                "Kirchensteuer). Verschiedene Einzelregelungen und Höchstbeträge.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = false,
            sourceNote = "Informativ. Einzelne Höchstbeträge/Voraussetzungen sind " +
                "je Sonderausgaben-Art gegen §10 EStG und BMF zu prüfen.",
        ),
        TaxRule(
            taxYear = 2026,
            id = "aussergewoehnliche_belastungen_generic",
            category = DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN,
            paragraph = "§33 EStG",
            description = "Außergewöhnliche Belastungen (z. B. Krankheitskosten). " +
                "Abzug erst oberhalb der zumutbaren Belastung.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__33.html. Die " +
                "zumutbare Belastung wird von [ZumutbareBelastung] nach der " +
                "gestaffelten Tabelle des §33 Abs. 3 EStG berechnet, sobald " +
                "Einkünfte, Familienstand und Kinderzahl im Steuerprofil stehen; " +
                "ohne diese Angaben bleibt der Betrag ungekürzt und die UI sagt das.",
        ),
        TaxRule(
            taxYear = 2026,
            id = "homeoffice_tagespauschale",
            category = DeductionCategory.WERBUNGSKOSTEN,
            paragraph = "§4 Abs. 5 Satz 1 Nr. 6c i. V. m. §9 Abs. 5 EStG",
            description = "Homeoffice-Tagespauschale: 6 € für jeden Kalendertag, an dem " +
                "die berufliche Tätigkeit überwiegend in der häuslichen Wohnung " +
                "ausgeübt und keine erste Tätigkeitsstätte aufgesucht wird, " +
                "höchstens 1.260 € im Kalenderjahr (das entspricht 210 Tagen).",
            capCents = 126000L,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__4.html " +
                "(§4 Abs. 5 Satz 1 Nr. 6c EStG); für Arbeitnehmer über §9 Abs. 5 EStG " +
                "anwendbar. Vom Steueränderungsgesetz 2025 unberührt — anders als die " +
                "Entfernungspauschale bleibt die Tagespauschale 2026 bei 6 €/1.260 €.",
            perDayCents = 600L,
        ),
        TaxRule(
            taxYear = 2026,
            id = "kirchensteuer_sonderausgabe",
            category = DeductionCategory.SONDERAUSGABEN,
            paragraph = "§10 Abs. 1 Nr. 4 EStG",
            description = "Gezahlte Kirchensteuer ist in vollem Umfang als Sonderausgabe " +
                "abziehbar, gemindert um im selben Jahr erstattete Kirchensteuer. " +
                "Der Satz beträgt 8 % (Bayern, Baden-Württemberg) bzw. 9 % der " +
                "festgesetzten Einkommensteuer.",
            capCents = null,
            ratePercent = null,
            isFlatAllowance = false,
            verified = true,
            sourceNote = "https://www.gesetze-im-internet.de/estg/__10.html. Der Satz " +
                "selbst ist Landesrecht (Kirchensteuergesetze der Länder), nicht EStG. " +
                "Die App summiert die Kirchensteuer NICHT in die Sonderausgaben — dafür " +
                "wäre die tatsächliche Jahreszahlung nötig; sie erscheint nur als " +
                "Annexsteuer in der Steuerlast-Schätzung. Beides zu tun wäre eine " +
                "Doppelzählung.",
        ),
    )
}
