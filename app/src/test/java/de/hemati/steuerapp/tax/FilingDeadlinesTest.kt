package de.hemati.steuerapp.tax

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [FilingDeadlines]. Every date here is a fixed literal that was
 * checked against the real Gregorian calendar — the weekday is named in a
 * comment next to each one, because the assertion is only meaningful if the
 * weekday it depends on is stated.
 *
 * The properties these pin:
 *  - the three statutory periods (§149 Abs. 2, §149 Abs. 3, Antragsveranlagung);
 *  - the §108 Abs. 3 AO weekend shift, including the year-crossing 31.12 case
 *    and the leap-year end of February;
 *  - the §122 Abs. 2 Nr. 1 AO FOUR-day Zugangsfiktion, not the pre-2025 three;
 *  - the §152 AO minimum / percentage / cap boundaries, and that the percentage
 *    rounds DOWN rather than to the nearest cent;
 *  - that the one-month Zahlungsfrist is cited to §36 Abs. 4 Satz 1 EStG and not
 *    to §220 Abs. 2 AO, which says the opposite.
 */
class FilingDeadlinesTest {

    private fun deadline(taxYear: Int, kind: DeadlineKind): FilingDeadline =
        FilingDeadlines.forTaxYear(taxYear).single { it.kind == kind }

    private fun self(taxYear: Int): FilingDeadline =
        deadline(taxYear, DeadlineKind.SELF_FILED)

    private fun advisor(taxYear: Int): FilingDeadline =
        deadline(taxYear, DeadlineKind.WITH_ADVISOR)

    private fun voluntary(taxYear: Int): FilingDeadline =
        deadline(taxYear, DeadlineKind.VOLUNTARY)

    // ---------------- §149 Abs. 2 AO — filing on your own ----------------

    @Test
    fun `VZ 2025 self-filed deadline is 31 July 2026 and does not shift`() {
        val d = self(2025)
        // 31.07.2026 is a Friday.
        assertEquals(LocalDate.of(2026, 7, 31), d.date)
        assertFalse(d.shiftedForWeekend)
        assertEquals("§149 Abs. 2 AO", d.paragraph)
    }

    @Test
    fun `31 July on a Saturday moves to the following Monday`() {
        // VZ 2026 → 31.07.2027 is a Saturday → Monday 02.08.2027.
        val d = self(2026)
        assertEquals(LocalDate.of(2027, 8, 2), d.date)
        assertTrue(d.shiftedForWeekend)
    }

    @Test
    fun `31 July on a Sunday moves to the following Monday`() {
        // VZ 2032 → 31.07.2033 is a Sunday → Monday 01.08.2033.
        val d = self(2032)
        assertEquals(LocalDate.of(2033, 8, 1), d.date)
        assertTrue(d.shiftedForWeekend)
    }

    // ---------------- §149 Abs. 3 AO — with an advisor ----------------

    @Test
    fun `VZ 2025 advisor deadline shifts from Sunday 28 February 2027 to 1 March`() {
        // 28.02.2027 is a Sunday → Monday 01.03.2027.
        val d = advisor(2025)
        assertEquals(LocalDate.of(2027, 3, 1), d.date)
        assertTrue(d.shiftedForWeekend)
        assertEquals("§149 Abs. 3 AO", d.paragraph)
    }

    @Test
    fun `advisor deadline uses the real last day of February in a leap year`() {
        // VZ 2026 → February 2028 has 29 days; 29.02.2028 is a Tuesday, no shift.
        val d = advisor(2026)
        assertEquals(LocalDate.of(2028, 2, 29), d.date)
        assertFalse(d.shiftedForWeekend)
    }

    @Test
    fun `advisor deadline shifts when the 29th of February is a Sunday`() {
        // VZ 2030 → 29.02.2032 is a Sunday → Monday 01.03.2032.
        val d = advisor(2030)
        assertEquals(LocalDate.of(2032, 3, 1), d.date)
        assertTrue(d.shiftedForWeekend)
    }

    // ---------------- Antragsveranlagung — four years ----------------

    @Test
    fun `VZ 2025 voluntary deadline is 31 December 2029`() {
        // 31.12.2029 is a Monday, so the four-year window ends unshifted.
        val d = voluntary(2025)
        assertEquals(LocalDate.of(2029, 12, 31), d.date)
        assertFalse(d.shiftedForWeekend)
    }

    @Test
    fun `voluntary deadline on a Sunday shifts into the next January`() {
        // VZ 2024 → 31.12.2028 is a Sunday → Monday 01.01.2029, i.e. the deadline
        // leaves the four-year calendar year entirely.
        val d = voluntary(2024)
        assertEquals(LocalDate.of(2029, 1, 1), d.date)
        assertTrue(d.shiftedForWeekend)
    }

    @Test
    fun `voluntary deadline on a Saturday shifts into the next January`() {
        // VZ 2029 → 31.12.2033 is a Saturday → Monday 02.01.2034.
        val d = voluntary(2029)
        assertEquals(LocalDate.of(2034, 1, 2), d.date)
        assertTrue(d.shiftedForWeekend)
    }

    // ---------------- Shape of the result list ----------------

    @Test
    fun `forTaxYear returns exactly the three encoded deadlines in order`() {
        val all = FilingDeadlines.forTaxYear(2025)
        assertEquals(
            listOf(
                DeadlineKind.SELF_FILED,
                DeadlineKind.WITH_ADVISOR,
                DeadlineKind.VOLUNTARY,
            ),
            all.map { it.kind },
        )
        assertTrue(all.all { it.taxYear == 2025 })
        // Each deadline is later than the previous one; a reordering or an
        // off-by-one-year slip in one of the three would break this.
        assertTrue(all.zipWithNext().all { (a, b) -> a.date.isBefore(b.date) })
    }

    @Test
    fun `every deadline carries the Feiertag caveat`() {
        // Unconditional: the module models no holiday calendar at all, so the UI
        // must always be able to print the caveat.
        assertTrue(FilingDeadlines.forTaxYear(2025).all { it.holidayCaveat })
        assertTrue(FilingDeadlines.forTaxYear(2026).all { it.holidayCaveat })
        assertTrue(FilingDeadlines.HOLIDAY_CAVEAT_NOTE.contains("Feiertage"))
        assertTrue(FilingDeadlines.HOLIDAY_CAVEAT_NOTE.contains("Bundeslandes"))
    }

    @Test
    fun `labels are German and print the date as dd MM yyyy`() {
        val d = self(2025)
        assertTrue(d.label, d.label.contains("31.07.2026"))
        assertTrue(d.label, d.label.contains("Abgabe ohne steuerliche Beratung"))
        assertTrue(d.label, d.label.contains("§149 Abs. 2 AO"))
        assertEquals("01.03.2027", FilingDeadlines.germanDate(LocalDate.of(2027, 3, 1)))
    }

    @Test
    fun `a shifted label names the statutory date and the shifting norm`() {
        val d = advisor(2025)
        assertTrue(d.label, d.label.contains("28.02.2027"))
        assertTrue(d.label, d.label.contains("Sonntag"))
        assertTrue(d.label, d.label.contains("§108 Abs. 3 AO"))
    }

    // ---------------- §108 Abs. 3 AO helper ----------------

    @Test
    fun `weekend shift moves Saturday and Sunday to Monday and leaves weekdays`() {
        // 28.02.2026 Saturday, 01.03.2026 Sunday, both → Monday 02.03.2026.
        assertEquals(
            LocalDate.of(2026, 3, 2),
            FilingDeadlines.shiftForWeekend(LocalDate.of(2026, 2, 28)),
        )
        assertEquals(
            LocalDate.of(2026, 3, 2),
            FilingDeadlines.shiftForWeekend(LocalDate.of(2026, 3, 1)),
        )
        // 05.03.2026 is a Thursday and must be returned untouched.
        assertEquals(
            LocalDate.of(2026, 3, 5),
            FilingDeadlines.shiftForWeekend(LocalDate.of(2026, 3, 5)),
        )
    }

    // ---------------- Countdown ----------------

    @Test
    fun `daysRemaining counts down to the deadline and goes negative after it`() {
        val d = self(2025) // 31.07.2026
        assertEquals(30L, FilingDeadlines.daysRemaining(d, LocalDate.of(2026, 7, 1)))
        assertEquals(1L, FilingDeadlines.daysRemaining(d, LocalDate.of(2026, 7, 30)))
        assertEquals(0L, FilingDeadlines.daysRemaining(d, LocalDate.of(2026, 7, 31)))
        assertEquals(-1L, FilingDeadlines.daysRemaining(d, LocalDate.of(2026, 8, 1)))
    }

    @Test
    fun `the deadline day itself is not yet expired`() {
        val d = self(2025) // 31.07.2026
        assertFalse(FilingDeadlines.isExpired(d, LocalDate.of(2026, 7, 30)))
        assertFalse(FilingDeadlines.isExpired(d, LocalDate.of(2026, 7, 31)))
        assertTrue(FilingDeadlines.isExpired(d, LocalDate.of(2026, 8, 1)))
    }

    @Test
    fun `expiry follows the shifted date not the statutory one`() {
        // VZ 2026: statutory 31.07.2027 (Saturday), effective 02.08.2027. A return
        // handed in on the Monday is on time, which is the whole point of §108.
        val d = self(2026)
        assertFalse(FilingDeadlines.isExpired(d, LocalDate.of(2027, 8, 2)))
        assertTrue(FilingDeadlines.isExpired(d, LocalDate.of(2027, 8, 3)))
    }

    // ---------------- §152 AO Verspätungszuschlag ----------------
    // The amounts below are the §152 Abs. 5 base — festgesetzte Steuer LESS
    // Vorauszahlungen and anzurechnende Steuerabzugsbeträge — not the assessed
    // tax. For a Lohnsteuer-payer that base is small, which is why the €25
    // monthly minimum is the case worth pinning first.

    @Test
    fun `the 25 euro monthly minimum beats the percentage for a small base`() {
        // Base €4.000 → 0,25 % = €10, below the €25 monthly minimum.
        assertEquals(2_500L, FilingDeadlines.verspaetungszuschlagCents(400_000L, 1))
        // Three months of the minimum.
        assertEquals(7_500L, FilingDeadlines.verspaetungszuschlagCents(400_000L, 3))
    }

    @Test
    fun `at a base of 10000 euro the percentage exactly equals the minimum`() {
        // 0,25 % of €10.000 = €25 — the crossover point of the two rules.
        assertEquals(2_500L, FilingDeadlines.verspaetungszuschlagCents(1_000_000L, 1))
    }

    @Test
    fun `above the crossover the percentage binds`() {
        // 0,25 % of €50.000 = €125 per month; four months = €500.
        assertEquals(12_500L, FilingDeadlines.verspaetungszuschlagCents(5_000_000L, 1))
        assertEquals(50_000L, FilingDeadlines.verspaetungszuschlagCents(5_000_000L, 4))
    }

    @Test
    fun `the total is capped at 25000 euro`() {
        // 0,25 % of €1.000.000 = €2.500 per month; twelve months would be €30.000.
        assertEquals(
            2_500_000L,
            FilingDeadlines.verspaetungszuschlagCents(100_000_000L, 12),
        )
        // Just under the cap: ten months = €25.000 exactly, still the cap value.
        assertEquals(
            2_500_000L,
            FilingDeadlines.verspaetungszuschlagCents(100_000_000L, 10),
        )
        // Nine months = €22.500, below the cap and therefore not clamped.
        assertEquals(
            2_250_000L,
            FilingDeadlines.verspaetungszuschlagCents(100_000_000L, 9),
        )
    }

    @Test
    fun `no delay means no Verspaetungszuschlag`() {
        assertEquals(0L, FilingDeadlines.verspaetungszuschlagCents(5_000_000L, 0))
        assertEquals(0L, FilingDeadlines.verspaetungszuschlagCents(5_000_000L, -3))
    }

    @Test
    fun `the percentage rounds down and never up`() {
        // Base €13.999,99 → 0,25 % is exactly 3.499,9975 cents. The result must be
        // 3.499 and not 3.500: the surcharge rounds DOWN, towards the taxpayer and
        // away from the Finanzamt. Pinned because a `Math.round`-style change here
        // would be invisible in every other figure in this file — all the other
        // bases were chosen to divide evenly.
        assertEquals(3_499L, FilingDeadlines.verspaetungszuschlagCents(1_399_999L, 1))
        // And the floor is applied per month, before the multiplication: three
        // months of 3.499, not the rounded 10.500.
        assertEquals(10_497L, FilingDeadlines.verspaetungszuschlagCents(1_399_999L, 3))
    }

    @Test
    fun `a negative assessment still yields the monthly minimum not a credit`() {
        // §152 Abs. 3 AO exemptions are not modelled; the figure must never come
        // back negative and hand the user a phantom refund.
        assertEquals(2_500L, FilingDeadlines.verspaetungszuschlagCents(-500_000L, 1))
    }

    // ------- §122 AO, §355 AO, §36 Abs. 4 EStG — Bescheid dates -------

    @Test
    fun `Bescheid posted 1 March 2026 is bekanntgegeben on 5 March`() {
        val b = FilingDeadlines.bescheidDates(LocalDate.of(2026, 3, 1))
        // 01.03. + 4 days = 05.03.2026, a Thursday → no shift.
        assertEquals(LocalDate.of(2026, 3, 5), b.bekanntgabe)
        // 05.03. + 1 month = 05.04.2026, which is a SUNDAY (Ostersonntag 2026) →
        // §108 Abs. 3 AO moves it to Monday 06.04.2026. That Monday is
        // Ostermontag and thus a gesetzlicher Feiertag in every Bundesland, so
        // the true deadline is 07.04.2026 — this module deliberately does not
        // model Feiertage and returns the earlier, never-too-late 06.04.2026.
        assertEquals(LocalDate.of(2026, 4, 6), b.einspruchUntil)
        assertEquals(LocalDate.of(2026, 4, 6), b.nachzahlungDue)
    }

    @Test
    fun `Bekanntgabe is the fourth day after posting and not the third`() {
        // §122 Abs. 2 Nr. 1 AO in the version in force since 01.01.2025
        // (Postrechtsmodernisierungsgesetz): the Bescheid counts as notified on
        // the FOURTH day after posting. It was the third day until 2024, and a
        // stale three-day implementation computes an Einspruchsfrist that ends a
        // day early — an Einspruch lodged on the real last day would then be
        // rejected as unzulässig by this app's own advice.
        val posted = LocalDate.of(2026, 3, 1)
        val b = FilingDeadlines.bescheidDates(posted)
        assertEquals(4L, FilingDeadlines.BEKANNTGABE_DAYS_AFTER_POSTING)
        assertEquals(posted.plusDays(4L), b.bekanntgabe)
        assertNotEquals(posted.plusDays(3L), b.bekanntgabe)
        assertTrue(b.note, b.note.contains("§122 Abs. 2 Nr. 1 AO"))
        assertTrue(b.note, b.note.contains("vierter Tag"))
    }

    @Test
    fun `a Bekanntgabe landing on a Saturday shifts to the Monday`() {
        // Posted Tuesday 24.02.2026 → +4 = 28.02.2026, a Saturday → 02.03.2026.
        val b = FilingDeadlines.bescheidDates(LocalDate.of(2026, 2, 24))
        assertEquals(LocalDate.of(2026, 3, 2), b.bekanntgabe)
        // 02.03. + 1 month = 02.04.2026, a Thursday → no further shift.
        assertEquals(LocalDate.of(2026, 4, 2), b.einspruchUntil)
    }

    @Test
    fun `a Bekanntgabe on 31 January clamps the Einspruch to 28 February`() {
        // Posted Monday 27.01.2025 → +4 = 31.01.2025, a Friday → no shift.
        // +1 month clamps to 28.02.2025, a Friday → no shift either.
        val b = FilingDeadlines.bescheidDates(LocalDate.of(2025, 1, 27))
        assertEquals(LocalDate.of(2025, 1, 31), b.bekanntgabe)
        assertEquals(LocalDate.of(2025, 2, 28), b.einspruchUntil)
    }

    @Test
    fun `a Bekanntgabe on 31 January clamps to 29 February in a leap year`() {
        // Posted Thursday 27.01.2028 → +4 = 31.01.2028, a Monday.
        // +1 month clamps to 29.02.2028, a Tuesday.
        val b = FilingDeadlines.bescheidDates(LocalDate.of(2028, 1, 27))
        assertEquals(LocalDate.of(2028, 1, 31), b.bekanntgabe)
        assertEquals(LocalDate.of(2028, 2, 29), b.einspruchUntil)
    }

    @Test
    fun `the Nachzahlung falls due with the Einspruchsfrist and the note says why`() {
        val b = FilingDeadlines.bescheidDates(LocalDate.of(2026, 3, 1))
        // Anchored on the date itself, not on `einspruchUntil`: asserting only that
        // the two fields agree passes however wrong both of them are.
        assertEquals(LocalDate.of(2026, 4, 6), b.nachzahlungDue)
        assertEquals(b.einspruchUntil, b.nachzahlungDue)
        assertTrue(b.note, b.note.contains("§355 Abs. 1 AO"))
        // The one-month Zahlungsfrist for an Einkommensteuer-Abschlusszahlung is
        // §36 Abs. 4 Satz 1 EStG, to which §220 Abs. 1 AO defers. It is NOT
        // §220 Abs. 2 AO: that provision governs only where no special rule
        // exists, and it would make the claim due on its Entstehung — immediately,
        // not in a month. Both directions are pinned so the miscitation cannot
        // come back.
        assertTrue(b.note, b.note.contains("§36 Abs. 4 Satz 1 EStG"))
        assertFalse(b.note, b.note.contains("§220 Abs. 2 AO"))
        // The dangerous misconception: an Einspruch does not postpone payment.
        assertTrue(b.note, b.note.contains("aufschiebende Wirkung"))
        assertTrue(b.note, b.note.contains("Aussetzung der Vollziehung"))
        assertTrue(b.note, b.note.contains("§361 AO"))
        // The Feiertag caveat travels with the Bescheid dates too.
        assertTrue(b.note, b.note.contains("Feiertage"))
    }
}
