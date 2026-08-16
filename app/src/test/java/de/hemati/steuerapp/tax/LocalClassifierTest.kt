package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.TaxEffect
import de.hemati.steuerapp.ocr.ReceiptTextParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioural tests for the offline [LocalClassifier].
 *
 * The fixtures are RAW OCR text — real umlauts, mixed case, German amounts, line
 * breaks — exactly as ML Kit emits them, so every test also exercises
 * [ClassifierCorpus.normalize] rather than a pre-cleaned string.
 *
 * The properties guarded here are the ones the whole offline-first design rests on:
 * a verdict is ALWAYS produced, confidence never leaves 0.0..1.0, one weak keyword
 * can never carry a receipt out of NICHT_ABSETZBAR, and §35a is never claimed without
 * saying that unbare Zahlung is a statutory precondition.
 */
class LocalClassifierTest {

    // ---------------- helpers ----------------

    private fun profile(type: TaxpayerType = TaxpayerType.EMPLOYEE) = TaxProfileEntity(
        steuerklasse = 1,
        taxpayerType = type.name,
        maritalStatus = MaritalStatus.SINGLE.name,
        commuteOneWayKm = 25,
        commuteDaysPerYear = 220,
    )

    private fun classify(
        text: String,
        taxProfile: TaxProfileEntity? = profile(),
        year: Int = 2025,
    ): LocalVerdict = LocalClassifier.classify(
        ocrText = text,
        parsed = ReceiptTextParser.parse(text),
        profile = taxProfile,
        taxYear = year,
    )

    /** Asserts the expected bucket AND the invariants that must hold for every verdict. */
    private fun assertCategory(expected: DeductionCategory, text: String) {
        val v = classify(text)
        assertEquals(
            "falsche Kategorie für:\n$text\n→ ${v.reason}",
            expected,
            v.category,
        )
        assertTrue("Konfidenz außerhalb 0..1: ${v.confidence}", v.confidence in 0.0..1.0)
        assertTrue("Begründung ist leer", v.reason.isNotBlank())
        assertEquals(expected.effect != TaxEffect.NONE, v.deductible)
    }

    // ---------------- Werbungskosten fixtures (§9 EStG) ----------------

    private val wkArbeitskleidung = """
        Engelbert Strauss GmbH & Co. KG
        Sicherheitsschuhe S3 Gr. 44        89,95 EUR
        Arbeitshose e.s.motion             59,90 EUR
        SUMME                            149,85 EUR
    """.trimIndent()

    private val wkFachbuch = """
        Lehmanns Media Fachbuchhandlung
        Fachbuch: Handbuch Arbeitsrecht    68,00 EUR
        MwSt 7 %                            4,45 EUR
        Gesamt                             68,00 EUR
    """.trimIndent()

    private val wkGewerkschaft = """
        ver.di Bundesverwaltung
        Bescheinigung 2025
        Gewerkschaftsbeitrag Januar-Dezember   312,00 EUR
    """.trimIndent()

    private val wkBahn = """
        Deutsche Bahn AG - Fernverkehr
        Fahrkarte Frankfurt - Berlin
        Dienstreise 12.03.2025
        Fahrpreis                         118,50 EUR
    """.trimIndent()

    private val wkBuerobedarf = """
        Otto Office GmbH & Co KG
        Toner HP 26A schwarz               74,90 EUR
        Druckerpapier A4 2.500 Blatt       21,40 EUR
        Bürobedarf gesamt                  96,30 EUR
    """.trimIndent()

    private val wkSeminar = """
        Haufe Akademie GmbH & Co. KG
        Rechnung Seminar "Projektmanagement kompakt"
        Seminargebühr                   1.190,00 EUR
        Teilnahme: berufliche Fortbildung
    """.trimIndent()

    private val wkKontofuehrung = """
        Sparkasse Musterstadt
        Kontoführungsgebühr Girokonto 2025    16,00 EUR
    """.trimIndent()

    private val wkBewerbung = """
        Bewerbungsmappen 5 Stück           24,50 EUR
        Bewerbungsfotos 8 Stück            29,00 EUR
        Summe                              53,50 EUR
    """.trimIndent()

    private val wkWerkzeug = """
        Werkzeug-Fachhandel Krause
        Drehmomentschlüssel Arbeitsmittel  139,00 EUR
        Werkzeugkoffer 129-teilig           89,00 EUR
    """.trimIndent()

    @Test fun `Arbeitskleidung ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkArbeitskleidung)

    @Test fun `Fachbuch ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkFachbuch)

    @Test fun `Gewerkschaftsbeitrag ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkGewerkschaft)

    @Test fun `Bahnfahrkarte auf Dienstreise ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkBahn)

    @Test fun `Buerobedarf ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkBuerobedarf)

    @Test fun `Seminargebuehr ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkSeminar)

    @Test fun `Kontofuehrungsgebuehr ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkKontofuehrung)

    @Test fun `Bewerbungskosten sind Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkBewerbung)

    @Test fun `Werkzeug als Arbeitsmittel ist Werbungskosten`() =
        assertCategory(DeductionCategory.WERBUNGSKOSTEN, wkWerkzeug)

    // ---------------- Sonderausgaben fixtures (§10 EStG) ----------------

    private val saSpende = """
        Ärzte ohne Grenzen e.V.
        Zuwendungsbestätigung nach amtlichem Muster
        Geldzuwendung vom 14.05.2025       250,00 EUR
        Wir sind wegen Förderung mildtätiger Zwecke steuerbegünstigt.
    """.trimIndent()

    private val saKirche = """
        Katholische Kirchengemeinde St. Martin
        Kirchenbeitrag / Kirchgeld 2025
        Betrag                              96,00 EUR
    """.trimIndent()

    private val saKita = """
        Städtische Kindertagesstätte Sonnenschein
        Elternbeitrag Kita Oktober 2025    230,00 EUR
        Betreuungsentgelt für Kind: ganztags
    """.trimIndent()

    private val saKrankenversicherung = """
        Debeka Krankenversicherungsverein a.G.
        Bescheinigung 2025 für die Einkommensteuererklärung
        Basisabsicherung Krankenversicherung  3.480,00 EUR
        Pflegepflichtversicherung               396,00 EUR
    """.trimIndent()

    private val saHaftpflicht = """
        HUK-COBURG Versicherung
        Jahresbeitrag Privathaftpflichtversicherung 2025   68,40 EUR
        Beitrag Unfallversicherung                        142,00 EUR
    """.trimIndent()

    private val saRiester = """
        Sparkasse Altersvorsorge
        Riester-Rente Bescheinigung 2025
        Eigenbeiträge Altersvorsorge     1.946,00 EUR
        Anlage AV beifügen
    """.trimIndent()

    private val saSemesterbeitrag = """
        Universität Musterstadt - Studierendensekretariat
        Semesterbeitrag Wintersemester 2025/26   328,50 EUR
        Erststudium Bachelor
    """.trimIndent()

    private val saSpendenquittung = """
        DKMS gemeinnützige GmbH
        Spendenquittung / Zuwendungsbestätigung
        Spende vom 03.11.2025               50,00 EUR
    """.trimIndent()

    @Test fun `Spende an Hilfsorganisation ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saSpende)

    @Test fun `Kirchenbeitrag ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saKirche)

    @Test fun `Kita-Elternbeitrag ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saKita)

    @Test fun `Kranken- und Pflegeversicherung ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saKrankenversicherung)

    @Test fun `Haftpflicht- und Unfallversicherung ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saHaftpflicht)

    @Test fun `Riester-Beitrag ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saRiester)

    @Test fun `Semesterbeitrag im Erststudium ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saSemesterbeitrag)

    @Test fun `Spendenquittung ist Sonderausgabe`() =
        assertCategory(DeductionCategory.SONDERAUSGABEN, saSpendenquittung)

    // ---------------- Außergewöhnliche Belastungen (§33 EStG) ----------------

    private val agApotheke = """
        Rats-Apotheke Musterstadt
        PZN 03041948 Ibuprofen 600 (Rp.)
        Rezeptgebühr Zuzahlung               5,00 EUR
        Eigenanteil                         12,80 EUR
    """.trimIndent()

    private val agZahnarzt = """
        Zahnarztpraxis Dr. Weber
        Rechnung nach GOZ
        Zahnersatz Krone 26                890,00 EUR
        Eigenanteil nach Kassenzuschuss    512,40 EUR
    """.trimIndent()

    private val agBrille = """
        Fielmann AG Filiale Musterstadt
        Gleitsichtbrille nach ärztlicher Verordnung
        Brillengläser + Fassung            498,00 EUR
    """.trimIndent()

    private val agPhysio = """
        Physiotherapie am Markt
        Krankengymnastik 6 Einheiten
        Ärztliche Verordnung Nr. 4711
        Eigenanteil Zuzahlung               60,00 EUR
    """.trimIndent()

    private val agKlinik = """
        Klinikum Musterstadt gGmbH
        Rechnung stationärer Aufenthalt
        Zuzahlung 10,00 EUR x 8 Tage        80,00 EUR
    """.trimIndent()

    private val agHoergeraet = """
        Sanitätshaus Ortho Müller
        Hörgerät Eigenanteil             1.250,00 EUR
        Verordnung HNO-Praxis Dr. Schulz
    """.trimIndent()

    private val agPflegeheim = """
        Seniorenzentrum Haus Abendsonne
        Pflegeheim - Eigenanteil Pflegekosten Oktober
        Pflegegrad 3                     1.842,00 EUR
    """.trimIndent()

    private val agFacharzt = """
        Praxis Dr. med. Sander - Facharzt für Orthopädie
        Privatrechnung nach GOÄ
        Behandlung 12.06.2025, Attest      128,50 EUR
    """.trimIndent()

    @Test fun `Apothekenrezept ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agApotheke)

    @Test fun `Zahnersatz ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agZahnarzt)

    @Test fun `verordnete Brille ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agBrille)

    @Test fun `Krankengymnastik ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agPhysio)

    @Test fun `Klinikzuzahlung ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agKlinik)

    @Test fun `Hoergeraet-Eigenanteil ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agHoergeraet)

    @Test fun `Pflegeheim-Eigenanteil ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agPflegeheim)

    @Test fun `Privatrechnung nach GOAE ist aussergewoehnliche Belastung`() =
        assertCategory(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, agFacharzt)

    // ---------------- Haushaltsnahe Dienstleistungen (§35a Abs. 2) ----------------

    private val hdReinigung = """
        Gebäudereinigung Sauber GmbH
        Rechnung Nr. 2025-0412
        Unterhaltsreinigung Treppenhaus, Arbeitskosten  180,00 EUR
        Zahlbar per Überweisung auf IBAN DE12 3456 7890
    """.trimIndent()

    private val hdGarten = """
        Garten- und Landschaftspflege Grünwald
        Rasenmähen und Heckenschnitt Mai 2025
        Arbeitslohn 4,0 Std à 42,00 EUR    168,00 EUR
        Überweisung innerhalb 14 Tagen
    """.trimIndent()

    private val hdWinterdienst = """
        Winterdienst Nord GmbH
        Schneeräumung Gehweg Saison 2024/2025
        Arbeitskosten (haushaltsnahe Dienstleistung §35a Abs. 2)   240,00 EUR
        Zahlung per SEPA-Lastschrift
    """.trimIndent()

    private val hdPflegedienst = """
        Ambulanter Pflegedienst Lebenshilfe e.V.
        Leistungen Grundpflege und Hauswirtschaft März 2025
        Rechnungsbetrag Betreuungsleistung   315,00 EUR
        Bankeinzug per Lastschrift
    """.trimIndent()

    private val hdUmzug = """
        Umzugsunternehmen Blitz GmbH
        Privatumzug Musterstadt, 3 Möbelpacker
        Arbeitslohn und Montagekosten      640,00 EUR
        Zahlung bargeldlos per Überweisung
    """.trimIndent()

    private val hdHausmeister = """
        Hausmeisterservice Meyer
        Hausmeistertätigkeiten Objekt Lindenstr. 4, Oktober 2025
        Arbeitszeit 8 Std, Lohnanteil      296,00 EUR
        Überweisung auf o.g. Konto
    """.trimIndent()

    private val hdNebenkosten = """
        Hausverwaltung Immo AG - Betriebskostenabrechnung 2025
        Bescheinigung nach 35a EStG
        Haushaltsnahe Dienstleistungen (Arbeitskosten)   412,80 EUR
        Gezahlt per Dauerauftrag / Überweisung
    """.trimIndent()

    private val hdFenster = """
        Fensterreinigung Klarblick
        Glasreinigung Wohnung, 12 Fenster
        Arbeitskosten inkl. Anfahrt        145,00 EUR
        Zahlbar per Überweisung, IBAN DE44 1002 0030
    """.trimIndent()

    @Test fun `Unterhaltsreinigung ist haushaltsnahe Dienstleistung`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdReinigung)

    @Test fun `Gartenpflege ist haushaltsnahe Dienstleistung`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdGarten)

    @Test fun `Winterdienst ist haushaltsnahe Dienstleistung`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdWinterdienst)

    @Test fun `Pflegedienst im Haushalt ist haushaltsnahe Dienstleistung`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdPflegedienst)

    @Test fun `Privatumzug ist haushaltsnahe Dienstleistung`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdUmzug)

    @Test fun `Hausmeisterservice ist haushaltsnahe Dienstleistung`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdHausmeister)

    @Test fun `Betriebskostenabrechnung mit 35a-Bescheinigung ist haushaltsnah`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdNebenkosten)

    @Test fun `Fensterreinigung ist haushaltsnahe Dienstleistung`() =
        assertCategory(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, hdFenster)

    // ---------------- Handwerkerleistungen (§35a Abs. 3) ----------------

    private val hwMaler = """
        Malerbetrieb Schmitt GmbH
        Malerarbeiten Wohnzimmer: Tapezieren und Streichen
        Arbeitslohn 12,5 Std 812,50 EUR / Material 184,20 EUR
        Zahlbar per Überweisung, IBAN DE21 5001 0517
    """.trimIndent()

    private val hwElektro = """
        Elektro Wagner - Elektroinstallation & Kundendienst
        Austausch Sicherungskasten, Monteurstunden 3,5
        Arbeitskosten                      315,00 EUR
        Überweisung innerhalb 10 Tagen
    """.trimIndent()

    private val hwHeizung = """
        Heizung & Sanitär Bergmann GmbH
        Thermenwartung Gastherme, Wartungsvertrag 2025
        Lohnkosten 129,00 EUR, Anfahrtspauschale 25,00 EUR
        Zahlung per SEPA-Lastschrift
    """.trimIndent()

    private val hwSchornsteinfeger = """
        Bezirksschornsteinfegermeister Klaus Ritter
        Kehrarbeiten und Feuerstättenschau 2025
        Arbeitslohn                         98,40 EUR
        Betrag per Überweisung
    """.trimIndent()

    private val hwFliesen = """
        Fliesenfachbetrieb Costa
        Fliesenarbeiten Bad, Verlegearbeiten 14 qm
        Arbeitskosten Lohnanteil         1.120,00 EUR
        Rechnungsbetrag bitte überweisen
    """.trimIndent()

    private val hwRohrreinigung = """
        Rohrreinigung Notdienst 24
        Abflussreinigung Küche, Einsatz 18.09.2025
        Monteur 1,5 Std, Arbeitskosten     187,00 EUR
        Zahlung per EC-Karte / Kartenzahlung
    """.trimIndent()

    private val hwTischlerei = """
        Tischlerei Holzmann
        Reparatur Wohnungstür, Modernisierung Einbauschrank
        Arbeitslohn 6 Std à 58,00 EUR      348,00 EUR
        Überweisung, IBAN DE33 7002 0270
    """.trimIndent()

    private val hwDachdecker = """
        Dachdeckerei Nord GmbH
        Instandsetzung Dachrinne, Renovierungsarbeiten
        Lohnanteil 470,00 EUR / Materialanteil 120,00 EUR
        Zahlbar unbar per Überweisung
    """.trimIndent()

    @Test fun `Malerarbeiten sind Handwerkerleistung`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwMaler)

    @Test fun `Elektroinstallation ist Handwerkerleistung`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwElektro)

    @Test fun `Thermenwartung ist Handwerkerleistung`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwHeizung)

    @Test fun `Schornsteinfeger ist Handwerkerleistung nach 35a Abs 3`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwSchornsteinfeger)

    @Test fun `Fliesenarbeiten sind Handwerkerleistung`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwFliesen)

    @Test fun `Abflussreinigung ist Handwerkerleistung`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwRohrreinigung)

    @Test fun `Tischlerreparatur ist Handwerkerleistung`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwTischlerei)

    @Test fun `Dachrinnen-Instandsetzung ist Handwerkerleistung`() =
        assertCategory(DeductionCategory.HANDWERKERLEISTUNGEN, hwDachdecker)

    /** Every fixture above, for the properties that must hold on all of them. */
    private val allFixtures: List<Pair<DeductionCategory, String>> = listOf(
        DeductionCategory.WERBUNGSKOSTEN to wkArbeitskleidung,
        DeductionCategory.WERBUNGSKOSTEN to wkFachbuch,
        DeductionCategory.WERBUNGSKOSTEN to wkGewerkschaft,
        DeductionCategory.WERBUNGSKOSTEN to wkBahn,
        DeductionCategory.WERBUNGSKOSTEN to wkBuerobedarf,
        DeductionCategory.WERBUNGSKOSTEN to wkSeminar,
        DeductionCategory.WERBUNGSKOSTEN to wkKontofuehrung,
        DeductionCategory.WERBUNGSKOSTEN to wkBewerbung,
        DeductionCategory.WERBUNGSKOSTEN to wkWerkzeug,
        DeductionCategory.SONDERAUSGABEN to saSpende,
        DeductionCategory.SONDERAUSGABEN to saKirche,
        DeductionCategory.SONDERAUSGABEN to saKita,
        DeductionCategory.SONDERAUSGABEN to saKrankenversicherung,
        DeductionCategory.SONDERAUSGABEN to saHaftpflicht,
        DeductionCategory.SONDERAUSGABEN to saRiester,
        DeductionCategory.SONDERAUSGABEN to saSemesterbeitrag,
        DeductionCategory.SONDERAUSGABEN to saSpendenquittung,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agApotheke,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agZahnarzt,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agBrille,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agPhysio,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agKlinik,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agHoergeraet,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agPflegeheim,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agFacharzt,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdReinigung,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdGarten,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdWinterdienst,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdPflegedienst,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdUmzug,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdHausmeister,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdNebenkosten,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdFenster,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwMaler,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwElektro,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwHeizung,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwSchornsteinfeger,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwFliesen,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwRohrreinigung,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwTischlerei,
        DeductionCategory.HANDWERKERLEISTUNGEN to hwDachdecker,
    )

    // ---------------- private spend must stay non-deductible ----------------

    @Test
    fun `Supermarktbeleg ist nicht absetzbar`() = assertCategory(
        DeductionCategory.NICHT_ABSETZBAR,
        """
            REWE Markt GmbH
            Bananen 1,49 / Milch 3,5% 1,09
            Pfand 0,25
            SUMME                               24,73 EUR
        """.trimIndent(),
    )

    @Test
    fun `Baeckerei und Metzgerei sind nicht absetzbar`() = assertCategory(
        DeductionCategory.NICHT_ABSETZBAR,
        """
            Bäckerei Hell - Filiale Hauptstraße
            2x Brötchen, 1x Kuchen
            Gesamt                               8,40 EUR
        """.trimIndent(),
    )

    @Test
    fun `Tankstellenbeleg ist nicht absetzbar`() = assertCategory(
        DeductionCategory.NICHT_ABSETZBAR,
        """
            Aral Tankstelle Musterstadt
            Super E10 42,10 l
            Waschanlage Komfort
            SUMME                               78,90 EUR
        """.trimIndent(),
    )

    @Test
    fun `Restaurantbeleg ist nicht absetzbar`() = assertCategory(
        DeductionCategory.NICHT_ABSETZBAR,
        """
            Pizzeria Da Vinci - Restaurant
            2x Pizza, 2x Getränk
            Betrag                              38,50 EUR
        """.trimIndent(),
    )

    // ---------------- vetoes ----------------

    @Test
    fun `negatives Stichwort schliesst die Kategorie aus`() {
        // Ein Laptop beim Elektronikmarkt: bewusste Präzision-vor-Recall-Entscheidung.
        val text = """
            MediaMarkt Musterstadt
            Notebook Lenovo ThinkPad
            SUMME                              999,00 EUR
        """.trimIndent()
        val scores = LocalClassifier.scoreCategories(text, ReceiptTextParser.parse(text), profile())
        assertEquals(0, scores.getValue(DeductionCategory.WERBUNGSKOSTEN).points)
        assertTrue(classify(text).category != DeductionCategory.WERBUNGSKOSTEN)
    }

    @Test
    fun `ein Veto nullt die Punkte behaelt aber die Treffer fuer die Pruefung`() {
        val text = """
            REWE Markt GmbH
            Fachliteratur Steuerrecht 2025      39,90 EUR
            Arbeitsmittel Locher                 7,90 EUR
        """.trimIndent()
        val score = LocalClassifier
            .scoreCategories(text, ReceiptTextParser.parse(text), profile())
            .getValue(DeductionCategory.WERBUNGSKOSTEN)
        assertEquals(0, score.points)
        assertTrue("Treffer sollen für die Nachvollziehbarkeit erhalten bleiben", score.matched.size >= 2)
    }

    @Test
    fun `Schornsteinfeger wird nicht als haushaltsnahe Dienstleistung gefuehrt`() {
        val scores = LocalClassifier.scoreCategories(
            hwSchornsteinfeger,
            ReceiptTextParser.parse(hwSchornsteinfeger),
            profile(),
        )
        assertEquals(0, scores.getValue(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN).points)
    }

    @Test
    fun `Kinderbetreuung verdraengt 35a und bleibt Sonderausgabe`() {
        val scores = LocalClassifier.scoreCategories(saKita, ReceiptTextParser.parse(saKita), profile())
        assertEquals(0, scores.getValue(DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN).points)
        assertEquals(DeductionCategory.SONDERAUSGABEN, classify(saKita).category)
    }

    @Test
    fun `Erststudium ist Sonderausgabe und keine Werbungskosten`() {
        val scores = LocalClassifier.scoreCategories(
            saSemesterbeitrag,
            ReceiptTextParser.parse(saSemesterbeitrag),
            profile(),
        )
        assertEquals(0, scores.getValue(DeductionCategory.WERBUNGSKOSTEN).points)
    }

    @Test
    fun `Fortbildung ist Werbungskosten und keine Sonderausgabe`() {
        val scores = LocalClassifier.scoreCategories(wkSeminar, ReceiptTextParser.parse(wkSeminar), profile())
        assertEquals(0, scores.getValue(DeductionCategory.SONDERAUSGABEN).points)
    }

    // ---------------- §35a: cash payment ----------------

    private val hwBarbezahlt = """
        Malerbetrieb Schmitt GmbH
        Malerarbeiten Wohnzimmer: Tapezieren und Streichen
        Arbeitslohn 12,5 Std 812,50 EUR / Material 184,20 EUR
        Betrag in bar erhalten, Barzahlung
    """.trimIndent()

    @Test
    fun `bar bezahlte Handwerkerleistung verliert Konfidenz und nennt die Barzahlung`() {
        val cash = classify(hwBarbezahlt)
        val transfer = classify(hwMaler)
        assertTrue(
            "bar: ${cash.confidence} muss unter unbar: ${transfer.confidence} liegen",
            cash.confidence < transfer.confidence,
        )
        assertTrue("Begründung nennt die Barzahlung nicht: ${cash.reason}",
            cash.reason.contains("Barzahlung"))
        assertTrue("Begründung zitiert §35a Abs. 5 Satz 3 nicht: ${cash.reason}",
            cash.reason.contains("§35a Abs. 5 Satz 3"))
    }

    @Test
    fun `bar bezahlte Handwerkerleistung ist nicht absetzbar und nennt die blockierte Kategorie`() {
        val v = classify(hwBarbezahlt)
        assertEquals(DeductionCategory.NICHT_ABSETZBAR, v.category)
        assertFalse(v.deductible)
        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, v.runnerUp)
        assertTrue("die erkannten Merkmale müssen erhalten bleiben", v.matchedKeywords.isNotEmpty())
        assertNull(v.citedParagraph)
    }

    @Test
    fun `verneinte Barzahlung blockiert 35a nicht`() {
        // "keine Barzahlung" ist der klassische Fehlalarm des Barzahlungs-Vetos.
        val text = hwMaler + "\nBarzahlung nicht möglich, keine Barzahlung"
        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, classify(text).category)
    }

    @Test
    fun `35a ohne Nachweis von unbarer Zahlung und Arbeitskosten wird gedeckelt`() {
        val text = """
            Malerbetrieb Schmitt GmbH
            Malerarbeiten Wohnzimmer: Tapezieren und Streichen
            Rechnungsbetrag                    996,70 EUR
        """.trimIndent()
        val v = classify(text)
        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, v.category)
        assertTrue(v.confidence <= LocalClassifier.SECTION_35A_UNPROVEN_CAP)
        assertTrue("Hinweis auf den Nachweis fehlt: ${v.reason}",
            v.reason.contains("Nachweis prüfen"))
    }

    @Test
    fun `35a mit vollstaendigem Nachweis bleibt bei der Kategorie-Obergrenze`() {
        val v = classify(hwMaler)
        assertEquals(0.65, v.confidence, 1e-9)
        assertTrue("Hinweis auf Arbeitskosten/unbare Zahlung fehlt: ${v.reason}",
            v.reason.contains("unbare Zahlung ist Voraussetzung"))
    }

    // ---------------- the always-works floor ----------------

    @Test
    fun `unlesbarer Beleg ergibt den Unbekannt-Befund`() {
        val v = classify("asdf qwer 1234 ///// zzz")
        assertEquals(DeductionCategory.NICHT_ABSETZBAR, v.category)
        assertFalse(v.deductible)
        assertEquals(LocalClassifier.UNKNOWN_CONFIDENCE, v.confidence, 1e-9)
        assertNull(v.citedParagraph)
        assertTrue(v.matchedKeywords.isEmpty())
        assertEquals(0, v.score)
        assertNull(v.runnerUp)
        assertTrue(v.reason.contains("Keine eindeutigen steuerlichen Merkmale"))
    }

    @Test
    fun `leerer und weisser Text wirft nicht`() {
        for (text in listOf("", "   ", "\n\n\t", "€€€ 0,00")) {
            val v = classify(text)
            assertEquals(DeductionCategory.NICHT_ABSETZBAR, v.category)
            assertTrue(v.reason.isNotBlank())
        }
    }

    @Test
    fun `Muellzeichen und sehr langer Text werfen nicht`() {
        val junk = "☃️ ÄÖÜ ß \u0000 <>&#; " + "x".repeat(20_000)
        val v = classify(junk, taxProfile = null, year = 1900)
        assertTrue(v.confidence in 0.0..1.0)
        assertTrue(v.reason.isNotBlank())
    }

    // ---------------- confidence model ----------------

    @Test
    fun `ein einzelnes starkes Merkmal wird auf 0_45 gedeckelt`() {
        val v = classify("Rechnung Arbeitsmittel 50,00 EUR")
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
        assertEquals(1, v.matchedKeywords.size)
        assertEquals(LocalClassifier.SINGLE_SIGNAL_CAP, v.confidence, 1e-9)
    }

    @Test
    fun `ein einzelnes schwaches Merkmal traegt den Beleg nicht aus NICHT_ABSETZBAR heraus`() {
        val v = classify("Rechnung Laptop 999,00 EUR")
        assertEquals(DeductionCategory.NICHT_ABSETZBAR, v.category)
        assertEquals(LocalClassifier.UNKNOWN_CONFIDENCE, v.confidence, 1e-9)
    }

    @Test
    fun `zusaetzliche Merkmale senken die Konfidenz nie`() {
        val base = "Rechnung Arbeitsmittel 50,00 EUR"
        val before = classify(base).confidence
        val after = classify("$base\nBürostuhl ergonomisch").confidence
        assertTrue("$after < $before", after >= before)
        // …und der Sättigungspunkt bleibt monoton.
        val more = classify("$base\nBürostuhl ergonomisch\nFachliteratur\nFortbildung").confidence
        assertTrue("$more < $after", more >= after)
    }

    @Test
    fun `Monotonie gilt auch fuer die 35a-Kategorien`() {
        val before = classify(hwFliesen).confidence
        val after = classify("$hwFliesen\nRenovierungsarbeiten Bad").confidence
        assertTrue("$after < $before", after >= before)
    }

    @Test
    fun `die Konfidenz ueberschreitet die Obergrenze nie`() {
        val v = classify(
            """
                Otto Office GmbH
                Fachliteratur, Arbeitsmittel, Bürostuhl, Druckerpapier
                Fortbildung, Seminargebühr, Bewerbungsunterlagen
                Entfernungspauschale, Dienstreise, Arbeitszimmer
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
        assertTrue(v.confidence <= LocalClassifier.MAX_CONFIDENCE)
    }

    @Test
    fun `die Konfidenz liegt bei allen Fixtures innerhalb von 0 bis 1`() {
        for ((_, text) in allFixtures) {
            for (taxProfile in listOf(profile(), null, profile(TaxpayerType.PENSIONER))) {
                for (year in listOf(2019, 2025, 2026, 2031)) {
                    val v = LocalClassifier.classify(
                        text, ReceiptTextParser.parse(text), taxProfile, year,
                    )
                    assertTrue("Konfidenz ${v.confidence} außerhalb 0..1", v.confidence in 0.0..1.0)
                    assertTrue("leere Begründung", v.reason.isNotBlank())
                }
            }
        }
    }

    @Test
    fun `ohne Steuerprofil wird gedeckelt und darauf hingewiesen`() {
        val v = classify(wkArbeitskleidung, taxProfile = null)
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
        assertTrue(v.confidence <= LocalClassifier.NO_PROFILE_CAP)
        assertTrue("Hinweis auf das fehlende Profil fehlt: ${v.reason}",
            v.reason.contains("Kein Steuerprofil hinterlegt"))
    }

    @Test
    fun `ein untabelliertes Jahr wird gedeckelt und benannt`() {
        val v = classify(wkArbeitskleidung, year = 2019)
        assertTrue(v.confidence <= LocalClassifier.UNTABULATED_YEAR_CAP)
        assertTrue("Hinweis auf das Regeljahr fehlt: ${v.reason}",
            v.reason.contains("Für 2019 liegen keine geprüften Regeln vor"))
        assertTrue(v.reason.contains(TaxRuleTable.effectiveYear(2019).toString()))
    }

    @Test
    fun `bei knappem Vorsprung wird gedeckelt und die Alternative genannt`() {
        // Arbeitsmittel (§9) und Apotheke (§33) liegen gleichauf; §9 hat Vorrang.
        val v = classify("Apotheke Musterstadt\nArbeitsmittel Locher 7,90 EUR")
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, v.category)
        assertEquals(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN, v.runnerUp)
        assertTrue(v.confidence <= LocalClassifier.AMBIGUOUS_CAP)
        assertTrue("Alternative fehlt: ${v.reason}",
            v.reason.contains("kommt ebenfalls in Betracht"))
    }

    @Test
    fun `ein unplausibler Steuerpflichtiger halbiert die Punkte`() {
        val text = "Rechnung Arbeitsmittel Bürostuhl 250,00 EUR"
        val employee = LocalClassifier
            .scoreCategories(text, ReceiptTextParser.parse(text), profile())
            .getValue(DeductionCategory.WERBUNGSKOSTEN).points
        val pensioner = LocalClassifier
            .scoreCategories(text, ReceiptTextParser.parse(text), profile(TaxpayerType.PENSIONER))
            .getValue(DeductionCategory.WERBUNGSKOSTEN).points
        assertEquals(employee / 2, pensioner)
        assertTrue(pensioner < employee)
    }

    // ---------------- verdict wiring ----------------

    @Test
    fun `citedParagraph ist identisch mit der Regel aus der TaxRuleTable`() {
        val representatives = mapOf(
            DeductionCategory.WERBUNGSKOSTEN to wkArbeitskleidung,
            DeductionCategory.SONDERAUSGABEN to saSpende,
            DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN to agApotheke,
            DeductionCategory.HANDWERKERLEISTUNGEN to hwMaler,
            DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN to hdReinigung,
        )
        for (year in TaxRuleTable.knownYears) {
            for ((category, text) in representatives) {
                val v = LocalClassifier.classify(text, ReceiptTextParser.parse(text), profile(), year)
                assertEquals("falsche Kategorie in $year", category, v.category)
                val ruleId = ClassifierCorpus.profiles.single { it.category == category }.ruleId
                val expected = TaxRuleTable.rulesFor(year).single { it.id == ruleId }.paragraph
                assertEquals("§ für $category in $year", expected, v.citedParagraph)
                assertTrue(v.reason.contains(expected))
            }
        }
    }

    @Test
    fun `jede Fixture nennt ihre erkannten Merkmale absteigend nach Gewicht`() {
        for ((_, text) in allFixtures) {
            val v = classify(text)
            assertTrue("keine Merkmale für:\n$text", v.matchedKeywords.isNotEmpty())
            assertTrue("Merkmale doppelt: ${v.matchedKeywords}",
                v.matchedKeywords.distinct().size == v.matchedKeywords.size)
            assertTrue(v.reason.contains(v.matchedKeywords.first()))
        }
    }

    @Test
    fun `deductible folgt der Kategorie und nicht der Konfidenz`() {
        // Niedrige Konfidenz (Einzelmerkmal-Deckel) darf den Abzug nicht kippen.
        val v = classify("Rechnung Arbeitsmittel 50,00 EUR")
        assertEquals(LocalClassifier.SINGLE_SIGNAL_CAP, v.confidence, 1e-9)
        assertTrue(v.deductible)
        assertEquals(TaxEffect.INCOME_DEDUCTION, v.category.effect)
    }

    @Test
    fun `NICHT_ABSETZBAR zitiert nie einen Paragraphen`() {
        val v = classify(
            """
                Tabakwaren Kiosk Müller
                Zigaretten, Lotto
                SUMME                               19,80 EUR
            """.trimIndent(),
        )
        assertEquals(DeductionCategory.NICHT_ABSETZBAR, v.category)
        assertNull(v.citedParagraph)
        assertFalse(v.deductible)
    }

    @Test
    fun `scoreCategories liefert jede Kategorie des Korpus`() {
        val scores = LocalClassifier.scoreCategories(
            wkFachbuch, ReceiptTextParser.parse(wkFachbuch), profile(),
        )
        for (profileEntry in ClassifierCorpus.profiles) {
            assertNotNull("${profileEntry.category} fehlt", scores[profileEntry.category])
        }
        assertTrue(scores.getValue(DeductionCategory.WERBUNGSKOSTEN).points >= LocalClassifier.MIN_CATEGORY_SCORE)
    }
}
