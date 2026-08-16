package de.hemati.steuerapp.pdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.ReceiptEntity
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.TaxEffect
import de.hemati.steuerapp.data.model.VerdictSource
import de.hemati.steuerapp.tax.CategoryTotal
import de.hemati.steuerapp.tax.FilingDeadlines
import de.hemati.steuerapp.tax.HouseholdBracket
import de.hemati.steuerapp.tax.RulesEngine
import de.hemati.steuerapp.tax.TaxRuleTable
import de.hemati.steuerapp.tax.TaxReturnSummary
import de.hemati.steuerapp.tax.TaxYearConstants
import java.io.File
import java.io.FileOutputStream

/**
 * Renders a categorised German income-tax overview PDF for **personal use** from
 * a [TaxReturnSummary], the stored receipts and the [TaxProfileEntity].
 *
 * The document is produced with Android's built-in [android.graphics.pdf.PdfDocument]
 * (no third-party library). Text is laid out on plain [Canvas] with manual line
 * advancing and a small pagination helper ([PdfWriter]) — StaticLayout is avoided
 * to keep the renderer dependency-free and deterministic.
 *
 * Structure:
 *  - Overview part: header, profile summary, per-category totals table (with the
 *    applied §/rate/cap and the capped result), the receipt-free Werbungskosten
 *    components (Entfernungspauschale, Homeoffice-Tagespauschale,
 *    Gewerkschaftsbeitrag), the Werbungskosten-vs-Arbeitnehmer-Pauschbetrag
 *    comparison + "lohnt sich" flag, the estimated euro saving, the §33 zumutbare
 *    Belastung, the Mein-ELSTER hand-off section (per category: Anlage target,
 *    hint, amount to enter), the Abgabefristen and a disclaimer. This part no
 *    longer fits on a single page and is not meant to: [PdfWriter] opens a further
 *    page whenever the next block would cross the bottom margin, so blocks are
 *    added by writing them, never by budgeting them against a page height.
 *  - Following pages: the full per-receipt list.
 *
 * The two raw totals — deduction from taxable income and §35a tax credit — stay
 * visually and textually separate, with the standing explanation that they are
 * not addable. The estimated saving further down is the ONE place where two
 * figures are summed, and only because the tariff has converted both of them into
 * euros of tax; the text says exactly that where the sum is printed, so no reader
 * can carry the addition back up to the raw sums.
 *
 * This is NOT tax advice and produces NO official filing — it is a preparation
 * aid; the user transfers the values into their own Mein ELSTER.
 */
class TaxReturnPdfGenerator {

    /**
     * Generates the overview PDF for [summary] and writes it to
     * `filesDir/exports/steuererklaerung_{taxYear}.pdf`, returning the [File].
     *
     * @param receipts all stored receipts; only those of the summary's tax year
     *   are listed on the per-receipt pages.
     * @param profile the user's tax profile (may be null → shown as "nicht gesetzt").
     */
    fun generate(
        context: Context,
        summary: TaxReturnSummary,
        receipts: List<ReceiptEntity>,
        profile: TaxProfileEntity?,
    ): File {
        val doc = PdfDocument()
        val w = PdfWriter(doc)
        w.newPage()

        // ---------------- Header ----------------
        w.text(
            "Einkommensteuer ${summary.taxYear} — Zusammenstellung (persönliche Nutzung)",
            H1,
        )
        w.gap(4f)
        w.text(
            "Vorbereitungshilfe — keine amtliche Übermittlung. Erstellt am " +
                nowStamp() + ".",
            SMALL,
        )
        w.rule()
        w.gap(6f)

        // ---------------- Profile summary ----------------
        w.text("Steuerprofil", H2)
        if (profile == null) {
            w.text("Kein Steuerprofil gesetzt.", BODY, indent = 12f)
        } else {
            w.text("Steuerklasse: ${romanNumeral(profile.steuerklasse)}", BODY, indent = 12f)
            w.text("Art: ${taxpayerLabel(profile.taxpayerType)}", BODY, indent = 12f)
            w.text("Familienstand: ${maritalLabel(profile.maritalStatus)}", BODY, indent = 12f)
        }
        w.gap(8f)

        // The year's rule table, resolved once. Every § and every statutory amount
        // printed below is read off it instead of being written into this renderer,
        // so the document cannot cite a figure other than the one the engine applied.
        val yearRules = TaxRuleTable.rulesFor(summary.taxYear)

        // ---------------- Per-category totals table ----------------
        w.text("Zusammenfassung nach Kategorie", H2)
        w.gap(2f)
        w.tableRow(
            listOf("Kategorie", "Belege", "Summe", "Regel / Satz / Höchstbetrag", "Anrechenbar"),
            listOf(150f, 45f, 80f, 180f, 90f),
            BOLD_SMALL,
        )
        w.thinRule()
        var anyRow = false
        for (total in summary.perCategory.values) {
            anyRow = true
            val rule = total.appliedRule
            val ruleCell = buildString {
                append(rule?.paragraph ?: "—")
                if (rule?.ratePercent != null) append(" · ${rule.ratePercent}%")
                if (rule?.capCents != null) append(" · max ${euro(rule.capCents)}")
            }
            w.tableRow(
                listOf(
                    total.category.displayName,
                    total.receiptCount.toString(),
                    euro(total.rawSumCents),
                    ruleCell,
                    euro(total.deductibleCents),
                ),
                listOf(150f, 45f, 80f, 180f, 90f),
                SMALL,
            )
            // Wrapped note beneath the row.
            if (total.note.isNotBlank()) {
                w.wrapped(total.note, TINY, indent = 12f, maxWidth = contentWidth() - 12f)
            }
            w.gap(2f)
        }
        if (!anyRow) {
            w.text("Keine abzugsfähigen Belege für ${summary.taxYear} erfasst.", BODY, indent = 12f)
        }
        w.thinRule()
        // Two separate totals — income deductions and §35a tax credits are
        // different units and must not be presented as one sum.
        w.tableRow(
            listOf("Abzug vom Einkommen", "", "", "", euro(summary.totalIncomeDeductionCents)),
            listOf(150f, 45f, 80f, 180f, 90f),
            BOLD_SMALL,
        )
        if (summary.totalTaxCreditCents > 0L) {
            w.tableRow(
                listOf(
                    "Steuerermäßigung (§35a)", "", "", "",
                    euro(summary.totalTaxCreditCents),
                ),
                listOf(150f, 45f, 80f, 180f, 90f),
                BOLD_SMALL,
            )
        }
        // The three receipt-free Werbungskosten components, each on its own "davon"
        // row. They are broken out rather than folded into the category note because
        // a reader checking the Werbungskosten figure must be able to reconstruct it:
        // these three plus the individual receipts ARE the figure.
        if (summary.commuteAllowanceCents > 0L) {
            w.tableRow(
                listOf(
                    "davon Entfernungspauschale", "", "", "",
                    euro(summary.commuteAllowanceCents),
                ),
                listOf(150f, 45f, 80f, 180f, 90f),
                SMALL,
            )
        }
        if (summary.homeOfficeAllowanceCents > 0L) {
            w.tableRow(
                listOf(
                    "davon Homeoffice-Tagespauschale", "", "", "",
                    euro(summary.homeOfficeAllowanceCents),
                ),
                listOf(150f, 45f, 80f, 180f, 90f),
                SMALL,
            )
            // §, Tagessatz and Jahreshöchstbetrag all come off the rule the engine
            // multiplied, so the note cannot drift from the amount in the row above it.
            val homeOfficeNote = yearRules.firstOrNull { it.perDayCents != null }?.let { rule ->
                buildString {
                    append(rule.paragraph)
                    append(" — ")
                    rule.perDayCents?.let {
                        append(euro(it))
                        append(" je Kalendertag")
                    }
                    profile?.homeOfficeDaysPerYear?.let {
                        append(" × ")
                        append(it)
                        append(" Tage")
                    }
                    rule.capCents?.let {
                        append(", höchstens ")
                        append(euro(it))
                        append(" im Jahr")
                    }
                    append(
                        ". Für denselben Kalendertag ist neben der Tagespauschale keine " +
                            "Entfernungspauschale ansetzbar.",
                    )
                }
            }
            if (homeOfficeNote != null) {
                w.wrapped(homeOfficeNote, TINY, indent = 12f, maxWidth = contentWidth() - 12f)
            }
        }
        if (summary.unionDuesCents > 0L) {
            w.tableRow(
                listOf(
                    "davon Gewerkschaftsbeitrag", "", "", "",
                    euro(summary.unionDuesCents),
                ),
                listOf(150f, 45f, 80f, 180f, 90f),
                SMALL,
            )
            w.wrapped(
                buildString {
                    // From 2026 the dues have their own rule; for 2025 they are ordinary
                    // Werbungskosten and the general norm — which names Beiträge zu
                    // Berufsverbänden — is the correct citation.
                    append(
                        yearRules.firstOrNull { it.id == UNION_DUES_RULE_ID }?.paragraph
                            ?: WERBUNGSKOSTEN_PARAGRAPH,
                    )
                    append(" — Beiträge zu Berufsverbänden und Gewerkschaften.")
                    if (summary.unionDuesAdditionalToPauschbetrag) {
                        append(
                            " Ab 2026 zusätzlich zum Arbeitnehmer-Pauschbetrag abziehbar: " +
                                "der Beitrag bleibt aus dem Vergleich mit dem Pauschbetrag " +
                                "heraus und wird auf das Ergebnis addiert.",
                        )
                    }
                },
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        w.gap(2f)
        w.wrapped(
            "Die beiden Summen sind nicht addierbar: der Einkommensabzug senkt das zu " +
                "versteuernde Einkommen (Ersparnis = Betrag × persönlicher Steuersatz), " +
                "die Steuerermäßigung senkt die Steuer unmittelbar.",
            TINY,
            indent = 12f,
            maxWidth = contentWidth() - 12f,
        )
        if (summary.commuteAllowanceCents <= 0L) {
            w.wrapped(
                "Keine Entfernungspauschale berücksichtigt – Pendelstrecke und Arbeitstage " +
                    "sind im Steuerprofil nicht erfasst. Für Arbeitnehmer ist das meist der " +
                    "größte Abzugsposten.",
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        if (summary.commuteMayHitPublicTransportCap) {
            w.wrapped(
                "Die Entfernungspauschale übersteigt €4.500. Dieser Höchstbetrag gilt, wenn " +
                    "NICHT der eigene oder ein Firmenwagen genutzt wird " +
                    "(§9 Abs. 1 Nr. 4 EStG) – bitte selbst prüfen.",
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        // Red, because it says one of the two Pauschalen printed above is too high:
        // only one of them may be claimed per calendar day, so day counts adding up to
        // more than a working year mean the same days were counted twice.
        if (summary.commuteAndHomeOfficeImplausible) {
            w.wrapped(
                "Pendeltage und Homeoffice-Tage ergeben zusammen mehr als " +
                    "${RulesEngine.PLAUSIBLE_WORK_DAYS} Tage und damit mehr als ein " +
                    "plausibles Arbeitsjahr. Für denselben Kalendertag darf nur eine der " +
                    "beiden Pauschalen angesetzt werden – die Tagesangaben im Steuerprofil " +
                    "bitte prüfen.",
                TINY_WARN,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        // The §35a upper-bound warning stays red and stays conditional. Red because it
        // is the one figure here a reader could otherwise copy into ELSTER as if it
        // were a filing amount; conditional because once every §35a receipt carries its
        // Arbeitskosten the credit is exact, and a warning that is always on is a
        // warning the eye learns to skip.
        if (summary.taxCreditsAssumeFullInvoiceIsLabour) {
            w.wrapped(
                "§35a wurde auf den vollen Rechnungsbetrag gerechnet und ist daher eine " +
                    "Obergrenze. Begünstigt sind nur die Arbeitskosten – der Materialanteil " +
                    "ist herauszurechnen.",
                TINY_WARN,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        if (summary.labourCostReceiptCount > 0) {
            // Counted over the TAX_CREDIT categories rather than over the §35a ones by
            // name, so a future third §35a category is included automatically.
            val creditReceiptCount = summary.perCategory.values
                .filter { it.effect == TaxEffect.TAX_CREDIT }
                .sumOf { it.receiptCount }
            w.wrapped(
                "Bei ${summary.labourCostReceiptCount} von $creditReceiptCount " +
                    "§35a-Belegen sind die Arbeitskosten getrennt ausgewiesen; für diese " +
                    "Belege wurde die Ermäßigung auf die Arbeitskosten und nicht auf den " +
                    "Rechnungsbetrag gerechnet.",
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        // Also red, and for the same reason: an asset over the §6 Abs. 2 limit deducted
        // in one year overstates the Werbungskosten printed above.
        if (summary.gwgOverLimitCount > 0) {
            w.wrapped(
                "${summary.gwgOverLimitCount} Werbungskosten-Beleg(e) liegen netto über " +
                    euro(TaxYearConstants.forYear(summary.taxYear).gwgNetLimitCents) +
                    " (§6 Abs. 2 EStG, geringwertige Wirtschaftsgüter). Darüber sind " +
                    "Arbeitsmittel grundsätzlich über die betriebsgewöhnliche Nutzungsdauer " +
                    "abzuschreiben (§7 EStG) und nicht in einem Jahr in voller Höhe " +
                    "abzuziehen. Ausnahme: für Computerhardware und Software erkennt die " +
                    "Finanzverwaltung eine Nutzungsdauer von einem Jahr an, sodass sie im " +
                    "Jahr der Anschaffung voll abziehbar bleiben.",
                TINY_WARN,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        if (!summary.ruleYearIsExact) {
            w.wrapped(
                "Für ${summary.taxYear} liegen keine geprüften Regeln vor. Angewendet " +
                    "wurden die Regeln für ${summary.ruleYearUsed} – die Beträge sind " +
                    "nur Anhaltspunkte.",
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        w.gap(8f)

        // ---------------- Pauschbetrag comparison ----------------
        w.text("Vergleich Werbungskosten ↔ Arbeitnehmer-Pauschbetrag", H2)
        val pauschRule = yearRules.firstOrNull { it.isFlatAllowance }
        val pauschCents = pauschRule?.capCents ?: 0L
        // The figure the engine actually weighed — receipts PLUS the commute and
        // home-office allowances. Printing the receipts-only sum here produced the
        // flat contradiction "0,00 € exceeds the 1.230 € Pauschbetrag" for any user
        // whose Werbungskosten come from the profile rather than from receipts.
        w.text(
            "Werbungskosten im Vergleich: ${euro(summary.itemisedWerbungskostenCents)}  ·  " +
                "Arbeitnehmer-Pauschbetrag (${pauschRule?.paragraph ?: "§9a EStG"}): " +
                euro(pauschCents),
            BODY,
            indent = 12f,
        )
        if (summary.worthItemizing) {
            w.text(
                "→ Einzelaufstellung lohnt sich (übersteigt den Pauschbetrag).",
                BODY_ACCENT,
                indent = 12f,
            )
        } else {
            w.text(
                "→ Einzelaufstellung lohnt sich NICHT; der Pauschbetrag von " +
                    euro(pauschCents) + " wird automatisch gewährt.",
                BODY,
                indent = 12f,
            )
        }
        w.gap(8f)

        // ---------------- Estimated euro saving ----------------
        // This block is printed in BOTH directions and is never skipped. A reader who
        // simply does not find a euro figure concludes there was none to be had, which
        // is a far more comforting statement than "the income is missing from the
        // profile" — a number the reader cannot see is worse than a stated absence.
        w.keepTogether(6 * LINE)
        w.text("Geschätzte Steuerersparnis", H2)
        val totalSaving = summary.estimatedTotalSavingCents
        if (totalSaving == null) {
            w.wrapped(
                "Keine Euro-Schätzung möglich, weil das zu versteuernde Einkommen im " +
                    "Steuerprofil nicht erfasst ist und sich ohne es weder der " +
                    "Grenzsteuersatz noch die Ersparnis aus dem Einkommensabzug berechnen " +
                    "lässt.",
                BODY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        } else {
            // The total is built as income-tax saving + §35a credit, so a non-null total
            // implies a non-null income-tax part. The elvis is there only so a
            // hand-assembled summary cannot crash the export, never as a real branch.
            w.text(
                "Ersparnis aus dem Einkommensabzug: " +
                    euro(summary.estimatedIncomeTaxSavingCents ?: 0L),
                BODY,
                indent = 12f,
            )
            w.wrapped(
                "Gerechnet auf " + euro(summary.additionalIncomeDeductionCents) +
                    " zusätzlichen Abzug: nur der Teil über dem Arbeitnehmer-Pauschbetrag " +
                    "wirkt, denn der Pauschbetrag wird ohnehin gewährt. Ermittelt durch " +
                    "zweimalige Anwendung des Tarifs (§32a EStG) einschließlich " +
                    "Solidaritätszuschlag und Kirchensteuer, nicht durch Multiplikation mit " +
                    "dem Grenzsteuersatz.",
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
            w.text(
                "Steuerermäßigung §35a: " + euro(summary.totalTaxCreditCents),
                BODY,
                indent = 12f,
            )
            w.text(
                "Geschätzte Gesamtersparnis: " + euro(totalSaving),
                BODY_ACCENT,
                indent = 12f,
            )
            // The one addition in this document, and the sentence that keeps it from
            // licensing the addition the invariant forbids.
            w.wrapped(
                "Diese beiden Beträge DÜRFEN addiert werden, weil beide bereits Euro an " +
                    "Steuer sind: die Ersparnis aus dem Einkommensabzug ist über den Tarif " +
                    "in Steuer umgerechnet, die §35a-Ermäßigung mindert die Steuer " +
                    "unmittelbar. Für die Rohsummen weiter oben – „Abzug vom Einkommen“ und " +
                    "„Steuerermäßigung (§35a)“ – gilt das ausdrücklich NICHT; sie bleiben " +
                    "verschiedene Einheiten und dürfen nicht addiert werden.",
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
            summary.burdenWithoutDeductions?.let { burden ->
                w.text(
                    "Grenzsteuersatz " + percent(burden.marginalRateBasisPoints) +
                        "  ·  Durchschnittssteuersatz " +
                        percent(burden.averageRateBasisPoints),
                    BODY,
                    indent = 12f,
                )
                w.wrapped(
                    "Beide Sätze beziehen sich auf das im Steuerprofil erfasste zu " +
                        "versteuernde Einkommen VOR den zusätzlichen Abzügen; der " +
                        "Durchschnittssatz ist die Einkommensteuer allein (§32a EStG), ohne " +
                        "Solidaritätszuschlag und Kirchensteuer.",
                    TINY,
                    indent = 12f,
                    maxWidth = contentWidth() - 12f,
                )
            }
            // A bare "0,00 €" reads like a defect rather than an answer, so the zero is
            // explained — and its two causes are told apart from the data instead of
            // being left to the reader: nothing to deduct beyond the Pauschbetrag, or an
            // income the tariff does not tax.
            if (totalSaving == 0L) {
                w.wrapped(
                    if (summary.additionalIncomeDeductionCents <= 0L) {
                        "Die Schätzung ist 0 €, weil über den Arbeitnehmer-Pauschbetrag " +
                            "hinaus kein zusätzlicher Abzug zusammenkommt – der " +
                            "Pauschbetrag wird ohnehin gewährt."
                    } else {
                        "Die Schätzung ist 0 €: der zusätzliche Abzug mindert die Steuer " +
                            "auf das erfasste Einkommen nicht – in der Regel, weil dieses " +
                            "den Grundfreibetrag (§32a Abs. 1 EStG) nicht übersteigt."
                    },
                    TINY,
                    indent = 12f,
                    maxWidth = contentWidth() - 12f,
                )
            }
            w.wrapped(
                "Die Schätzung ist die Minderung der Jahressteuer, nicht die Höhe einer " +
                    "Erstattung: bereits einbehaltene Lohnsteuer, Kinderfreibeträge und " +
                    "Kapitalerträge sind nicht berücksichtigt.",
                TINY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        w.gap(8f)

        // ---------------- §33 zumutbare Belastung ----------------
        // Printed only when außergewöhnliche Belastungen were actually recorded: with
        // none of them there is nothing for the threshold to reduce, and the missing
        // income the null case would complain about is already stated by the saving
        // block above — so nothing goes unsaid by leaving this out.
        val extraordinary =
            summary.perCategory[DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN]
        if (extraordinary != null) {
            w.keepTogether(5 * LINE)
            w.text("Außergewöhnliche Belastungen — zumutbare Belastung", H2)
            val zumutbar = summary.zumutbareBelastung
            if (zumutbar != null) {
                w.text(
                    "Aufwendungen " + euro(extraordinary.rawSumCents) +
                        "  ·  zumutbare Belastung " + euro(zumutbar.thresholdCents) +
                        "  ·  abziehbar " + euro(zumutbar.deductibleCents),
                    BODY,
                    indent = 12f,
                )
                w.text(
                    "Selbst zu tragen: " + euro(zumutbar.notDeductibleCents) +
                        "  ·  Stufe: " + bracketLabel(zumutbar.bracket),
                    BODY,
                    indent = 12f,
                )
                w.wrapped(
                    zumutbar.explanation,
                    TINY,
                    indent = 12f,
                    maxWidth = contentWidth() - 12f,
                )
            } else {
                w.wrapped(
                    "UNGEKÜRZT: die außergewöhnlichen Belastungen von " +
                        euro(extraordinary.rawSumCents) + " stehen hier ohne Abzug der " +
                        "zumutbaren Belastung, weil das zu versteuernde Einkommen im " +
                        "Steuerprofil fehlt. Abziehbar ist nach §33 Abs. 3 EStG nur der Teil " +
                        "oberhalb dieser Grenze – der ausgewiesene Betrag ist also zu hoch.",
                    TINY_WARN,
                    indent = 12f,
                    maxWidth = contentWidth() - 12f,
                )
            }
            w.gap(8f)
        }

        // ---------------- Mein-ELSTER hand-off ----------------
        w.text("Übernahme in Mein ELSTER", H2)
        w.gap(2f)
        var anyMapping = false
        for (total in summary.perCategory.values) {
            val anlage = total.anlage ?: continue
            if (total.deductibleCents <= 0L) continue
            anyMapping = true
            w.text(
                "${total.category.displayName}: ${euro(total.deductibleCents)} → ${anlage.anlageName}",
                BOLD_SMALL,
                indent = 12f,
            )
            w.wrapped(anlage.hint, TINY, indent = 24f, maxWidth = contentWidth() - 24f)
            w.gap(2f)
        }
        if (!anyMapping) {
            w.text("Keine Beträge zur Übernahme.", BODY, indent = 12f)
        }
        w.gap(8f)

        // ---------------- Abgabefristen ----------------
        // Dates only, deliberately no countdown: FilingDeadlines is clock-free, and a
        // "noch X Tage" printed into a PDF is wrong from the day after it was generated.
        // All three deadlines are shown because whether the user is obliged to file at
        // all, and whether an advisor is engaged, is not something this app knows —
        // showing one guessed deadline would be showing one wrong date.
        w.keepTogether(6 * LINE)
        w.text("Abgabefristen ${summary.taxYear}", H2)
        for (deadline in FilingDeadlines.forTaxYear(summary.taxYear)) {
            // The module's own label: it carries the §, the date and — where §108 Abs. 3
            // AO moved it off a weekend — the reason, so citation and date cannot drift.
            w.wrapped(
                deadline.label,
                BODY,
                indent = 12f,
                maxWidth = contentWidth() - 12f,
            )
        }
        w.wrapped(
            "Welche Frist gilt, hängt davon ab, ob eine Pflicht zur Abgabe besteht " +
                "(§46 Abs. 2 EStG) und ob eine steuerliche Beratung eingeschaltet ist. " +
                FilingDeadlines.HOLIDAY_CAVEAT_NOTE,
            TINY,
            indent = 12f,
            maxWidth = contentWidth() - 12f,
        )
        w.gap(8f)

        // ---------------- Disclaimer ----------------
        w.rule()
        w.wrapped(
            "Keine Steuerberatung — Werte vor Übernahme in Mein ELSTER prüfen. " +
                "Diese Zusammenstellung dient ausschließlich der persönlichen " +
                "Vorbereitung und ersetzt weder eine steuerliche Beratung noch die " +
                "amtliche Steuererklärung. Zeilennummern der Anlagen können je " +
                "Formularjahr abweichen und sind am aktuellen Formular zu prüfen.",
            SMALL,
            maxWidth = contentWidth(),
        )

        // ---------------- Per-receipt pages ----------------
        w.newPage()
        w.text("Belegübersicht ${summary.taxYear}", H1)
        w.gap(4f)
        // Column widths sum to exactly the 515pt content width. The previous 6-column
        // budget summed to 535pt and already ran off the page — tableRow does no
        // clipping — so adding "Quelle" required rebudgeting rather than appending.
        val receiptCols = listOf(70f, 120f, 70f, 120f, 70f, 35f, 30f)
        w.tableRow(
            listOf("Datum", "Händler", "Brutto", "Kategorie", "§", "Abzug", "Quelle"),
            receiptCols,
            BOLD_SMALL,
        )
        w.thinRule()
        val yearReceipts = receipts.filter { it.taxYear == summary.taxYear }
            .sortedBy { it.date }
        if (yearReceipts.isEmpty()) {
            w.text("Keine Belege für ${summary.taxYear}.", BODY, indent = 12f)
        } else {
            for (r in yearReceipts) {
                w.tableRow(
                    listOf(
                        r.date,
                        clip(r.vendor, 18),
                        euro(r.grossAmountCents),
                        clip(r.category.displayName, 16),
                        r.citedParagraph ?: "—",
                        if (r.deductible) "Ja" else "Nein",
                        sourceLabel(r.verdictSource),
                    ),
                    receiptCols,
                    SMALL,
                )
            }
        }

        w.finishPage()

        // ---------------- Write to filesDir/exports ----------------
        val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
        val out = File(exportsDir, "steuererklaerung_${summary.taxYear}.pdf")
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()
        return out
    }

    // ---------------- formatting helpers ----------------

    /** Formats integer cents as a German Euro string, e.g. 123000 → "1.230,00 €". */
    private fun euro(cents: Long): String {
        val neg = cents < 0
        val abs = kotlin.math.abs(cents)
        val euros = abs / 100
        val rem = (abs % 100).toInt()
        val eurosStr = euros.toString()
            .reversed()
            .chunked(3)
            .joinToString(".")
            .reversed()
        return (if (neg) "-" else "") + "%s,%02d €".format(eurosStr, rem)
    }

    /**
     * Formats integer basis points as a German percentage, e.g. 4200 → "42,00 %".
     *
     * The tax layer hands out every rate as basis points precisely so that no
     * percentage is ever a floating-point number, and this renderer keeps that
     * promise: the split into whole and hundredths is integer arithmetic.
     */
    private fun percent(basisPoints: Int): String {
        val whole = basisPoints / 100
        val hundredths = kotlin.math.abs(basisPoints % 100)
        return "%d,%02d %%".format(whole, hundredths)
    }

    private fun romanNumeral(n: Int): String = when (n) {
        1 -> "I"; 2 -> "II"; 3 -> "III"; 4 -> "IV"; 5 -> "V"; 6 -> "VI"
        else -> n.toString()
    }

    private fun taxpayerLabel(name: String): String = when (
        runCatching { TaxpayerType.valueOf(name) }.getOrNull()
    ) {
        TaxpayerType.EMPLOYEE -> "Angestellte:r"
        TaxpayerType.FREELANCER -> "Freiberufler:in"
        TaxpayerType.SELF_EMPLOYED -> "Selbstständig"
        TaxpayerType.PENSIONER -> "Rentner:in"
        null -> name
    }

    private fun maritalLabel(name: String): String = when (
        runCatching { MaritalStatus.valueOf(name) }.getOrNull()
    ) {
        MaritalStatus.SINGLE -> "ledig"
        MaritalStatus.MARRIED -> "verheiratet"
        MaritalStatus.DIVORCED -> "geschieden"
        MaritalStatus.WIDOWED -> "verwitwet"
        null -> name
    }

    /**
     * German name of a §33 Abs. 3 EStG household bracket, taken from the wording of
     * [HouseholdBracket]'s own documentation.
     *
     * Printed next to the threshold because the threshold is only auditable together
     * with the bracket that produced it: the same income yields 5 % for a single
     * taxpayer and 1 % for one with three children.
     */
    private fun bracketLabel(bracket: HouseholdBracket): String = when (bracket) {
        HouseholdBracket.SINGLE_NO_CHILDREN -> "Einzelveranlagung, keine Kinder"
        HouseholdBracket.JOINT_NO_CHILDREN -> "Zusammenveranlagung, keine Kinder"
        HouseholdBracket.ONE_OR_TWO_CHILDREN -> "ein oder zwei Kinder"
        HouseholdBracket.THREE_OR_MORE_CHILDREN -> "drei oder mehr Kinder"
    }

    private fun clip(s: String, max: Int): String =
        if (s.length <= max) s else s.take(max - 1) + "…"

    /**
     * Terse provenance for the receipt table. Printed on the export because a reviewer
     * (or the user, a year later) must be able to tell which rows a keyword engine judged
     * and which ones a language model did.
     */
    private fun sourceLabel(source: VerdictSource): String = when (source) {
        VerdictSource.LOCAL -> "Lokal"
        VerdictSource.AI -> "KI"
        VerdictSource.MANUAL -> "Manuell"
    }

    private fun nowStamp(): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.GERMANY)
        return fmt.format(java.util.Date())
    }

    private fun contentWidth(): Float = PAGE_WIDTH - 2 * MARGIN

    companion object {
        const val PAGE_WIDTH = 595   // A4 width in PostScript points
        const val PAGE_HEIGHT = 842  // A4 height in PostScript points
        const val MARGIN = 40f
        const val LINE = 15f

        /**
         * Id of the 2026 rule that makes Gewerkschaftsbeiträge deductible on top of
         * the Arbeitnehmer-Pauschbetrag. Matched by id because — unlike the
         * Entfernungspauschale, which is found by its `kmRates`, and the
         * Tagespauschale, found by its `perDayCents` — that rule carries no structural
         * marker to select it by, and it exists only from 2026.
         */
        private const val UNION_DUES_RULE_ID = "gewerkschaftsbeitraege_zusatz"

        /**
         * Fallback citation for the Gewerkschaftsbeitrag line: the general
         * Werbungskosten norm, which names Beiträge zu Berufsverbänden explicitly and
         * is present in every tabulated year. Used for 2025, where the dues are
         * ordinary Werbungskosten and have no rule of their own.
         */
        private const val WERBUNGSKOSTEN_PARAGRAPH = "§9 Abs. 1 EStG"

        private fun paint(size: Float, bold: Boolean = false, color: Int = Color.BLACK) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = Typeface.create(
                    Typeface.SANS_SERIF,
                    if (bold) Typeface.BOLD else Typeface.NORMAL,
                )
            }

        private val H1 = paint(16f, bold = true)
        private val H2 = paint(12.5f, bold = true)
        private val BODY = paint(10.5f)
        private val BODY_ACCENT = paint(10.5f, bold = true, color = Color.rgb(0x1B, 0x5E, 0x20))
        private val BOLD_SMALL = paint(9.5f, bold = true)
        private val SMALL = paint(9.5f)
        private val TINY = paint(8.5f, color = Color.rgb(0x55, 0x55, 0x55))

        /**
         * Dark red, bold, TINY size. Reserved for one meaning: *a figure printed above
         * this line may be too high.* The §35a upper bound, an asset over the §6 Abs. 2
         * limit, an unreduced §33 sum and a double-counted working day all say that,
         * and nothing else in the document is allowed to use this paint — a red that
         * also marks merely-interesting notes stops being a warning.
         */
        private val TINY_WARN = paint(8.5f, bold = true, color = Color.rgb(0xB0, 0x00, 0x20))
    }

    /**
     * Stateful writer that owns the current [PdfDocument.Page] and a vertical
     * cursor, advancing line-by-line and starting a fresh page when the content
     * would overflow the bottom margin.
     */
    private class PdfWriter(private val doc: PdfDocument) {
        private var pageNumber = 0
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var y = 0f

        fun newPage() {
            finishPage()
            pageNumber++
            val info = PdfDocument.PageInfo
                .Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber)
                .create()
            page = doc.startPage(info)
            canvas = page!!.canvas
            y = MARGIN + LINE
        }

        fun finishPage() {
            page?.let { doc.finishPage(it) }
            page = null
            canvas = null
        }

        private fun ensure(space: Float) {
            if (canvas == null || y + space > PAGE_HEIGHT - MARGIN) newPage()
        }

        /**
         * Reserves [space] points, starting a new page when the block about to be
         * written would not fit on the current one in one piece.
         *
         * Used before a section heading. Without it a heading can land on the last line
         * of a page with its figures overleaf, which reads as if the section were empty
         * — and an apparently empty "Geschätzte Steuerersparnis" heading is exactly the
         * missing number this document must never present.
         */
        fun keepTogether(space: Float) = ensure(space)

        fun text(s: String, p: Paint, indent: Float = 0f) {
            ensure(LINE)
            canvas!!.drawText(s, MARGIN + indent, y, p)
            y += LINE
        }

        /** Draws a row of cells at fixed column widths starting from the margin. */
        fun tableRow(cells: List<String>, widths: List<Float>, p: Paint) {
            ensure(LINE)
            var x = MARGIN
            for (i in cells.indices) {
                canvas!!.drawText(cells[i], x, y, p)
                x += widths.getOrElse(i) { 60f }
            }
            y += LINE
        }

        /** Word-wraps [s] to [maxWidth] points, advancing one line per wrapped row. */
        fun wrapped(s: String, p: Paint, indent: Float = 0f, maxWidth: Float) {
            val words = s.split(" ")
            val sb = StringBuilder()
            for (word in words) {
                val candidate = if (sb.isEmpty()) word else "$sb $word"
                if (p.measureText(candidate) > maxWidth && sb.isNotEmpty()) {
                    text(sb.toString(), p, indent)
                    sb.setLength(0)
                    sb.append(word)
                } else {
                    sb.setLength(0)
                    sb.append(candidate)
                }
            }
            if (sb.isNotEmpty()) text(sb.toString(), p, indent)
        }

        fun gap(h: Float = LINE) {
            if (canvas == null) return
            y += h
        }

        fun rule() {
            ensure(6f)
            canvas!!.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, SMALL)
            y += 6f
        }

        fun thinRule() {
            ensure(3f)
            canvas!!.drawLine(MARGIN, y - 2f, PAGE_WIDTH - MARGIN, y - 2f, TINY)
            y += 3f
        }
    }
}
