package de.hemati.steuerapp.tax

/**
 * The document checklist a Steuerberater works through for a private
 * Einkommensteuererklärung, encoded as static data.
 *
 * It is deliberately a *list of paper*, not a list of deductions: [TaxRuleTable]
 * already says what a receipt may be deducted as, and it can only say that once
 * the user actually holds the document. This file answers the question that comes
 * first — "what do I have to fetch before I can start?" — and it is the only
 * place in the tax package that knows the difference between a document the
 * Finanzverwaltung already holds and one the user must chase.
 *
 * Sections and items follow the Berater-Unterlagenliste for Privatpersonen
 * (Abschnitt 2 des Quellberichts) one-to-one. Nothing was added that the source
 * does not list, because an item nobody can trace back to the source is an item
 * nobody re-verifies before the next filing season.
 *
 * There is no money in this file, so there are no cents; the few euro amounts that
 * would belong to individual items (Pauschbeträge, Höchstbeträge) live in
 * [TaxRuleTable] / [TaxYearConstants] and are not repeated here — a duplicated
 * figure is a figure that eventually disagrees with itself. The one exception is
 * the §46 Abs. 2 Nr. 1 EStG Grenze, which the Lohnersatzleistungen item has to
 * name to be useful: it is interpolated from
 * [MandatoryFilingCheck.WAGE_REPLACEMENT_THRESHOLD_CENTS], the single home of that
 * figure, and never written out as a literal.
 */

/**
 * The taxpayer situations a [ChecklistItem] can apply to, used by the UI to hide
 * the two thirds of the list that a given user will never need.
 *
 * This is intentionally *not* `de.hemati.steuerapp.data.db.TaxpayerType`: the tax
 * package must stay free of the data layer, and the two enums answer different
 * questions anyway. `TaxpayerType` is the one thing the profile stores about the
 * user; this is a *set* of concurrent situations — an employee who also lets a
 * flat and holds shares is EMPLOYEE, LANDLORD and INVESTOR at once. The UI maps
 * profile + receipts onto this enum.
 */
enum class TaxpayerSituation {
    /** Applies to every taxpayer; such items survive any filter. */
    EVERYONE,
    EMPLOYEE,
    PENSIONER,
    SELF_EMPLOYED,
    LANDLORD,
    INVESTOR,
}

/**
 * One document (or one bundle of documents) the user has to produce.
 *
 * @property label German name of the document, phrased the way the user will see
 *   it on the paper itself, so it can be matched against an envelope.
 * @property sourceNote the governing § or a short note on why the document is
 *   needed; null where the item is plain administrative data with no statutory
 *   anchor (e.g. the IBAN).
 * @property availableViaVaSt true when the Finanzverwaltung already holds this
 *   document electronically and it can be pulled through the vorausgefüllte
 *   Steuererklärung (VaSt/Belegabruf) instead of being hunted for — the single
 *   most useful bit in this file. Available since January 2014 for the last few
 *   years, and limited to what the reporting bodies actually transmit:
 *   Lohnsteuerbescheinigung, Rentenbezugsmitteilungen, Lohnersatzleistungen,
 *   Vorsorgeaufwendungen and — only partly — Spenden.
 *
 *   Two caveats the UI must repeat: the VaSt is an *Ausfüll- und Kontrollhilfe,
 *   not a Festsetzungsvorschlag* — the retrieved values can be wrong (typically
 *   an employer's mistake) and are meant to be corrected before filing, not
 *   accepted; and retrieving *another person's* data (spouse, or a client of a
 *   Kanzlei) additionally requires a Freischaltcode that the Finanzamt sends to
 *   that person **by post**, which takes days and must be requested in advance.
 * @property collectedByThisApp true when this app already gathers the item, so the
 *   UI can say "das erledigt diese App" instead of "das müssen Sie selbst
 *   besorgen". True only for what the pipeline really covers — Werbungskosten
 *   receipts and §35a invoices — plus the two Werbungskosten the app takes from the
 *   Steuerprofil rather than from a document: the Entfernungspauschale and the
 *   Gewerkschafts-/Berufsverbandsbeiträge. It says "the app holds the input", not
 *   "the app produces the filing figure" — the Reisekosten still need the
 *   employer's tax-free reimbursements subtracted, which the app cannot see, and
 *   §35a is computed on the gross invoice. Everything else is false on purpose:
 *   claiming coverage the app does not have is how a user ends up filing an
 *   incomplete return.
 * @property relevantFor the situations this item applies to. An item carrying
 *   [TaxpayerSituation.EVERYONE] is never filtered out.
 */
data class ChecklistItem(
    val label: String,
    val sourceNote: String?,
    val availableViaVaSt: Boolean,
    val collectedByThisApp: Boolean,
    val relevantFor: Set<TaxpayerSituation>,
)

/** One heading of the Berater-Unterlagenliste together with its items. */
data class ChecklistSection(
    val title: String,
    val items: List<ChecklistItem>,
)

/** The checklist itself, plus the two projections the UI needs. */
object DocumentChecklist {

    /**
     * The §35a payment-proof precondition, exposed on its own because it is the
     * one entry on the whole list that silently destroys a claim: Rechnung *and*
     * unbare Zahlung are both required (§35a Abs. 5 EStG), and a user who paid
     * the Handwerker in cash has nothing to file no matter how good the invoice
     * is. The UI shows it prominently and not merely as the last bullet of its
     * section.
     *
     * Declared before [sections] on purpose — an object's property initialisers
     * run in declaration order, so referencing it from an earlier property would
     * read a null.
     */
    val paymentProofWarning: ChecklistItem = ChecklistItem(
        label = "Zahlungsnachweis zu jeder Handwerker-/Dienstleistungsrechnung " +
            "(Überweisungsbeleg oder Kontoauszug) — Barzahlung wird nicht anerkannt",
        sourceNote = "§35a Abs. 5 EStG: Rechnung UND unbare Zahlung auf das Konto des " +
            "Leistenden sind beide Voraussetzung. Fehlt der Zahlungsnachweis oder wurde " +
            "bar gezahlt, entfällt die Steuerermäßigung vollständig.",
        availableViaVaSt = false,
        collectedByThisApp = false,
        relevantFor = setOf(TaxpayerSituation.EVERYONE),
    )

    /** The full checklist in the order the Berater-Unterlagenliste uses. */
    val sections: List<ChecklistSection> = listOf(
        ChecklistSection(
            title = "Stammdaten",
            items = listOf(
                ChecklistItem(
                    label = "Steuer-Identifikationsnummer",
                    sourceNote = "Auch Voraussetzung für die Registrierung zur " +
                        "vorausgefüllten Steuererklärung.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Steuernummer des zuständigen Finanzamts",
                    sourceNote = null,
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Bankverbindung (IBAN) für die Erstattung",
                    sourceNote = null,
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Familienstand und Änderungen im Jahr " +
                        "(Heirat, Geburt, Scheidung, Umzug)",
                    sourceNote = "Bestimmt Veranlagungsart, Splitting und " +
                        "Steuerklassenkombination.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Letzter Steuerbescheid und Erklärung des Vorjahres",
                    sourceNote = "Enthält Verlustvorträge, Vorauszahlungen und die vom " +
                        "Finanzamt bereits anerkannten Positionen.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Aktuelle Schreiben des Finanzamts " +
                        "(z. B. Vorauszahlungsbescheide)",
                    sourceNote = null,
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
            ),
        ),
        ChecklistSection(
            title = "Einnahmen",
            items = listOf(
                ChecklistItem(
                    label = "Lohnsteuerbescheinigung(en) des Arbeitgebers",
                    sourceNote = "§41b EStG. Liegt der Finanzverwaltung elektronisch vor " +
                        "und ist über den Belegabruf abrufbar.",
                    availableViaVaSt = true,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
                ChecklistItem(
                    label = "Rentenbezugsmitteilungen",
                    sourceNote = "§22a EStG: die Rentenversicherungsträger melden die " +
                        "Rentenbezüge direkt an die Finanzverwaltung.",
                    availableViaVaSt = true,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.PENSIONER),
                ),
                ChecklistItem(
                    label = "Bescheinigungen über Lohnersatzleistungen " +
                        "(Arbeitslosen-, Kranken-, Elterngeld)",
                    // The Grenze is interpolated from the constant, not typed out: the
                    // statute names a whole-euro figure, so the /100 is exact today,
                    // and DocumentChecklistTest pins both that and the figure itself —
                    // a future non-whole threshold would truncate DOWNWARDS here and
                    // understate the Grenze, i.e. tell the user to file needlessly.
                    sourceNote = "Steuerfrei, erhöhen aber über den Progressionsvorbehalt " +
                        "den Steuersatz (§32b EStG) — und lösen ab mehr als " +
                        "${MandatoryFilingCheck.WAGE_REPLACEMENT_THRESHOLD_CENTS / 100} € " +
                        "im Jahr die Pflicht zur Abgabe einer Steuererklärung aus " +
                        "(§46 Abs. 2 Nr. 1 EStG).",
                    availableViaVaSt = true,
                    collectedByThisApp = false,
                    relevantFor = setOf(
                        TaxpayerSituation.EMPLOYEE,
                        TaxpayerSituation.PENSIONER,
                    ),
                ),
                ChecklistItem(
                    label = "Nachweise über geldwerte Vorteile (Firmenwagen, Jobticket)",
                    sourceNote = "§8 Abs. 2 EStG.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
                ChecklistItem(
                    label = "Gewinnermittlung: Einnahmenüberschussrechnung (EÜR) " +
                        "oder Bilanz mit Gewinn- und Verlustrechnung",
                    sourceNote = "§4 Abs. 3 EStG (Anlage EÜR) bzw. §4 Abs. 1, §5 EStG. " +
                        "Diese App erfasst keine Gewinneinkünfte — sie ist auf " +
                        "Privatbelege ausgelegt.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.SELF_EMPLOYED),
                ),
            ),
        ),
        ChecklistSection(
            title = "Werbungskosten",
            items = listOf(
                ChecklistItem(
                    label = "Fahrtkosten zur Arbeit: einfache Entfernung und Zahl der " +
                        "Arbeitstage (Entfernungspauschale)",
                    sourceNote = "§9 Abs. 1 Nr. 4 EStG. Diese App berechnet den Betrag aus " +
                        "Pendelstrecke und Arbeitstagen im Steuerprofil; ein Beleg ist " +
                        "dafür nicht erforderlich.",
                    availableViaVaSt = false,
                    collectedByThisApp = true,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
                ChecklistItem(
                    label = "Rechnungen über Fortbildungs- und Studienkosten",
                    sourceNote = "§9 Abs. 1 EStG.",
                    availableViaVaSt = false,
                    collectedByThisApp = true,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
                ChecklistItem(
                    label = "Rechnungen über Arbeitsmittel (Fachliteratur, Werkzeug, " +
                        "Computer, Büromöbel)",
                    sourceNote = "§9 Abs. 1 Nr. 6 EStG; geringwertige Wirtschaftsgüter sind " +
                        "nach §6 Abs. 2 EStG sofort in vollem Umfang absetzbar, teurere " +
                        "über die Nutzungsdauer.",
                    availableViaVaSt = false,
                    collectedByThisApp = true,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
                ChecklistItem(
                    label = "Aufzeichnung der Homeoffice-Tage bzw. Nachweise zum " +
                        "häuslichen Arbeitszimmer",
                    sourceNote = "§4 Abs. 5 Satz 1 Nr. 6b und 6c i. V. m. §9 Abs. 5 EStG. " +
                        "Die Tagespauschale braucht eine nachvollziehbare Aufstellung der " +
                        "Tage — diese App erfasst sie nicht.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
                ChecklistItem(
                    label = "Reisekostenabrechnungen und Belege zu Dienstreisen",
                    sourceNote = "§9 Abs. 4a EStG. Vom Arbeitgeber steuerfrei erstattete " +
                        "Beträge sind abzuziehen.",
                    availableViaVaSt = false,
                    collectedByThisApp = true,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
                ChecklistItem(
                    label = "Beiträge zu Berufsverbänden und Gewerkschaften",
                    sourceNote = "§9 Abs. 1 Nr. 3 EStG.",
                    availableViaVaSt = false,
                    collectedByThisApp = true,
                    relevantFor = setOf(TaxpayerSituation.EMPLOYEE),
                ),
            ),
        ),
        ChecklistSection(
            title = "Sonderausgaben",
            items = listOf(
                ChecklistItem(
                    label = "Vorsorgeaufwendungen (Kranken-, Pflege-, Renten- und " +
                        "Arbeitslosenversicherung)",
                    sourceNote = "§10 Abs. 1 Nr. 2 und 3 EStG. Werden von den " +
                        "Versicherungsträgern elektronisch gemeldet und sind über den " +
                        "Belegabruf abrufbar.",
                    availableViaVaSt = true,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Riester- und Rürup-Bescheinigungen",
                    sourceNote = "§10a EStG bzw. §10 Abs. 1 Nr. 2b EStG (Anlage AV).",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Spenden: Zuwendungsbestätigungen",
                    sourceNote = "§10b EStG. Nur TEILS über den Belegabruf verfügbar — " +
                        "elektronisch gemeldet wird nur, wenn der Empfänger am Verfahren " +
                        "teilnimmt; die übrigen Bestätigungen müssen selbst beschafft werden.",
                    availableViaVaSt = true,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Gezahlte Kirchensteuer",
                    sourceNote = "§10 Abs. 1 Nr. 4 EStG. Steht auf der " +
                        "Lohnsteuerbescheinigung bzw. im Vorjahresbescheid; erstattete " +
                        "Kirchensteuer ist gegenzurechnen.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Kinderbetreuungskosten (Rechnung der Einrichtung und " +
                        "unbarer Zahlungsnachweis)",
                    sourceNote = "§10 Abs. 1 Nr. 5 EStG. Wie bei §35a wird Barzahlung " +
                        "nicht anerkannt.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Rechnungen über Steuerberatungskosten",
                    sourceNote = "Nur der auf die Einkünfteermittlung entfallende Teil ist " +
                        "abziehbar (dann als Werbungskosten bzw. Betriebsausgaben); der " +
                        "private Anteil nicht. Aufteilung mit dem Berater klären.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
            ),
        ),
        ChecklistSection(
            title = "Außergewöhnliche Belastungen",
            items = listOf(
                ChecklistItem(
                    label = "Krankheitskosten: Arzt- und Klinikrechnungen, Rezepte, " +
                        "Eigenanteile, ärztliche Verordnungen",
                    sourceNote = "§33 EStG. Wirken nur oberhalb der zumutbaren Belastung " +
                        "(§33 Abs. 3 EStG), die vom Einkommen und der Familiensituation " +
                        "abhängt — deshalb lohnt es, auch kleine Beträge zu sammeln.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Pflegekosten (Heim- und Pflegedienstrechnungen)",
                    sourceNote = "§33 EStG; alternativ der Pflege-Pauschbetrag nach " +
                        "§33b Abs. 6 EStG.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Nachweise zu einer Behinderung (Feststellungsbescheid, " +
                        "Schwerbehindertenausweis)",
                    sourceNote = "§33b EStG: der Behinderten-Pauschbetrag richtet sich nach " +
                        "dem festgestellten Grad der Behinderung.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Nachweise über Unterhaltsleistungen",
                    sourceNote = "§33a Abs. 1 EStG bzw. §10 Abs. 1a Nr. 1 EStG " +
                        "(Realsplitting, nur mit Zustimmung des Empfängers).",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
            ),
        ),
        ChecklistSection(
            title = "Haushaltsnahe Dienstleistungen und Handwerkerleistungen",
            items = listOf(
                ChecklistItem(
                    label = "Rechnungen über haushaltsnahe Dienstleistungen " +
                        "(Reinigung, Gartenpflege, Pflege- und Betreuungsleistungen)",
                    sourceNote = "§35a Abs. 2 EStG. Die Rechnung muss die Arbeitskosten " +
                        "gesondert ausweisen — nur sie sind begünstigt, Material nicht.",
                    availableViaVaSt = false,
                    collectedByThisApp = true,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Rechnungen über Handwerkerleistungen " +
                        "(Renovierung, Wartung, Reparatur in der eigenen Wohnung)",
                    sourceNote = "§35a Abs. 3 EStG. Auch hier zählen nur die gesondert " +
                        "ausgewiesenen Arbeitskosten inklusive Fahrt- und Maschinenkosten.",
                    availableViaVaSt = false,
                    collectedByThisApp = true,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                ChecklistItem(
                    label = "Nebenkostenabrechnung des Vermieters mit den darin " +
                        "enthaltenen haushaltsnahen Leistungen",
                    sourceNote = "§35a EStG: Mieter können die in der Abrechnung " +
                        "ausgewiesenen Anteile (z. B. Hausmeister, Treppenhausreinigung) " +
                        "geltend machen.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.EVERYONE),
                ),
                paymentProofWarning,
            ),
        ),
        ChecklistSection(
            title = "Kapitalerträge",
            items = listOf(
                ChecklistItem(
                    label = "Steuerbescheinigungen der Banken und Depotstellen",
                    sourceNote = "§45a Abs. 2 EStG (Anlage KAP). Nötig, sobald die " +
                        "Abgeltungsteuer überprüft oder angerechnet werden soll.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.INVESTOR),
                ),
                ChecklistItem(
                    label = "Nachweise zu ausländischen Erträgen und einbehaltener " +
                        "Quellensteuer",
                    sourceNote = "Anlage KAP bzw. KAP-INV; ausländische Depots werden nicht " +
                        "automatisch abgerechnet und müssen selbst erklärt werden.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.INVESTOR),
                ),
                ChecklistItem(
                    label = "Erteilte Freistellungsaufträge und ihre Aufteilung auf die " +
                        "Banken",
                    sourceNote = "§44a EStG. Ohne Freistellungsauftrag behält die Bank " +
                        "Abgeltungsteuer ein, obwohl der Sparerpauschbetrag noch offen ist.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.INVESTOR),
                ),
            ),
        ),
        ChecklistSection(
            title = "Vermietung und Verpachtung",
            items = listOf(
                ChecklistItem(
                    label = "Mieteinnahmen mit Mietverträgen und Mietaufstellung",
                    sourceNote = "§21 EStG (Anlage V).",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.LANDLORD),
                ),
                ChecklistItem(
                    label = "Nebenkostenabrechnungen gegenüber den Mietern",
                    sourceNote = "Umlagen sind Einnahmen, die umgelegten Kosten " +
                        "Werbungskosten — beide Seiten gehören in die Anlage V.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.LANDLORD),
                ),
                ChecklistItem(
                    label = "Nachweise zu Erhaltungsaufwand und Abschreibung " +
                        "(Handwerkerrechnungen, Kaufvertrag, Abschreibungsplan)",
                    sourceNote = "§21 i. V. m. §7 EStG. Erhaltungsaufwand wirkt sofort, " +
                        "Herstellungsaufwand nur über die AfA — die Abgrenzung entscheidet " +
                        "über Tausende Euro und gehört zum Berater.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.LANDLORD),
                ),
                ChecklistItem(
                    label = "Zinsbescheinigungen zu den Finanzierungsdarlehen",
                    sourceNote = "§9 Abs. 1 Satz 3 Nr. 1 EStG: Schuldzinsen sind " +
                        "Werbungskosten, die Tilgung nicht.",
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.LANDLORD),
                ),
                ChecklistItem(
                    label = "Grundsteuerbescheid der Gemeinde",
                    sourceNote = null,
                    availableViaVaSt = false,
                    collectedByThisApp = false,
                    relevantFor = setOf(TaxpayerSituation.LANDLORD),
                ),
            ),
        ),
    )

    /**
     * Every item the Finanzverwaltung already holds — the "you do not have to
     * look for these" list. See [ChecklistItem.availableViaVaSt] for the two
     * caveats (Ausfüllhilfe only, Freischaltcode by post for another person's
     * data) that must travel with this list wherever it is shown.
     */
    val vastItems: List<ChecklistItem> =
        sections.flatMap { section -> section.items }.filter { it.availableViaVaSt }

    /**
     * The checklist reduced to the items relevant for [situations], dropping
     * sections that end up empty.
     *
     * [TaxpayerSituation.EVERYONE] items always survive — that is what makes the
     * result non-empty even for an unknown or empty situation set, so the UI
     * never has to handle a blank checklist. Filtering is by intersection, not by
     * a single situation, because real users hold several situations at once.
     *
     * Passing [TaxpayerSituation.EVERYONE] *as a filter* is the deliberate escape
     * hatch for "show me the whole list" and returns [sections] unchanged — the one
     * place where the enum value means "this user is anybody" rather than "this item
     * concerns everybody".
     */
    fun forSituations(situations: Set<TaxpayerSituation>): List<ChecklistSection> =
        sections.mapNotNull { section ->
            val kept = section.items.filter { item -> item.matches(situations) }
            if (kept.isEmpty()) null else section.copy(items = kept)
        }

    /** True when the item applies to any of [situations], or to everyone. */
    private fun ChecklistItem.matches(situations: Set<TaxpayerSituation>): Boolean =
        TaxpayerSituation.EVERYONE in relevantFor ||
            TaxpayerSituation.EVERYONE in situations ||
            relevantFor.any { it in situations }
}
