package de.hemati.steuerapp.tax

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Abgabefristen (§149 AO), Verspätungszuschlag (§152 AO) and the date arithmetic
 * around a received Steuerbescheid (§122 AO, §355 AO, §36 Abs. 4 EStG).
 *
 * This file is pure calendar arithmetic. It holds no receipts, no money except
 * the §152 surcharge, and — deliberately — no clock: every function that needs
 * "today" takes it as a parameter without a default. A hidden `LocalDate.now()`
 * would make the whole module untestable except on the one day the expected
 * values were written, and a deadline module that cannot be tested is exactly
 * the kind that silently rots past a filing season.
 *
 * Only the four periods that were verified against the statute are encoded:
 * §149 Abs. 2 (self-filed), §149 Abs. 3 (with an advisor), the four-year
 * Antragsveranlagung window, and the one-month Einspruchs-/Zahlungsfrist after
 * Bekanntgabe. Nothing else — a plausible-looking extra deadline in this list
 * would be indistinguishable from a verified one.
 *
 * **The one modelling gap, stated up front:** §108 Abs. 3 AO shifts a deadline
 * off Saturdays, Sundays *and gesetzliche Feiertage*. Feiertage are Landesrecht
 * and differ per Bundesland, so this module does not model them at all — see
 * [FilingDeadlines.shiftForWeekend]. Every result therefore carries
 * [FilingDeadline.holidayCaveat] / [FilingDeadlines.HOLIDAY_CAVEAT_NOTE].
 */

/**
 * The three filing situations this app distinguishes.
 *
 * Each kind carries its own § and its German heading so that the citation and
 * the wording cannot drift apart from the date arithmetic in
 * [FilingDeadlines.forTaxYear].
 */
enum class DeadlineKind(
    val paragraph: String,
    val germanTitle: String,
) {
    /** Pflichtveranlagung, filed by the taxpayer: 31 July of the following year. */
    SELF_FILED(
        paragraph = "§149 Abs. 2 AO",
        germanTitle = "Abgabe ohne steuerliche Beratung",
    ),

    /**
     * Pflichtveranlagung prepared by a Steuerberater or Lohnsteuerhilfeverein:
     * the last day of February of the *second* following year.
     */
    WITH_ADVISOR(
        paragraph = "§149 Abs. 3 AO",
        germanTitle = "Abgabe über Steuerberater oder Lohnsteuerhilfeverein",
    ),

    /**
     * Antragsveranlagung — no obligation to file at all. The limit is not an
     * Abgabefrist but the four-year Festsetzungsfrist (§169 Abs. 2 Satz 1 Nr. 2
     * AO, running from the end of the tax year per §170 Abs. 1 AO — the same
     * anchor [MandatoryFilingCheck.ANTRAGSVERANLAGUNG_YEARS] uses), which is why
     * missing it costs a refund rather than triggering a Verspätungszuschlag.
     *
     * Caveat on the weekend shift, which matters only for this kind: that §108
     * Abs. 3 AO extends a Festsetzungsfrist ending on a Saturday or Sunday into
     * the next working day rests on case law rather than on the plain wording, and
     * this is the only deadline here where applying it makes the shown date one day
     * LATER than the unshifted statute — the dangerous direction, since a day late
     * costs the whole refund. Callers should present a 31 December that fell on a
     * weekend as "file by the Friday before" rather than inviting the user to rely
     * on the Monday.
     */
    VOLUNTARY(
        paragraph = "§46 Abs. 2 Nr. 8 EStG",
        germanTitle = "Antragsveranlagung (freiwillige Abgabe)",
    ),
}

/**
 * One resolved filing deadline for one Besteuerungszeitraum.
 *
 * @property date the date the return must be in the hands of the Finanzamt,
 *   already shifted off a weekend per §108 Abs. 3 AO.
 * @property shiftedForWeekend true when the statutory date fell on a Saturday or
 *   Sunday and [date] is therefore the following Monday. Surfaced because a user
 *   who has read "31. Juli" somewhere needs to see *why* the app shows a
 *   different day.
 * @property holidayCaveat always true — this module knows no Feiertagskalender,
 *   so every date it produces is potentially one working day early. It is a
 *   constant rather than a computed flag on purpose: a flag that is only
 *   sometimes set implies the module can tell holidays apart, and a warning the
 *   UI shows only occasionally is a warning the user learns to skip. Print
 *   [FilingDeadlines.HOLIDAY_CAVEAT_NOTE] whenever this is set.
 * @property label complete German one-liner, date in dd.MM.yyyy form, including
 *   the § and — when relevant — the weekend shift that moved it.
 */
data class FilingDeadline(
    val kind: DeadlineKind,
    val taxYear: Int,
    val date: LocalDate,
    val paragraph: String,
    val label: String,
    val shiftedForWeekend: Boolean,
    val holidayCaveat: Boolean,
)

/**
 * The dates that follow from a Steuerbescheid arriving by post.
 *
 * @property bekanntgabe the deemed date of notification, four days after the
 *   Bescheid was posted (§122 Abs. 2 Nr. 1 AO), weekend-shifted — see
 *   [FilingDeadlines.BEKANNTGABE_DAYS_AFTER_POSTING].
 * @property einspruchUntil last day to lodge the Einspruch, one month after
 *   [bekanntgabe] (§355 Abs. 1 AO), weekend-shifted.
 * @property nachzahlungDue due date of any Abschlusszahlung, likewise one month
 *   after [bekanntgabe] — but on a different norm: §36 Abs. 4 Satz 1 EStG, to
 *   which §220 Abs. 1 AO defers for the Fälligkeit. NOT §220 Abs. 2 AO: that
 *   provision applies only "wenn es an einer besonderen gesetzlichen Regelung
 *   über die Fälligkeit fehlt", and it would then make the claim due on its
 *   Entstehung rather than a month later — the opposite of what this field holds.
 *   It coincides with [einspruchUntil] by construction, and it is exposed
 *   separately anyway because the two are legally independent: see [note].
 * @property note German explanation for the UI/PDF, naming the four-day rule,
 *   the missing Feiertage, and the fact that an Einspruch does not suspend the
 *   payment obligation.
 */
data class BescheidDates(
    val bekanntgabe: LocalDate,
    val einspruchUntil: LocalDate,
    val nachzahlungDue: LocalDate,
    val note: String,
)

/**
 * Pure, clock-free deadline and §-date arithmetic. See the file KDoc for the
 * scope and for the Feiertag limitation.
 */
object FilingDeadlines {

    /**
     * §122 Abs. 2 Nr. 1 AO: a Bescheid handed to the post is deemed notified on
     * the FOURTH day after posting.
     *
     * It was three days until the Postrechtsmodernisierungsgesetz took effect on
     * 01.01.2025 — the change is the whole reason this is a named constant. An
     * implementation still using three days computes an Einspruchsfrist one day
     * short, and an Einspruch filed after the deadline is simply unzulässig.
     */
    const val BEKANNTGABE_DAYS_AFTER_POSTING: Long = 4L

    /**
     * §152 Abs. 5 AO: 0,25 % per commenced month, in basis points — of the
     * *reduced* base, not of the assessed tax. See
     * [verspaetungszuschlagCents] for what the base is.
     */
    const val VERSPAETUNGSZUSCHLAG_BASIS_POINTS: Int = 25

    /** §152 Abs. 5 AO: at least 25 € for every commenced month of delay. */
    const val VERSPAETUNGSZUSCHLAG_MIN_PER_MONTH_CENTS: Long = 2_500L

    /** §152 Abs. 10 AO: the total surcharge may not exceed 25.000 €. */
    const val VERSPAETUNGSZUSCHLAG_MAX_CENTS: Long = 2_500_000L

    /**
     * German note to print next to every date this module produces.
     *
     * The tax package cannot reach `strings.xml` (it must stay Android-free), so
     * user-facing text is built here — the existing convention, see
     * `LocalClassifier`.
     */
    const val HOLIDAY_CAVEAT_NOTE: String =
        "Gesetzliche Feiertage des Bundeslandes sind nicht berücksichtigt. " +
            "§108 Abs. 3 AO verschiebt eine Frist auch über einen Feiertag hinaus; " +
            "der angezeigte Termin kann daher einen Werktag zu früh sein — " +
            "niemals zu spät."

    /**
     * §152 base above which the cap is already reached in a single month, used
     * only to clamp the input before multiplying.
     *
     * 0,25 % of 10.000.000 € is exactly the 25.000 € cap, so clamping here
     * provably cannot change any returned value; it only keeps an absurd caller
     * figure from overflowing [Long] into a negative "surcharge".
     */
    private const val ASSESSED_TAX_CLAMP_CENTS: Long = 1_000_000_000L

    /**
     * Month count above which the cap is reached even on the bare 25 € minimum
     * (1.000 × 25 € = 25.000 €). Same reasoning as [ASSESSED_TAX_CLAMP_CENTS]:
     * result-neutral, overflow-proofing only.
     */
    private const val MONTHS_CLAMP: Int = 1_000

    /**
     * The three deadlines for the Besteuerungszeitraum [taxYear], in the order a
     * user meets them: own filing, advisor filing, voluntary filing.
     *
     * Which one actually binds depends on whether the user is obliged to file at
     * all (§46 Abs. 2 EStG) and on whether an advisor is engaged — facts this
     * module has no access to. It therefore returns all three and leaves the
     * choice to the caller, rather than guessing and showing one wrong date.
     *
     * Note that §149 Abs. 3 uses the real last day of February, so the advisor
     * deadline is the 29th in a leap year; [YearMonth.atEndOfMonth] settles that
     * rather than a hard-coded 28.
     *
     * TODO: the §149 periods returned here are the plain statutory ones. For the
     *   Corona-Veranlagungszeiträume up to VZ 2024 they were lengthened by
     *   transitional law (Art. 97 §36 EGAO), by up to two months for a self-filed
     *   return and considerably more for an advised one. No figure from that
     *   transitional table is encoded here, so for [taxYear] below 2025 both §149
     *   dates are too EARLY — harmless as advice, wrong as a printed fact. Those
     *   years remain reachable through this app because the four-year
     *   Antragsveranlagung window still covers them, so either verify the EGAO
     *   table against a primary source and encode it per year, or have the caller
     *   suppress the two §149 rows for pre-2025 years and show only
     *   [DeadlineKind.VOLUNTARY].
     */
    fun forTaxYear(taxYear: Int): List<FilingDeadline> = listOf(
        deadlineOf(
            kind = DeadlineKind.SELF_FILED,
            taxYear = taxYear,
            statutory = LocalDate.of(taxYear + 1, Month.JULY, 31),
        ),
        deadlineOf(
            kind = DeadlineKind.WITH_ADVISOR,
            taxYear = taxYear,
            statutory = YearMonth.of(taxYear + 2, Month.FEBRUARY).atEndOfMonth(),
        ),
        deadlineOf(
            kind = DeadlineKind.VOLUNTARY,
            taxYear = taxYear,
            statutory = LocalDate.of(taxYear + 4, Month.DECEMBER, 31),
        ),
    )

    /**
     * Whole days from [today] until [deadline]: positive while time remains, 0 on
     * the deadline itself, negative once it has passed.
     *
     * [today] is a parameter and not `LocalDate.now()` — see the file KDoc.
     */
    fun daysRemaining(deadline: FilingDeadline, today: LocalDate): Long =
        ChronoUnit.DAYS.between(today, deadline.date)

    /**
     * True once [today] is past [deadline]. The deadline day itself still counts
     * as open: a return handed in on 31 July is on time, not late.
     */
    fun isExpired(deadline: FilingDeadline, today: LocalDate): Boolean =
        today.isAfter(deadline.date)

    /**
     * §152 Abs. 5 und 10 AO Verspätungszuschlag on an annual return in cents:
     * 0,25 % per commenced month of delay, at least 25 € per month, at most
     * 25.000 € in total.
     *
     * **[assessedTaxLessPrepaymentsCents] is not the assessed tax.** §152 Abs. 5
     * applies the 0,25 % to the festgesetzte Steuer *abzüglich der festgesetzten
     * Vorauszahlungen und der anzurechnenden Steuerabzugsbeträge* — that is, to
     * the Abschlusszahlung, not to the year's whole tax. The distinction is not a
     * detail for this app's typical user but the entire figure: an employee whose
     * Lohnsteuer already covered the year owes a few hundred euros at most, the
     * 25 € monthly minimum therefore binds, and the percentage never comes into
     * play. Passing the gross Einkommensteuer that [IncomeTaxCalculator] produces
     * would overstate the surcharge severalfold, so the parameter is named after
     * the reduced base rather than after the tax — the caller must subtract
     * Vorauszahlungen and Lohnsteuer before calling, because this module has no
     * access to either.
     *
     * "Angefangener Monat" means the delay is rounded UP to whole months, so
     * [monthsLate] is already a count of commenced months; a delay of one day is
     * one month. Zero or negative months yield 0 so that a caller who has not
     * yet missed anything does not have to special-case the call.
     *
     * Integer division floors the percentage part, so the result is at most one
     * cent below the exact 0,25 % — rounded in the taxpayer's favour, never the
     * Finanzamt's.
     *
     * TODO: §152 Abs. 3 AO exempts several cases (among them an assessment of
     *   0 € or one resulting in a refund). Those conditions are not modelled
     *   because the app does not know the assessment outcome, so the result is
     *   an UPPER BOUND for the surcharge and must be presented as such — a
     *   negative [assessedTaxLessPrepaymentsCents] is clamped to 0 and still
     *   yields the 25 € monthly minimum rather than silently returning 0.
     * TODO: §152 Abs. 10 AO additionally rounds the surcharge down to full
     *   euros. Not applied, so the result stays in the cent unit the rest of the
     *   app uses. The omission leaves up to 99 cents standing that the law would
     *   drop: against the taxpayer as a figure, but in the safe direction for a
     *   warning. Re-verify the wording of Abs. 10 before relying on it.
     */
    fun verspaetungszuschlagCents(assessedTaxLessPrepaymentsCents: Long, monthsLate: Int): Long {
        if (monthsLate <= 0) return 0L

        val base = assessedTaxLessPrepaymentsCents.coerceIn(0L, ASSESSED_TAX_CLAMP_CENTS)
        val months = monthsLate.coerceAtMost(MONTHS_CLAMP).toLong()
        val perMonth = maxOf(
            base * VERSPAETUNGSZUSCHLAG_BASIS_POINTS / 10_000L,
            VERSPAETUNGSZUSCHLAG_MIN_PER_MONTH_CENTS,
        )
        return minOf(perMonth * months, VERSPAETUNGSZUSCHLAG_MAX_CENTS)
    }

    /**
     * Bekanntgabe, Einspruchsfrist and Zahlungsfrist for a Steuerbescheid put in
     * the post on [postedOn].
     *
     * The chain is: posted → +4 days → weekend shift → that is the Bekanntgabe
     * (§122 Abs. 2 Nr. 1 AO) → +1 month → weekend shift → Einspruchsfrist
     * (§355 Abs. 1 AO) and Zahlungsfrist (§36 Abs. 4 Satz 1 EStG).
     *
     * The first weekend shift is the non-obvious one: it moves the *fiction*, not
     * a deadline. The four-day Zugangsvermutung is itself a Frist, so §108 Abs. 3
     * AO extends it — a Bescheid whose fourth day is a Saturday counts as notified
     * on the following Monday, and the month then runs from that Monday. Skipping
     * this step would end the Einspruchsfrist several days early.
     *
     * [LocalDate.plusMonths] clamps to the end of the target month, which is
     * exactly what §108 Abs. 1 AO i. V. m. §188 Abs. 2 und 3 BGB prescribes for a
     * Monatsfrist: it ends on the day bearing the same number as the Bekanntgabe,
     * or on the last day of the month when that number does not exist — so a
     * Bekanntgabe on 31 January ends on 28 February, or on the 29th in a leap year.
     *
     * TODO: valid only for a Bescheid posted from 01.01.2025 on. Until then
     *   §122 Abs. 2 Nr. 1 AO fixed the Bekanntgabe on the THIRD day, so for an
     *   older posting this function returns a Bekanntgabe — and hence an
     *   Einspruchsfrist — one day too LATE. That is the one place in this module
     *   where the error runs in the dangerous direction, and it is left as a
     *   documented limit rather than a second code path because no verified
     *   citation for the transitional rule was available; callers must not feed it
     *   a pre-2025 posting date.
     * TODO: only the postal Zugangsfiktion is modelled. A Bescheid retrieved
     *   electronically via Mein ELSTER runs under §122a AO, whose period this
     *   module does not encode — no figure is guessed here. Callers must not use
     *   these dates for an electronically provided Bescheid.
     * TODO: §122 Abs. 2 AO states a presumption, not a fixed date: where the
     *   letter demonstrably arrived later, the later arrival governs and every
     *   date here moves out with it. Not modelled — the app has no arrival date.
     */
    fun bescheidDates(postedOn: LocalDate): BescheidDates {
        val bekanntgabe = shiftForWeekend(postedOn.plusDays(BEKANNTGABE_DAYS_AFTER_POSTING))
        // Einspruch and Nachzahlung are both "one month after Bekanntgabe" and so
        // always fall on the same day; they are kept as two fields because the
        // reasons differ and a future rule change may separate them.
        val oneMonthAfter = shiftForWeekend(bekanntgabe.plusMonths(1L))

        return BescheidDates(
            bekanntgabe = bekanntgabe,
            einspruchUntil = oneMonthAfter,
            nachzahlungDue = oneMonthAfter,
            note = buildString {
                append("Bekanntgabe am ")
                append(germanDate(bekanntgabe))
                append(" — vierter Tag nach Aufgabe zur Post (§122 Abs. 2 Nr. 1 AO in " +
                    "der ab 01.01.2025 geltenden Fassung; bis 2024 waren es drei Tage). ")
                append("Einspruch möglich bis ")
                append(germanDate(oneMonthAfter))
                append(" (§355 Abs. 1 AO). Eine Abschlusszahlung ist am ")
                append(germanDate(oneMonthAfter))
                append(" fällig (§36 Abs. 4 Satz 1 EStG; §220 Abs. 1 AO verweist " +
                    "für die Fälligkeit auf die Einzelsteuergesetze). ")
                append("Wichtig: Der Einspruch hat KEINE aufschiebende Wirkung — die " +
                    "Nachzahlung bleibt fällig, solange das Finanzamt keine Aussetzung " +
                    "der Vollziehung (§361 AO) gewährt. ")
                append(HOLIDAY_CAVEAT_NOTE)
            },
        )
    }

    /**
     * §108 Abs. 3 AO: a deadline falling on a Saturday or Sunday ends on the next
     * Monday instead. Applied to every date this module returns, so that the
     * rule lives in exactly one place.
     *
     * **Feiertage are not modelled.** §108 Abs. 3 also shifts past a gesetzlicher
     * Feiertag, but Feiertage are Landesrecht: Allerheiligen is a holiday in
     * Bayern and a working day in Berlin, and the app does not reliably know the
     * user's Bundesland or the place of the Finanzamt. Guessing a calendar here
     * would produce a date that is wrong in the *dangerous* direction for some
     * users, so the shift is limited to weekends.
     *
     * That omission is safe but must stay visible: because §108 Abs. 3 only ever
     * moves a deadline later, ignoring Feiertage can only ever make the returned
     * date too EARLY, never too late — the user files or pays sooner than
     * strictly required, which costs nothing, whereas one day too late is a
     * Verspätungszuschlag (§152 AO). Two real cases where the true deadline is a
     * day further out: a shift landing on 01.01 (Neujahr), and Ostermontag,
     * which is exactly where a Bescheid posted on 01.03.2026 lands. Callers
     * therefore print [HOLIDAY_CAVEAT_NOTE].
     */
    fun shiftForWeekend(date: LocalDate): LocalDate = when (date.dayOfWeek) {
        DayOfWeek.SATURDAY -> date.plusDays(2L)
        DayOfWeek.SUNDAY -> date.plusDays(1L)
        else -> date
    }

    /**
     * Formats [date] German-style as `dd.MM.yyyy`.
     *
     * Built by hand instead of with a `DateTimeFormatter` pattern so the digits
     * stay ASCII whatever the JVM default locale happens to be — the tax package
     * has no access to the app's resource configuration, and a date rendered in
     * foreign numerals on someone's phone is not a German tax date.
     */
    fun germanDate(date: LocalDate): String {
        val day = date.dayOfMonth.toString().padStart(2, '0')
        val month = date.monthValue.toString().padStart(2, '0')
        val year = date.year.toString().padStart(4, '0')
        return "$day.$month.$year"
    }

    /** Builds one [FilingDeadline] from its statutory date, applying §108 Abs. 3 AO. */
    private fun deadlineOf(
        kind: DeadlineKind,
        taxYear: Int,
        statutory: LocalDate,
    ): FilingDeadline {
        val effective = shiftForWeekend(statutory)
        val shifted = effective != statutory

        return FilingDeadline(
            kind = kind,
            taxYear = taxYear,
            date = effective,
            paragraph = kind.paragraph,
            label = buildString {
                append(kind.germanTitle)
                append(" für ")
                append(taxYear)
                append(": ")
                append(germanDate(effective))
                append(" (")
                append(kind.paragraph)
                if (shifted) {
                    append("; der gesetzliche Termin ")
                    append(germanDate(statutory))
                    // Present tense: these deadlines are usually still in the
                    // future when the app shows them, and "fiel" read as a past
                    // event for a 2027 date.
                    append(" fällt auf einen ")
                    append(germanWeekendDay(statutory.dayOfWeek))
                    append(" und verschiebt sich nach §108 Abs. 3 AO")
                }
                append(")")
            },
            shiftedForWeekend = shifted,
            // Unconditional by design — see FilingDeadline.holidayCaveat.
            holidayCaveat = true,
        )
    }

    /**
     * German name of the two weekend days. Only [DayOfWeek.SATURDAY] and
     * [DayOfWeek.SUNDAY] can reach this: it is called solely for a date that
     * [shiftForWeekend] actually moved.
     */
    private fun germanWeekendDay(day: DayOfWeek): String = when (day) {
        DayOfWeek.SATURDAY -> "Samstag"
        else -> "Sonntag"
    }
}
