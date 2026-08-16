package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.model.DeductionCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural invariants of [ClassifierCorpus]. These are the failures that would
 * otherwise be silent: a pattern with a real umlaut simply never matches, a duplicate
 * label makes `matchedKeywords` ambiguous, and a ruleId that does not resolve turns
 * the cited § into null without any error.
 */
class ClassifierCorpusTest {

    private val allSignals: List<CategorySignal> =
        ClassifierCorpus.profiles.flatMap { it.positiveSignals + it.negativeSignals }

    @Test
    fun `every signal label is unique corpus-wide`() {
        val duplicates = allSignals.map { it.label }
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys
        assertEquals("doppelte Labels: $duplicates", emptySet<String>(), duplicates)
    }

    @Test
    fun `every pattern is already normalised`() {
        for (signal in allSignals) {
            val pattern = signal.pattern.pattern
            assertEquals(
                "Pattern von '${signal.label}' ist nicht normalisiert",
                ClassifierCorpus.normalize(pattern),
                pattern,
            )
        }
    }

    @Test
    fun `the structural 35a patterns are normalised too`() {
        // These three live OUTSIDE the profiles, so the loop above never saw them.
        // A stray umlaut in cashPaymentPattern would silently disable the whole §35a
        // cash gate and leave every test green.
        for (pattern in ClassifierCorpus.structuralPatterns) {
            assertEquals(
                "strukturelles Pattern ist nicht normalisiert",
                ClassifierCorpus.normalize(pattern.pattern),
                pattern.pattern,
            )
        }
        // …and they must still match the wording they exist for.
        assertTrue(ClassifierCorpus.cashPaymentPattern.containsMatchIn("betrag in bar erhalten"))
        assertTrue(ClassifierCorpus.nonCashPaymentPattern.containsMatchIn("zahlung per ueberweisung"))
        assertTrue(ClassifierCorpus.labourCostPattern.containsMatchIn("arbeitslohn 12,5 std"))
    }

    @Test
    fun `no profile scores a 35a precondition as evidence`() {
        // §35a Abs. 5 Satz 3 EStG makes unbare Zahlung and a separate Arbeitskosten
        // line PRECONDITIONS. Scoring them made "Zahlung girocard" sufficient evidence
        // for a deductible Handwerkerleistung, because one MEDIUM hit equalled the
        // whole evidence threshold. They may only be consumed as gates.
        val forbidden = ClassifierCorpus.structuralPatterns.map { it.pattern }.toSet()
        for (profile in ClassifierCorpus.profiles) {
            for (signal in profile.positiveSignals) {
                assertTrue(
                    "${profile.category} bewertet eine §35a-Voraussetzung als Merkmal: ${signal.label}",
                    signal.pattern.pattern !in forbidden,
                )
            }
        }
    }

    @Test
    fun `a single non-STRONG signal can never reach the verdict threshold`() {
        // The structural half of "no confident verdict from one vague keyword": only a
        // STRONG signal — a trade name or a term naming the deduction — may carry a
        // receipt on its own.
        assertTrue(
            "eine einzelne MEDIUM-Fundstelle darf keinen Befund tragen",
            SignalWeight.MEDIUM.points < LocalClassifier.MIN_CATEGORY_SCORE,
        )
        assertTrue(
            "zwei MEDIUM-Fundstellen müssen einen Befund tragen können",
            2 * SignalWeight.MEDIUM.points >= LocalClassifier.MIN_CATEGORY_SCORE,
        )
        assertTrue(
            "eine STRONG-Fundstelle muss einen Befund tragen können",
            SignalWeight.STRONG.points >= LocalClassifier.MIN_CATEGORY_SCORE,
        )
    }

    @Test
    fun `both 35a profiles reject Kfz Neubau and Materialkauf alike`() {
        // A veto that covers only Abs. 3 does not protect the user: it reroutes the
        // receipt into Abs. 2, which has the HIGHER cap (€4.000 vs €1.200).
        val outOfScope = listOf(
            "autohaus nord kfz-werkstatt inspektion",
            "neubau einfamilienhaus rohbau",
            "hornbach baumarkt nur material",
            "waescherei textilreinigung abholung",
        )
        for (category in listOf(
            DeductionCategory.HANDWERKERLEISTUNGEN,
            DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
        )) {
            val vetoes = ClassifierCorpus.profiles.single { it.category == category }.negativeSignals
            for (text in outOfScope) {
                assertTrue(
                    "$category hat kein Veto für »$text«",
                    vetoes.any {
                        it.weight == SignalWeight.STRONG && it.pattern.containsMatchIn(text)
                    },
                )
            }
        }
    }

    @Test
    fun `graded negatives exist so the subtract path is not dead code`() {
        // The scoring model documents two kinds of negative. If the corpus only ever
        // used hard vetoes, "Diesel" on a Reisekostenabrechnung and "Sportverein" on a
        // Zuwendungsbestätigung would annihilate the correct category again.
        val graded = ClassifierCorpus.profiles
            .flatMap { it.negativeSignals }
            .filter { it.weight != SignalWeight.STRONG }
        assertTrue("kein abgestuftes negatives Signal im Korpus", graded.isNotEmpty())
    }

    @Test
    fun `no profile cites a lump-sum rule for a single receipt`() {
        // §9a EStG (Arbeitnehmer-Pauschbetrag) is the ALTERNATIVE to itemising, so it
        // must never appear as the norm of an individual Arbeitsmittel or Fachbuch.
        for (profile in ClassifierCorpus.profiles) {
            val ruleId = profile.ruleId ?: continue
            for (year in TaxRuleTable.knownYears) {
                val rule = TaxRuleTable.rulesFor(year).single { it.id == ruleId }
                assertTrue(
                    "${profile.category} zitiert in $year die Pauschale ${rule.paragraph}",
                    !rule.isFlatAllowance,
                )
            }
        }
    }

    @Test
    fun `every ruleId resolves for every known tax year`() {
        for (profile in ClassifierCorpus.profiles) {
            val ruleId = profile.ruleId ?: continue
            for (year in TaxRuleTable.knownYears) {
                val rule = TaxRuleTable.rulesFor(year).firstOrNull { it.id == ruleId }
                assertNotNull("${profile.category} → $ruleId fehlt in $year", rule)
                assertTrue(
                    "${profile.category} → $ruleId hat kein §-Zitat in $year",
                    rule!!.paragraph.isNotBlank(),
                )
            }
        }
    }

    @Test
    fun `NICHT_ABSETZBAR carries no rule id`() {
        val profile = ClassifierCorpus.profiles
            .single { it.category == DeductionCategory.NICHT_ABSETZBAR }
        assertNull(profile.ruleId)
    }

    @Test
    fun `every deduction category has exactly one profile`() {
        val covered = ClassifierCorpus.profiles.map { it.category }
        assertEquals(covered.distinct().size, covered.size)
        for (category in DeductionCategory.entries) {
            assertTrue("$category fehlt im Korpus", category in covered)
        }
    }

    @Test
    fun `both 35a profiles carry the statutory confidence cap`() {
        for (category in listOf(
            DeductionCategory.HANDWERKERLEISTUNGEN,
            DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
        )) {
            val profile = ClassifierCorpus.profiles.single { it.category == category }
            assertEquals(0.65, profile.confidenceCap!!, 1e-9)
        }
    }

    @Test
    fun `normalize folds umlauts lowercases and collapses whitespace`() {
        assertEquals("buerobedarf", ClassifierCorpus.normalize("Bürobedarf"))
        assertEquals("goae", ClassifierCorpus.normalize("GOÄ"))
        assertEquals("feuerstaettenschau", ClassifierCorpus.normalize("Feuerstättenschau"))
        assertEquals("strasse", ClassifierCorpus.normalize("STRAßE"))
        assertEquals("a b c", ClassifierCorpus.normalize("  A\n\tB   c "))
    }

    @Test
    fun `normalize keeps the punctuation the corpus depends on`() {
        // "ver.di", "sepa-lastschrift", "c&a", "35a abs. 2" and "super e10" all rely on
        // dots, hyphens, ampersands and digits surviving normalisation.
        assertEquals("ver.di sepa-lastschrift c&a 35a abs. 2 super e10",
            ClassifierCorpus.normalize("ver.di SEPA-Lastschrift C&A 35a Abs. 2 Super E10"))
    }

    @Test
    fun `word boundaries prevent the classic false positives`() {
        val supermarket = ClassifierCorpus.profiles
            .single { it.category == DeductionCategory.NICHT_ABSETZBAR }
            .positiveSignals.single { it.label == "Supermarkt/Discounter" }
        // "netto" inside "Nettobetrag" would otherwise veto nearly every invoice.
        assertTrue(supermarket.pattern.containsMatchIn("netto marken-discount filiale 12"))
        assertTrue(!supermarket.pattern.containsMatchIn("nettobetrag 100,00 eur"))

        val fuel = ClassifierCorpus.profiles
            .single { it.category == DeductionCategory.NICHT_ABSETZBAR }
            .positiveSignals.single { it.label == "Tankstelle/Kraftstoff" }
        // "esso" hides inside "Espresso", "aral" inside "parallel".
        assertTrue(!fuel.pattern.containsMatchIn("espresso doppelt"))
        assertTrue(!fuel.pattern.containsMatchIn("paralleldruck"))
        assertTrue(fuel.pattern.containsMatchIn("esso station 4711"))
    }

    @Test
    fun `the negation guard suppresses a vetoed cash phrase`() {
        val cash = ClassifierCorpus.cashPaymentPattern
        assertTrue(cash.containsMatchIn("barzahlung nicht moeglich"))
        // …but the guard must stop it from counting as evidence of cash payment,
        // with the negation on either side of the noun.
        assertTrue(
            !ClassifierCorpus.matchesUnnegated(cash, "zahlung per ueberweisung, keine barzahlung"),
        )
        assertTrue(!ClassifierCorpus.matchesUnnegated(cash, "barzahlung nicht moeglich"))
        assertTrue(!ClassifierCorpus.matchesUnnegated(cash, "rechnung ohne barzahlung beglichen"))
        assertTrue(ClassifierCorpus.matchesUnnegated(cash, "betrag in bar erhalten"))
        // "ohne" hides inside "Wohnung" — an unbounded cue would break every invoice.
        assertTrue(ClassifierCorpus.matchesUnnegated(cash, "reinigung der wohnung, barzahlung"))
    }
}
