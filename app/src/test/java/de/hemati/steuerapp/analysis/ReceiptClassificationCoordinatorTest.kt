package de.hemati.steuerapp.analysis

import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.model.VerdictSource
import de.hemati.steuerapp.ocr.ParsedReceipt
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the rows of the decision table that must work with NO network, NO API key and NO
 * tax profile — i.e. the guarantee that the app classifies receipts offline.
 *
 * Only the branches that never touch [de.hemati.steuerapp.api.ReceiptAnalyzer] are
 * covered here: constructing one needs an Android `Context`, so the AI rows belong in an
 * instrumented test. That is not a gap in the important direction — the point of these
 * tests is precisely that the analyzer is never reached.
 */
class ReceiptClassificationCoordinatorTest {

    /**
     * Blows up if the AI branch is entered. Any test using this asserts, structurally,
     * that Claude was not contacted — a boolean flag could be set and then ignored.
     */
    private val forbiddenAnalyzer: () -> Nothing =
        { throw AssertionError("Die KI darf in diesem Zustand nicht kontaktiert werden.") }

    private val profile = TaxProfileEntity(
        steuerklasse = 1,
        taxpayerType = "EMPLOYEE",
        maritalStatus = "SINGLE",
    )

    /** A receipt whose text the local corpus recognises, so the winner is not the floor. */
    private val handwerkerText = """
        Elektro Mustermann GmbH
        Rechnung Nr. 2025-114
        Arbeitskosten Monteur: 480,00
        Material: 120,00
        Zahlung per Überweisung, IBAN DE02120300000000202051
        Gesamt 600,00
    """.trimIndent()

    private val parsedHandwerker = ParsedReceipt(
        dateIso = "2025-06-14",
        vendor = "Elektro Mustermann GmbH",
        grossCents = 60000L,
        vatCents = null,
    )

    // ---- row 1: AI disabled ------------------------------------------------

    @Test
    fun `ai off yields a local verdict and never contacts claude`() = runBlocking {
        val coordinator = ReceiptClassificationCoordinator(
            isAiEnabled = { false },
            // Deliberately true: the key must not matter while the toggle is off.
            hasApiKey = { true },
            analyzerProvider = forbiddenAnalyzer,
        )

        val outcome = coordinator.classify(handwerkerText, parsedHandwerker, profile, 2025)

        assertEquals(AiStatus.DISABLED, outcome.aiStatus)
        assertFalse(outcome.aiStatus.isFailure)
        assertEquals(VerdictSource.LOCAL, outcome.assessment.source)
        assertSame(outcome.localAssessment, outcome.assessment)
        assertTrue(outcome.assessment.reason.isNotBlank())
    }

    // ---- row 2: AI on, no key ---------------------------------------------

    @Test
    fun `ai on without a key still yields a local verdict and never contacts claude`() =
        runBlocking {
            val coordinator = ReceiptClassificationCoordinator(
                isAiEnabled = { true },
                hasApiKey = { false },
                analyzerProvider = forbiddenAnalyzer,
            )

            val outcome = coordinator.classify(handwerkerText, parsedHandwerker, profile, 2025)

            assertEquals(AiStatus.NO_API_KEY, outcome.aiStatus)
            assertEquals(VerdictSource.LOCAL, outcome.assessment.source)
            assertTrue(outcome.assessment.reason.isNotBlank())
        }

    // ---- the "always works" floor -----------------------------------------

    @Test
    fun `unrecognisable text with no profile and no key still produces a savable verdict`() =
        runBlocking {
            val coordinator = ReceiptClassificationCoordinator(
                isAiEnabled = { false },
                hasApiKey = { false },
                analyzerProvider = forbiddenAnalyzer,
            )

            val outcome = coordinator.classify(
                "xyzzy 42 ###",
                ParsedReceipt(),
                profile = null,
                taxYear = 2025,
            )

            // No exception, no null, and every field the DB needs is populated.
            assertEquals(AiStatus.DISABLED, outcome.aiStatus)
            assertTrue(outcome.profileMissing)
            assertEquals(VerdictSource.LOCAL, outcome.assessment.source)
            assertEquals(ReceiptAssessment.UNKNOWN_VENDOR, outcome.assessment.vendor)
            assertNotNull(outcome.assessment.dateIso)
            assertTrue(outcome.assessment.reason.isNotBlank())
            assertTrue(outcome.assessment.confidence in 0.0..1.0)
        }

    @Test
    fun `confidence is always inside the storable range`() = runBlocking {
        val coordinator = ReceiptClassificationCoordinator(
            isAiEnabled = { false },
            hasApiKey = { false },
            analyzerProvider = forbiddenAnalyzer,
        )

        for (text in listOf("", handwerkerText, "Fachliteratur Fachbuch Seminar")) {
            val outcome = coordinator.classify(text, ParsedReceipt(), profile, 2025)
            assertTrue(
                "confidence out of range for: $text",
                outcome.assessment.confidence in 0.0..1.0,
            )
        }
    }

    // ---- tax year of the RECEIPT, not of the scan --------------------------

    @Test
    fun `tax year comes from the receipt date`() {
        val today = LocalDate.of(2026, 1, 9)
        assertEquals(
            2025,
            ReceiptClassificationCoordinator.taxYearFor(
                ParsedReceipt(dateIso = "2025-12-28"),
                today,
            ),
        )
    }

    @Test
    fun `tax year falls back to today when the date is missing or implausible`() {
        val today = LocalDate.of(2026, 1, 9)
        assertEquals(
            2026,
            ReceiptClassificationCoordinator.taxYearFor(ParsedReceipt(), today),
        )
        // OCR noise: a year far in the future must not create a phantom tax year.
        assertEquals(
            2026,
            ReceiptClassificationCoordinator.taxYearFor(
                ParsedReceipt(dateIso = "9999-01-01"),
                today,
            ),
        )
        assertEquals(
            2026,
            ReceiptClassificationCoordinator.taxYearFor(
                ParsedReceipt(dateIso = "1899-01-01"),
                today,
            ),
        )
    }
}
