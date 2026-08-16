package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.ocr.ReceiptTextParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for the WRONG VERDICTS two reviewers reproduced against the
 * offline classifier. Every fixture below is a verbatim reconstruction of one of
 * their failure scenarios.
 *
 * The class exists next to [LocalClassifierTest] rather than inside it because it
 * guards a different property: [LocalClassifierTest] shows that the right receipt
 * lands in the right bucket, this one shows that the WRONG receipt does not — the
 * half that was missing, and where every critical finding lived. Its fixtures are
 * deliberately vendors that appear on NONE of the corpus' private-spending lists,
 * because a receipt whose vendor is already vetoed proves nothing about the
 * classifier's evidence threshold.
 *
 * Why `deductible` is the assertion of choice: `RulesEngine.summarize` filters on
 * exactly that flag and then computes 20 % of the gross for the §35a buckets, so a
 * false `deductible = true` fabricates a Steuerermäßigung in the ELSTER hand-off PDF.
 * A low confidence provides no protection whatsoever (see LocalVerdict.deductible).
 */
class LocalClassifierVerdictRegressionTest {

    private fun profile(type: TaxpayerType = TaxpayerType.EMPLOYEE) = TaxProfileEntity(
        steuerklasse = 1,
        taxpayerType = type.name,
        maritalStatus = MaritalStatus.SINGLE.name,
        commuteOneWayKm = 25,
        commuteDaysPerYear = 220,
    )

    private fun classify(text: String, year: Int = 2025): LocalVerdict =
        LocalClassifier.classify(text, ReceiptTextParser.parse(text), profile(), year)

    /** The property that protects the user's tax return: no fabricated deduction. */
    private fun assertNotDeductible(name: String, text: String) {
        val v = classify(text)
        assertFalse(
            "$name wurde als ${v.category} (abzugsfähig, ${v.confidence}) eingestuft: ${v.reason}",
            v.deductible,
        )
    }

    private fun assertCategory(name: String, expected: DeductionCategory, text: String) {
        val v = classify(text)
        assertEquals("$name → ${v.reason}", expected, v.category)
    }

    private fun score(text: String, category: DeductionCategory): Int =
        LocalClassifier
            .scoreCategories(text, ReceiptTextParser.parse(text), profile())
            .getValue(category)
            .points

    // ------------------------------------------------------------------
    // §35a Abs. 5 Satz 3 EStG: unbare Zahlung is a PRECONDITION, never evidence
    // ------------------------------------------------------------------

    @Test
    fun `eine Zahlungsart allein begruendet keine Handwerkerleistung`() {
        val paymentLines = listOf(
            "Zahlung per Überweisung",
            "IBAN DE02120300000000202051",
            "Kartenzahlung",
            "EC-Karte",
            "girocard",
            "PayPal",
            "Kreditkarte",
            "SEPA-Lastschrift",
            "Zahlbar innerhalb 14 Tagen",
            "bargeldlos",
            "Dauerauftrag",
            "BIC COBADEFFXXX",
            "Bankeinzug",
            "unbar",
        )
        for (line in paymentLines) {
            val v = classify("Rechnung Nr. 4711\nBetrag 120,00 EUR\n$line")
            assertFalse("»$line« ergibt ${v.category}: ${v.reason}", v.deductible)
            assertEquals("»$line«", DeductionCategory.NICHT_ABSETZBAR, v.category)
        }
    }

    @Test
    fun `Alltagsrechnungen mit Zahlungsart bleiben nicht absetzbar`() {
        assertNotDeductible(
            "Stromrechnung",
            """
                Stadtwerke Musterstadt GmbH
                Jahresrechnung Strom 2025
                Rechnungsbetrag 812,40 EUR
                Einzug per SEPA-Lastschrift
            """.trimIndent(),
        )
        assertNotDeductible(
            "Mobilfunkrechnung",
            """
                Telekom Deutschland GmbH
                Mobilfunkrechnung Oktober 2025
                Summe 39,95 EUR
                Bankeinzug
            """.trimIndent(),
        )
        assertNotDeductible(
            "Möbelkauf",
            """
                Ikea Deutschland
                Regal Kallax, Sofa Bern
                SUMME 640,00 EUR
                Zahlung EC-Karte
            """.trimIndent(),
        )
        assertNotDeductible(
            "Buchhandlung",
            """
                Buchhandlung Seitenweise
                Roman Taschenbuch 12,00 EUR
                SUMME 12,00 EUR
                Zahlung girocard
            """.trimIndent(),
        )
        assertNotDeductible(
            "Onlineshop Deko",
            """
                Deko & Wohnen Onlineshop
                Kerzenhalter, Vase
                Gesamt 48,90 EUR
                Bezahlt mit PayPal
            """.trimIndent(),
        )
        assertNotDeductible(
            "Tierbedarf",
            """
                Fressnapf Tierbedarf Filiale 12
                Trockenfutter 8 kg
                SUMME 34,99 EUR
                Zahlung EC-Karte
            """.trimIndent(),
        )
        assertNotDeductible(
            "Parkhaus",
            """
                Parkhaus Zentrum
                Parkdauer 2 Std 30 Min
                Betrag 4,50 EUR
                Kartenzahlung Kreditkarte
            """.trimIndent(),
        )
        assertNotDeductible(
            "Steuerberater-Honorar ohne Leistungsangabe",
            """
                Steuerberater Krüger und Partner
                Honorarrechnung 350,00 EUR
                Zahlung per Überweisung
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // Receipt boilerplate is not evidence of work in the taxpayer's household
    // ------------------------------------------------------------------

    @Test
    fun `Reparatur- und Kundendienst-Floskeln begruenden keine Handwerkerleistung`() {
        assertNotDeductible(
            "Fahrradreparatur",
            """
                Zweirad Center Kruse
                Reparatur Schaltung, Bremsbeläge tauschen
                89,00 EUR
                EC-Karte
            """.trimIndent(),
        )
        assertNotDeductible(
            "Handyreparatur",
            """
                Phone Doctor
                Reparatur iPhone 13 Display, Austausch Akku
                Arbeitszeit 45 Min
                189,00 EUR
                Kartenzahlung
            """.trimIndent(),
        )
        assertNotDeductible(
            "Umtausch-Hinweis auf einem Kleiderbeleg",
            """
                Modehaus Lindner
                Pullover 49,95
                Kein Umtausch, Austausch nur mit Kassenbon
                Kundendienst: 0800 1234567
            """.trimIndent(),
        )
        assertNotDeductible(
            "Kundendienst-Hotline auf einem Warenbeleg",
            """
                Elektro Discount Online
                Wasserkocher 24,99
                Kundendienst 0800-111222
            """.trimIndent(),
        )
        assertNotDeductible(
            "Garantiehinweis auf einem Möbelbeleg",
            """
                Möbel Meyer KG
                Sofa Modell Bern
                Reparaturservice im Garantiefall kostenlos
                SUMME 1.299,00 EUR
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // The §35a vetoes must cover BOTH Absätze, not reroute into the other one
    // ------------------------------------------------------------------

    @Test
    fun `Kfz-Rechnungen fallen in keine der beiden 35a-Kategorien`() {
        val text = """
            Autohaus Nord KFZ-Werkstatt
            Inspektion, Ölwechsel
            Arbeitslohn 2,5 Std 225,00 EUR
            Zahlung per Überweisung
        """.trimIndent()
        assertEquals(0, score(text, DeductionCategory.HANDWERKERLEISTUNGEN))
        assertEquals(0, score(text, DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN))
        assertNotDeductible("Kfz-Inspektion", text)
    }

    @Test
    fun `Neubaurechnungen fallen in keine der beiden 35a-Kategorien`() {
        val text = """
            Elektro Wagner Elektroinstallation
            Neubau Einfamilienhaus, Erstinstallation
            Arbeitskosten 4.800,00 EUR
            Überweisung
        """.trimIndent()
        assertEquals(0, score(text, DeductionCategory.HANDWERKERLEISTUNGEN))
        assertEquals(0, score(text, DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN))
        assertNotDeductible("Neubau-Elektroinstallation", text)
    }

    @Test
    fun `ein Materialkauf fuehrt in keine der beiden 35a-Kategorien`() {
        val text = """
            Hornbach Baumarkt
            Fliesen 14 qm, Fugenmörtel
            Nur Material, Selbstabholung
            SUMME 428,00 EUR
            Zahlung per Überweisung
        """.trimIndent()
        assertEquals(0, score(text, DeductionCategory.HANDWERKERLEISTUNGEN))
        assertEquals(0, score(text, DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN))
        assertNotDeductible("Baumarkt-Materialkauf", text)
    }

    // ------------------------------------------------------------------
    // §12 Nr. 1 EStG: Tierarztkosten sind private Lebenshaltungskosten
    // ------------------------------------------------------------------

    @Test
    fun `Tierarztrechnungen sind keine aussergewoehnliche Belastung`() {
        val kleintierpraxis = """
            Kleintierpraxis am Stadtpark
            Praxis Dr. med. vet. Hoffmann
            Untersuchung Hund 68,00 EUR
        """.trimIndent()
        val tierarztpraxis = """
            Tierärztliche Gemeinschaftspraxis Dr. med. vet. Sander
            Impfung Katze, Wurmkur
            84,60 EUR
            EC-Karte
        """.trimIndent()
        for ((name, text) in listOf("Kleintierpraxis" to kleintierpraxis, "Tierarztpraxis" to tierarztpraxis)) {
            assertEquals(
                "$name darf §33 nicht erreichen",
                0,
                score(text, DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN),
            )
            assertNotDeductible(name, text)
            // Und der Beleg wird begründet abgelehnt, nicht als unlesbar gemeldet.
            val v = classify(text)
            assertEquals(DeductionCategory.NICHT_ABSETZBAR, v.category)
            assertTrue("Begründung nennt kein Merkmal: ${v.reason}", v.matchedKeywords.isNotEmpty())
        }
    }

    // ------------------------------------------------------------------
    // §9 Abs. 1 EStG braucht berufliche Veranlassung
    // ------------------------------------------------------------------

    @Test
    fun `private Kurse sind keine Werbungskosten`() {
        assertNotDeductible(
            "Yoga-Seminar",
            """
                Seminarhaus Waldblick
                Seminar Yoga und Achtsamkeit, 2 Tage
                Teilnahmegebühr 350,00 EUR
            """.trimIndent(),
        )
        assertNotDeductible(
            "VHS-Töpferkurs",
            """
                Volkshochschule Musterstadt
                Kurs Töpfern für Anfänger
                Kursgebühr 98,00 EUR
            """.trimIndent(),
        )
    }

    @Test
    fun `eine berufliche Fortbildung bleibt Werbungskosten`() {
        assertCategory(
            "IHK-Lehrgang",
            DeductionCategory.WERBUNGSKOSTEN,
            """
                IHK Akademie Musterstadt
                Lehrgang Ausbildung der Ausbilder
                Teilnahmegebühr 890,00 EUR
                Berufliche Weiterbildung
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // §35a Abs. 2: Verwaltergebühr und Nebenkosten
    // ------------------------------------------------------------------

    @Test
    fun `eine Verwaltergebuehr ist keine haushaltsnahe Dienstleistung`() {
        val text = """
            Hausverwaltung Immo AG
            Verwaltergebühr 4. Quartal 2025 240,00 EUR
            Zahlung per Lastschrift
        """.trimIndent()
        assertEquals(0, score(text, DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN))
        assertNotDeductible("Verwaltergebühr", text)
    }

    @Test
    fun `eine Nebenkostenabrechnung allein begruendet kein 35a`() {
        assertNotDeductible(
            "Nebenkostenabrechnung ohne 35a-Bescheinigung",
            """
                Vermietung Musterhaus
                Nebenkostenabrechnung 2025
                Nachzahlung 180,00 EUR
            """.trimIndent(),
        )
    }

    @Test
    fun `eine Nebenkostenabrechnung mit 35a-Bescheinigung nennt den Arbeitskostenanteil`() {
        val v = classify(
            """
                Hausverwaltung Immo AG - Betriebskostenabrechnung 2025
                Bescheinigung nach 35a EStG
                Haushaltsnahe Dienstleistungen (Arbeitskosten)   412,80 EUR
                Gezahlt per Dauerauftrag / Überweisung
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, v.category)
        assertTrue(
            "Hinweis auf den bescheinigten Arbeitskostenanteil fehlt: ${v.reason}",
            v.reason.contains("bescheinigte Arbeitskostenanteil"),
        )
    }

    // ------------------------------------------------------------------
    // BFH VI R 61/10: die Tätigkeit entscheidet über Abs. 2 vs. Abs. 3
    // ------------------------------------------------------------------

    @Test
    fun `regelmaessige Gartenpflege bleibt 35a Abs 2 auch beim GaLaBau-Betrieb`() {
        val v = classify(
            """
                Garten- und Landschaftsbau Müller GmbH
                Rasenmähen und Heckenschnitt Juni 2025
                Arbeitslohn 5,0 Std 210,00 EUR
                Zahlbar per Überweisung
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, v.category)
        assertEquals("§35a Abs. 2 EStG", v.citedParagraph)
    }

    @Test
    fun `eine Gartenneuanlage bleibt Handwerkerleistung nach Abs 3`() {
        val v = classify(
            """
                Garten- und Landschaftsbau Müller GmbH
                Gartenneuanlage, Pflasterarbeiten Terrasse
                Arbeitslohn 42,0 Std 1.890,00 EUR
                Zahlbar per Überweisung
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, v.category)
        assertEquals("§35a Abs. 3 EStG", v.citedParagraph)
    }

    // ------------------------------------------------------------------
    // §10b Abs. 1 Satz 8 EStG schließt nur Mitgliedsbeiträge aus
    // ------------------------------------------------------------------

    @Test
    fun `eine Spende an einen Sportverein bleibt Sonderausgabe`() {
        val v = classify(
            """
                TSV Musterstadt e.V. - Sportverein
                Zuwendungsbestätigung nach amtlichem Muster
                Geldzuwendung (Spende) vom 12.04.2025    300,00 EUR
                Wir sind wegen Förderung des Sports steuerbegünstigt.
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.SONDERAUSGABEN, v.category)
        assertTrue("Spende muss abzugsfähig bleiben: ${v.reason}", v.deductible)
        assertTrue("die Merkmale fehlen: ${v.reason}", v.matchedKeywords.isNotEmpty())
    }

    @Test
    fun `ein Mitgliedsbeitrag im Sportverein bleibt nicht absetzbar`() {
        assertNotDeductible(
            "Vereinsbeitrag",
            """
                TSV Musterstadt e.V. - Sportverein
                Mitgliedsbeitrag Jahr 2025    120,00 EUR
                Zahlung per Lastschrift
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // Tankstelle und Gastronomie sind die zwei häufigsten echten §9-Belege
    // ------------------------------------------------------------------

    @Test
    fun `ein Tankbeleg mit Dienstfahrt-Vermerk ist Werbungskosten`() {
        val v = classify(
            """
                Aral Tankstelle Berlin
                Super E10 45,12 L
                Gesamt 78,45 EUR
                Dienstfahrt Kunde Muenchen, Reisekosten
                Kartenzahlung
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
        assertTrue(v.deductible)
        // Der private Charakter bleibt sichtbar: die Alternative wird genannt.
        assertEquals(DeductionCategory.NICHT_ABSETZBAR, v.runnerUp)
        assertTrue(v.confidence <= LocalClassifier.AMBIGUOUS_CAP)
    }

    @Test
    fun `ein Tankbeleg mit ausdruecklicher Werbungskosten-Angabe schlaegt das Privatvokabular`() {
        val v = classify(
            """
                Shell Tankstelle
                Diesel 60,00 EUR
                Werbungskosten Dienstreise Anlage N
                Kartenzahlung
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
        assertTrue(v.deductible)
    }

    @Test
    fun `ein reiner Tankbeleg bleibt nicht absetzbar`() {
        assertNotDeductible(
            "Tankbeleg ohne Anlass",
            """
                Shell Tankstelle Musterstadt
                Diesel 48,20 L
                SUMME 79,95 EUR
                Kartenzahlung
            """.trimIndent(),
        )
    }

    @Test
    fun `ein Bewirtungsbeleg ist Werbungskosten und nennt die 70-Prozent-Grenze`() {
        val v = classify(
            """
                Restaurant Zum Löwen
                Bewirtungsbeleg, Geschäftsessen
                Anlass: Kundengespräch
                84,50 EUR
                Kreditkarte
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
        assertTrue(v.deductible)
        assertTrue(
            "Hinweis auf die 70-%-Grenze fehlt: ${v.reason}",
            v.reason.contains("70 %"),
        )
    }

    @Test
    fun `ein privater Restaurantbesuch bleibt nicht absetzbar`() {
        assertNotDeductible(
            "Restaurant privat",
            """
                Restaurant Zum Löwen
                2x Schnitzel, 3x Bier
                Betrag 64,50 EUR
                Kreditkarte
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // §9 statt §9a im Verdict und im PDF
    // ------------------------------------------------------------------

    @Test
    fun `Werbungskosten zitieren 9 EStG und nicht den Pauschbetrag 9a`() {
        for (year in TaxRuleTable.knownYears) {
            val v = classify(
                """
                    Engelbert Strauss
                    Sicherheitsschuhe S3
                    Arbeitshose
                """.trimIndent(),
                year = year,
            )
            assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
            assertEquals("§9 Abs. 1 EStG", v.citedParagraph)
            assertFalse("§9a darf nicht zitiert werden: ${v.reason}", v.reason.contains("§9a"))
        }
    }

    // ------------------------------------------------------------------
    // §35a-Voraussetzungen dürfen nicht aus ihrer Verneinung gelesen werden
    // ------------------------------------------------------------------

    @Test
    fun `verneinte 35a-Voraussetzungen erhoehen die Konfidenz nicht`() {
        val plain = """
            Malerbetrieb Schmitt GmbH
            Malerarbeiten Wohnzimmer
            Rechnungsbetrag 996,70 EUR
        """.trimIndent()
        val denied = plain + """

            Keine Arbeitskosten gesondert ausgewiesen
            Zahlung ohne Überweisung
        """.trimIndent()

        val a = classify(plain)
        val b = classify(denied)

        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, a.category)
        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, b.category)
        assertTrue(
            "die Verneinung hat die Konfidenz erhöht: ${a.confidence} → ${b.confidence}",
            b.confidence <= a.confidence,
        )
        assertTrue(b.confidence <= LocalClassifier.SECTION_35A_UNPROVEN_CAP)
        assertTrue("Nachweishinweis fehlt: ${b.reason}", b.reason.contains("Nachweis prüfen"))
        // Und der Prüfpfad darf nicht das Gegenteil des Belegs behaupten.
        assertFalse(
            "die Begründung behauptet ausgewiesene Arbeitskosten: ${b.reason}",
            b.reason.contains("Arbeitskosten und unbare Zahlung sind im Belegtext ausgewiesen"),
        )
        for (keyword in b.matchedKeywords) {
            assertFalse("falsches Merkmal »$keyword«", keyword.contains("Arbeitskosten"))
            assertFalse("falsches Merkmal »$keyword«", keyword.contains("Unbare Zahlung"))
        }
    }

    @Test
    fun `nachgewiesene 35a-Voraussetzungen werden im Klartext genannt`() {
        val v = classify(
            """
                Malerbetrieb Schmitt GmbH
                Malerarbeiten Wohnzimmer: Tapezieren und Streichen
                Arbeitslohn 12,5 Std 812,50 EUR / Material 184,20 EUR
                Zahlbar per Überweisung, IBAN DE21 5001 0517
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, v.category)
        assertTrue(
            "Nachweis der Voraussetzungen fehlt: ${v.reason}",
            v.reason.contains("Arbeitskosten und unbare Zahlung sind im Belegtext ausgewiesen"),
        )
    }

    // ------------------------------------------------------------------
    // Kleinkram, der auf fast jeder Rechnung steht
    // ------------------------------------------------------------------

    @Test
    fun `die DSGVO-Fussnote ist keine aerztliche Verordnung`() {
        val text = """
            Muster Dienstleistungen GmbH
            Beratung Pauschale 120,00 EUR
            Datenschutz gemäß Verordnung (EU) 2016/679
        """.trimIndent()
        assertEquals(0, score(text, DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN))
        assertNotDeductible("DSGVO-Fußnote", text)
    }

    @Test
    fun `eine Sonnenbrille ohne Staerke ist keine Sehhilfe`() {
        assertNotDeductible(
            "Sonnenbrille",
            """
                Apollo Optik Musterstadt
                Sonnenbrille Ray-Ban ohne Stärke 149,00 EUR
            """.trimIndent(),
        )
    }

    // ------------------------------------------------------------------
    // Audit trail
    // ------------------------------------------------------------------

    @Test
    fun `die Merkmale werden absteigend nach Gewicht genannt`() {
        // Tischlerei (STRONG) + Modernisierung (STRONG) + Reparatur (WEAK):
        // das schwache Merkmal muss hinten stehen.
        val text = """
            Tischlerei Holzmann
            Reparatur Wohnungstür, Modernisierung Einbauschrank
            Arbeitslohn 6 Std à 58,00 EUR      348,00 EUR
            Überweisung, IBAN DE33 7002 0270
        """.trimIndent()
        val v = classify(text)
        val byLabel = ClassifierCorpus.profiles
            .single { it.category == v.category }
            .positiveSignals
            .associate { it.label to it.weight.points }
        val weights = v.matchedKeywords.map { byLabel.getValue(it) }
        assertTrue("Merkmale nicht absteigend gewichtet: ${v.matchedKeywords} → $weights", weights.size >= 3)
        assertEquals(weights.sortedDescending(), weights)
    }
}
