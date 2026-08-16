package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.model.DeductionCategory

/**
 * Evidence strength of one signal. Points are the ONLY tuning knob per signal.
 *
 * Three coarse levels instead of free integers on purpose: a corpus of ~150
 * signals is only maintainable if the author picks from a tiny, well-understood
 * scale.
 *
 * The scale is calibrated against [LocalClassifier.MIN_CATEGORY_SCORE] (3):
 *  - a single [WEAK] (1) or [MEDIUM] (2) hit can NEVER produce a verdict on its own,
 *  - a single [STRONG] (4) hit can, which is why STRONG is reserved for terms that
 *    name the trade or the deduction itself.
 * That relation is the structural half of "never a confident verdict from one vague
 * keyword" and is pinned by a test in ClassifierCorpusTest.
 */
enum class SignalWeight(val points: Int) {
    /** Circumstantial: plausible for the category, but common on private receipts too. */
    WEAK(1),

    /** Ordinary evidence: a term that mostly appears in this category's documents. */
    MEDIUM(2),

    /** Near-decisive: a vendor of this trade or a term that names the deduction itself. */
    STRONG(4),
}

/**
 * One piece of textual evidence. [pattern] is matched against text that has already
 * been put through [ClassifierCorpus.normalize], so patterns MUST be written lowercase
 * and umlaut-folded (schreibe "buero", nicht "Büro"). [label] is the German word shown
 * to the user in `LocalVerdict.matchedKeywords` and must be unique across the corpus.
 *
 * The pattern is a compiled [Regex] rather than a plain string because German
 * receipts are full of compounds: a naive `contains("netto")` fires on
 * "Nettobetrag" and would veto nearly every invoice. Patterns are therefore built
 * by [ClassifierCorpus.pattern] with explicit word boundaries.
 *
 * @property hint optional German caveat appended to `LocalVerdict.reason` when this
 *   signal decided a verdict. It exists for signals that identify the right CATEGORY
 *   but not the right AMOUNT or precondition (Bewirtung is only 70 % abziehbar, a
 *   Nebenkostenabrechnung only to its certified Arbeitskostenanteil): without the
 *   caveat the user would copy the full gross into ELSTER. Like all reason text this
 *   lives here rather than in strings.xml so `tax/` stays free of Android imports.
 */
data class CategorySignal(
    val pattern: Regex,
    val weight: SignalWeight,
    val label: String,
    val hint: String? = null,
)

/**
 * Everything the classifier knows about one deduction bucket.
 *
 * @property category the bucket this profile scores for.
 * @property ruleId must resolve against TaxRuleTable.rulesFor(year).id for EVERY year in
 *   TaxRuleTable.knownYears, otherwise citedParagraph silently becomes null. Guarded by test.
 *   It must name the norm that governs the INDIVIDUAL receipt (§9 for a single
 *   Werbungskosten item), never a lump-sum alternative such as §9a.
 * @property positiveSignals evidence that the receipt belongs in [category].
 * @property negativeSignals evidence that it does NOT. A [SignalWeight.STRONG] negative is a
 *   hard veto (the category is removed from the running entirely, see [LocalClassifier]);
 *   weaker ones subtract their points, which is the right tool whenever a receipt CAN
 *   legitimately belong to the category despite the term (a Reisekostenbeleg may well
 *   mention "Diesel", a gemeinnütziger Sportverein may well issue a Spendenquittung).
 *   A hard veto is therefore only allowed where the term rules the category out no
 *   matter what else is on the document — that is what keeps a receipt from falling
 *   through to NICHT_ABSETZBAR because two categories vetoed each other.
 * @property confidenceCap hard per-category ceiling for preconditions the OCR text cannot
 *   verify (§35a needs a labour/material split and non-cash payment → 0.65).
 * @property implausibleForTaxpayerTypes TaxpayerType.name values for which this category is
 *   implausible; the raw score is halved (integer division) when the profile says so.
 */
data class CategoryProfile(
    val category: DeductionCategory,
    val ruleId: String?,
    val positiveSignals: List<CategorySignal>,
    val negativeSignals: List<CategorySignal> = emptyList(),
    val confidenceCap: Double? = null,
    val implausibleForTaxpayerTypes: Set<String> = emptySet(),
)

/**
 * The keyword corpus. Data only — no scoring logic lives here.
 *
 * Every term below is stored ALREADY NORMALISED (lowercase, umlauts folded to
 * ae/oe/ue/ss). That is why [normalize] must be applied to the OCR text and the
 * parsed vendor before any matching: the corpus never carries a "Bürobedarf"
 * spelling, only "buerobedarf". A unit test asserts `normalize(pattern) == pattern`
 * for every pattern — including the three structural §35a patterns, which live
 * outside the profiles — so a stray umlaut in the corpus fails the build instead of
 * silently never matching.
 *
 * Sources for the German tax splits encoded here (Schornsteinfeger → §35a Abs. 3,
 * Gartenpflege → §35a Abs. 2 vs. Gartenneuanlage → Abs. 3, Kinderbetreuung → §10
 * statt §35a, Verwaltergebühr nicht begünstigt) are noted at the individual signal
 * groups.
 */
object ClassifierCorpus {

    // ---- normalisation ----------------------------------------------------

    /**
     * Lowercase, umlaut-fold, collapse whitespace. Applied to OCR text AND vendor.
     *
     * Lowercasing happens FIRST so "Ä/Ö/Ü/ẞ" are folded too. Kotlin's no-arg
     * `lowercase()` is locale-invariant, which matters: a Turkish default locale
     * would otherwise turn "I" into "ı" and break every pattern.
     *
     * This is the same umlaut folding `DeductionCategory.fromClaudeString` performs,
     * but deliberately WITHOUT its additional stripping of spaces, "_", "-" and "/":
     * those exist only to match enum names and would destroy multi-word receipt
     * phrases ("in bar" → "inbar"). Dots, hyphens, ampersands and digits are kept —
     * "ver.di", "sepa-lastschrift", "c&a", "35a abs. 2" and "super e10" depend on them.
     */
    fun normalize(text: String): String =
        text.lowercase()
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
            .replace(WHITESPACE, " ")
            .trim()

    private val WHITESPACE = Regex("""\s+""")

    // ---- pattern construction --------------------------------------------

    /** Left word boundary. Plain `\b` would treat "-" as a boundary character we want. */
    private const val LEFT = "(?<![a-z0-9])"

    /** Right word boundary; keeps "netto" from firing inside "Nettobetrag". */
    private const val RIGHT = "(?![a-z0-9])"

    /**
     * Compiles a list of already-normalised terms into one alternation.
     *
     * A term is bounded on both sides by default. A leading `*` drops the left
     * boundary and a trailing `*` drops the right one, which is how German
     * compounds are covered: "ueberweis*" catches both "Überweisung" and "bitte
     * überweisen", "*schornsteinfeger*" catches "Bezirksschornsteinfegermeister",
     * "*tierarzt*" catches "Tierarztpraxis" as well as "Kleintierarzt". The markers
     * are stripped before the regex is built, so the compiled pattern stays lowercase
     * and umlaut-free (see the corpus invariant test).
     *
     * Kept separate from [signal] because three patterns are structural gates rather
     * than scored evidence and must not carry a label or a weight at all.
     */
    private fun pattern(vararg terms: String): Regex {
        val alternatives = terms.map { term ->
            val openLeft = term.startsWith("*")
            val openRight = term.endsWith("*")
            val core = term.removePrefix("*").removeSuffix("*")
            (if (openLeft) "" else LEFT) + escape(core) + (if (openRight) "" else RIGHT)
        }
        return Regex(alternatives.joinToString("|", prefix = "(?:", postfix = ")"))
    }

    /** Builds one scored signal from a list of already-normalised terms. */
    private fun signal(
        weight: SignalWeight,
        label: String,
        vararg terms: String,
        hint: String? = null,
    ): CategorySignal = CategorySignal(pattern(*terms), weight, label, hint)

    /**
     * Escapes regex metacharacters by hand instead of using [Regex.escape], whose
     * `\Q…\E` wrapper contains uppercase letters and would break the "every pattern
     * equals normalize(pattern)" corpus invariant.
     */
    private fun escape(term: String): String = buildString {
        for (c in term) {
            if (c in ".\\+*?()[]{}^$|") append('\\')
            append(c)
        }
    }

    // ---- negation guard ---------------------------------------------------

    /** How far from the match a negation cue may sit and still suppress a veto. */
    private const val NEGATION_WINDOW = 25

    /**
     * Word-bounded cues. The boundaries are essential: an unbounded "ohne" hides
     * inside "Wohnen"/"Wohnung", which appears on almost every Handwerkerrechnung.
     */
    private val NEGATION_CUES = Regex("""(?<![a-z])(?:keine|kein|nicht|ohne|ausgeschlossen)(?![a-z])""")

    /**
     * True when [pattern] matches [normalizedText] at least once WITHOUT a negation
     * cue within [NEGATION_WINDOW] characters on either side of the match.
     *
     * Without this, a perfectly good Handwerkerrechnung reading "Barzahlung nicht
     * möglich" or "keine Barzahlung" is vetoed by "barzahlung" — the single most
     * likely production bug in the §35a path. German puts the negation on either
     * side of the noun ("keine Barzahlung" vs. "Barzahlung nicht möglich"), so a
     * backwards-only window would catch just half of the real phrasings; the window
     * is kept deliberately tight so an unrelated "nicht" two lines down cannot
     * silently un-veto a genuinely cash-paid invoice.
     *
     * Used by every negative signal AND by all three §35a structural gates: a
     * receipt reading "Keine Arbeitskosten gesondert ausgewiesen" or "Zahlung ohne
     * Überweisung" must not be treated as PROOF of the very thing it denies.
     * Positive signals match plainly: "ohne Fachbuch" is not a phrase that occurs on
     * real receipts, and guarding them would only cost recall.
     */
    fun matchesUnnegated(pattern: Regex, normalizedText: String): Boolean =
        pattern.findAll(normalizedText).any { match ->
            val from = (match.range.first - NEGATION_WINDOW).coerceAtLeast(0)
            val to = (match.range.last + 1 + NEGATION_WINDOW).coerceAtMost(normalizedText.length)
            val before = normalizedText.substring(from, match.range.first)
            val after = normalizedText.substring((match.range.last + 1).coerceAtMost(to), to)
            !NEGATION_CUES.containsMatchIn(before) && !NEGATION_CUES.containsMatchIn(after)
        }

    // ---- §35a structural evidence ----------------------------------------
    //
    // All three patterns describe PRECONDITIONS of §35a Abs. 5 EStG, not evidence
    // that a begünstigte Leistung exists. They are therefore deliberately NOT
    // registered as positive signals in any profile: "Zahlung girocard" appears on a
    // large share of all German receipts, and scoring it would turn every card
    // receipt into a Handwerkerleistung. [LocalClassifier] consumes them as gates —
    // cash disqualifies, non-cash + Arbeitskosten lift the "unproven" confidence cap.

    /**
     * Cash-payment indicators. §35a Abs. 5 Satz 3 EStG makes UNBARE Zahlung a
     * statutory precondition, so cash is not a scoring penalty but a structural
     * disqualifier — [LocalClassifier] gates on it and says so in German in the
     * verdict.
     */
    val cashPaymentPattern: Regex = pattern(
        "barzahlung*", "barverkauf", "barkasse", "bar bezahlt", "bar gezahlt",
        "bar erhalten", "bar kassiert", "bar quittiert", "in bar", "zahlart bar",
        "zahlungsart bar", "betrag dankend erhalten",
    )

    /**
     * Non-cash payment indicators — the positive half of the same §35a precondition.
     * "ueberweis*" is intentionally a stem so it catches "Überweisung" and
     * "bitte überweisen" alike.
     */
    val nonCashPaymentPattern: Regex = pattern(
        "ueberweis*", "bankeinzug", "lastschrift", "sepa-lastschrift", "dauerauftrag",
        "iban", "bic", "bargeldlos", "unbar*", "ec-karte", "girocard", "kartenzahlung",
        "kreditkarte", "paypal", "zahlbar innerhalb",
    )

    /**
     * A separately stated Arbeitskosten/Lohnanteil line — the third §35a
     * precondition. Only labour, travel and machine costs are begünstigt, so an
     * invoice without such a line cannot be filed at its gross amount.
     */
    val labourCostPattern: Regex = pattern(
        "arbeitskosten", "arbeitslohn", "lohnanteil", "lohnkosten", "montagekosten",
        "anfahrtskosten", "anfahrtspauschale", "arbeitszeit", "arbeitsstunden",
        "monteurstunden", "regiestunden", "gesellenstunde*", "meisterstunde*",
        "stundensatz", "stundenlohn", "dienstleistungsanteil",
    )

    /** The three gates above, exposed as a group so the corpus test can check them. */
    val structuralPatterns: List<Regex> =
        listOf(cashPaymentPattern, nonCashPaymentPattern, labourCostPattern)

    // ---- shared private-spending core ------------------------------------
    //
    // The same ~80 vendors veto most deductible categories, so they are defined
    // once here and reused. They are ALSO the positive evidence of the explicit
    // NICHT_ABSETZBAR bucket — the very same list, read in the other direction.

    private val PRIVATE_SUPERMARKET = pattern(
        "rewe", "edeka", "aldi", "lidl", "penny", "kaufland", "tegut", "famila",
        "nahkauf", "netto marken-discount",
    )

    private val PRIVATE_FOOD_SHOPS = pattern(
        "getraenkemarkt", "trinkgut", "getraenke hoffmann", "baeckerei", "konditorei",
        "metzgerei", "fleischerei",
    )

    private val PRIVATE_GASTRO = pattern(
        "imbiss", "doener", "pizzeria", "restaurant", "gaststaette", "gasthof",
        "mcdonald*", "burger king", "kfc", "subway", "starbucks", "nordsee", "eiscafe",
    )

    private val PRIVATE_LEISURE = pattern(
        "kino", "cinemaxx", "cineplex", "netflix", "spotify", "tabakwaren",
        "lottoannahme", "spielhalle", "wettbuero",
    )

    private val PRIVATE_FUEL = pattern(
        "tankstelle", "aral", "shell", "esso", "avia", "totalenergies",
        "star tankstelle", "jet tankstelle", "super e10", "kraftstoff", "waschanlage",
    )

    private val PRIVATE_DROGERIE = pattern(
        "drogerie", "rossmann", "dm-drogerie", "mueller drogeriemarkt", "parfuemerie",
        "douglas", "friseur", "nagelstudio", "sonnenstudio", "fitnessstudio", "mcfit",
    )

    private val PRIVATE_APPAREL = pattern(
        "zalando", "primark", "deichmann", "h&m", "c&a", "spielwaren",
        "geschenkartikel", "floristik",
    )

    /**
     * Veterinary vendors and services. Tierarztkosten für Haustiere sind private
     * Lebenshaltungskosten (§12 Nr. 1 EStG) und keine außergewöhnliche Belastung.
     *
     * Every term is open on BOTH sides where a compound is realistic: real invoices
     * are headed "Tierarztpraxis", "Kleintierpraxis am Stadtpark" or "Tierärztliche
     * Gemeinschaftspraxis", none of which a right-bounded "tierarzt" can match —
     * while the §33 positives "gemeinschaftspraxis" and "praxis dr. med*" fire on
     * all three.
     */
    private val PRIVATE_VET = pattern(
        "*tierarzt*", "*tieraerztlich*", "*tierklinik*", "*tiermedizin*",
        "*tierheilpraktiker*", "*tierapotheke*", "*kleintier*", "*tierpraxis*",
        "veterinaer*", "med. vet", "wurmkur", "haustier*", "tierhalter",
    )

    /**
     * The shared veto block, labelled per category.
     *
     * The "– schließt X aus" suffix exists because [CategorySignal.label] must be
     * unique corpus-wide (a test guards it) and this block appears in five
     * profiles. Negative labels are never listed in `LocalVerdict.matchedKeywords`,
     * but they are still written as readable German in case a future debug screen
     * shows them.
     *
     * [includeGastro] and [includeFuel] exist because Gastronomie and Tankstelle are
     * the two vendor groups that CAN legitimately produce a Werbungskosten receipt:
     * a Bewirtungsbeleg is issued by a restaurant and the fuel for a Dienstfahrt is
     * bought at a filling station (§9 Abs. 1 EStG). Hard-vetoing them there reported
     * genuine business travel and Bewirtung as "nicht absetzbar" at 0.45 confidence.
     * For §10/§33/§35a they stay hard vetoes: a restaurant bill is never a
     * haushaltsnahe Dienstleistung.
     */
    private fun privateSpendingVetoes(
        kategorie: String,
        includeGastro: Boolean = true,
        includeFuel: Boolean = true,
    ): List<CategorySignal> = buildList {
        add(CategorySignal(PRIVATE_SUPERMARKET, SignalWeight.STRONG, "Supermarkt/Discounter – schließt $kategorie aus"))
        add(CategorySignal(PRIVATE_FOOD_SHOPS, SignalWeight.STRONG, "Getränke-/Back-/Fleischwaren – schließt $kategorie aus"))
        if (includeGastro) {
            add(CategorySignal(PRIVATE_GASTRO, SignalWeight.STRONG, "Gastronomie – schließt $kategorie aus"))
        }
        add(CategorySignal(PRIVATE_LEISURE, SignalWeight.STRONG, "Freizeit/Unterhaltung – schließt $kategorie aus"))
        if (includeFuel) {
            add(CategorySignal(PRIVATE_FUEL, SignalWeight.STRONG, "Tankstelle/Kraftstoff – schließt $kategorie aus"))
        }
        add(CategorySignal(PRIVATE_DROGERIE, SignalWeight.STRONG, "Drogerie/Körperpflege – schließt $kategorie aus"))
        add(CategorySignal(PRIVATE_APPAREL, SignalWeight.STRONG, "Bekleidung/Spielwaren – schließt $kategorie aus"))
    }

    /**
     * Vetoes shared by BOTH §35a buckets.
     *
     * They MUST be shared: a veto that only covers Abs. 3 does not protect the user,
     * it merely reroutes the receipt into Abs. 2, which carries the higher cap
     * (€4.000 vs €1.200) and the higher confidence. A Kfz-Inspektion used to arrive
     * as "haushaltsnahe Dienstleistung, 0.65" for exactly that reason.
     *
     *  - Kfz work is not performed "in einem Haushalt des Steuerpflichtigen"
     *    (§35a Abs. 3 Satz 1 / Abs. 2 Satz 1 EStG).
     *  - Neubaumaßnahmen sind ausgeschlossen (BMF-Schreiben v. 09.11.2016 Rz. 21).
     *  - Ein reiner Material- oder Warenkauf ist gar kein §35a-Fall.
     *  - Leistungen außerhalb des Haushalts (Wäscherei, Textilreinigung) ebenso.
     */
    private fun section35aVetoes(kategorie: String): List<CategorySignal> = listOf(
        // Plain "material" is deliberately absent: every genuine Handwerkerrechnung
        // lists a Materialanteil next to the Arbeitskosten.
        signal(
            SignalWeight.STRONG, "Material-/Warenkauf ohne Leistung – schließt $kategorie aus",
            "baumarkt", "hornbach", "bauhaus", "obi bau", "toom baumarkt", "hagebau",
            "hellweg", "globus baumarkt", "gartencenter", "pflanzenmarkt",
            "baustoffhandel", "nur material", "materialrechnung", "materiallieferung",
            "warenlieferung", "selbstabholung", "abholung im markt", "amazon", "ebay",
        ),
        signal(
            SignalWeight.STRONG, "Kfz-Leistung – schließt $kategorie aus",
            "kfz", "kfz-werkstatt", "autowerkstatt", "autohaus", "kfz-inspektion",
            "hauptuntersuchung", "abgasuntersuchung", "tuev-plakette", "oelwechsel",
            "reifenwechsel", "reifenmontage", "fahrzeugschein", "pkw", "motorrad",
            "wohnmobil",
        ),
        signal(
            SignalWeight.STRONG, "Neubau/Planung – schließt $kategorie aus",
            "neubau", "rohbau", "bauantrag", "gutachten", "wertgutachten", "statiker",
            "architekturbuero", "architektenhonorar", "planungsleistung",
            "erstinstallation",
        ),
        signal(
            SignalWeight.STRONG, "Leistung außer Haus – schließt $kategorie aus",
            "textilreinigung", "chemische reinigung", "waescherei",
        ),
    )

    // ---- the profiles -----------------------------------------------------

    /** All buckets, including an explicit NICHT_ABSETZBAR bucket for private spend. */
    val profiles: List<CategoryProfile> = listOf(

        // ---------------------------------------------------------------- §9
        // ruleId points at the generic §9 rule, NOT at the §9a Pauschbetrag: §9a is
        // the lump-sum ALTERNATIVE to itemising and must never be cited as the norm
        // for an individual Arbeitsmittel, Fachbuch or Gewerkschaftsbeitrag.
        CategoryProfile(
            category = DeductionCategory.WERBUNGSKOSTEN,
            ruleId = "werbungskosten_generic",
            positiveSignals = listOf(
                // The document names the deduction itself — kept separate from
                // "Arbeitsmittel" so the two can be weighted and read independently.
                signal(SignalWeight.STRONG, "Werbungskosten-Angabe", "werbungskosten", "anlage n"),
                signal(SignalWeight.STRONG, "Arbeitsmittel", "arbeitsmittel"),
                signal(
                    SignalWeight.STRONG, "Fachliteratur",
                    "fachbuch*", "fachliteratur", "fachzeitschrift*", "beck-shop", "c.h. beck",
                    "lehmanns media", "schweitzer fachinformationen",
                ),
                signal(
                    SignalWeight.STRONG, "Berufskleidung",
                    "arbeitskleidung", "berufskleidung", "berufsbekleidung", "schutzkleidung",
                    "sicherheitsschuhe", "arbeitsschuhe", "arbeitshose", "arbeitsjacke",
                    "warnweste", "laborkittel", "engelbert strauss", "strauss workwear",
                    "workwear", "arbeitsschutz-shop", "reinigung berufskleidung",
                ),
                // Only terms that are berufsbezogen by construction stay STRONG.
                signal(
                    SignalWeight.STRONG, "Berufliche Fortbildung",
                    "fortbildung*", "weiterbildung*", "schulung*", "lehrgang*",
                    "pruefungsgebuehr", "zertifizierung", "umschulung", "meisterkurs",
                    "fachtagung", "kongressgebuehr", "tagungsgebuehr", "zweitstudium",
                    "masterstudium", "haufe akademie", "ihk akademie", "ihk-bildungszentrum",
                    "tuev akademie", "bildungswerk", "fortbildungsinstitut",
                ),
                // Weak on purpose: "Seminar", "Kursgebühr" and every Volkshochschule
                // programme are at least as often private Liebhaberei (Yoga, Töpfern)
                // as berufliche Fortbildung, and §9 Abs. 1 EStG requires berufliche
                // Veranlassung. At WEAK such a receipt can no longer become a verdict
                // on its own — it only reinforces other, berufsbezogene evidence.
                signal(
                    SignalWeight.WEAK, "Kurs-/Seminargebühr (Zweck offen)",
                    "seminar*", "kursgebuehr", "kursbeitrag", "teilnahmegebuehr",
                    "sprachkurs", "volkshochschule", "bildungszentrum",
                    hint = "Kurs- und Seminargebühren sind nur bei beruflicher " +
                        "Veranlassung Werbungskosten (§9 Abs. 1 EStG); privat " +
                        "veranlasste Kurse sind nicht abziehbar.",
                ),
                signal(
                    SignalWeight.STRONG, "Berufsverband/Gewerkschaft",
                    "gewerkschaft*", "ver.di", "verdi", "ig metall", "ig bce", "ig bau", "dgb",
                    "marburger bund", "beamtenbund", "aerztekammer", "rechtsanwaltskammer",
                    "steuerberaterkammer", "architektenkammer", "ingenieurkammer",
                    "apothekerkammer", "psychotherapeutenkammer", "berufsverband", "fachverband",
                    "bundesverband", "kammerbeitrag", "lohnsteuerhilfeverein",
                    "mitgliedsbeitrag gewerkschaft", "beitrag berufsverband",
                ),
                signal(
                    SignalWeight.STRONG, "Bürobedarf-Händler",
                    "buerobedarf", "otto office", "viking direkt", "printus", "office discount",
                    "schaefer shop", "staples",
                ),
                signal(
                    SignalWeight.MEDIUM, "Büromaterial",
                    "bueromaterial", "druckerpapier", "druckerpatrone*", "tintenpatrone*",
                    "toner", "tonerkartusche",
                ),
                // Weak: a laptop is bought privately far more often than for work.
                signal(
                    SignalWeight.WEAK, "IT-Arbeitsmittel",
                    "laptop", "notebook", "monitor", "dockingstation", "usb-stick",
                    "festplatte", "drucker",
                ),
                signal(SignalWeight.MEDIUM, "Büromöbel", "buerostuhl", "schreibtisch", "aktenschrank"),
                // Strong: this vocabulary only appears when the document itself states
                // a business trip, and it is the evidence that lets a fuel or hotel
                // receipt out of the private bucket.
                signal(
                    SignalWeight.STRONG, "Dienstreise/Reisekosten",
                    "dienstreise", "dienstfahrt", "geschaeftsreise", "auswaertstaetigkeit",
                    "reisekosten", "reisekostenabrechnung", "kilometergeld", "tagegeld",
                    "verpflegungsmehraufwand",
                ),
                // §4 Abs. 5 Satz 1 Nr. 2 i. V. m. §9 Abs. 5 EStG: dem Grunde nach
                // abziehbar, der Höhe nach nur zu 70 % — daher der Hinweis.
                signal(
                    SignalWeight.STRONG, "Bewirtung mit geschäftlichem Anlass",
                    "bewirtungsbeleg", "bewirtungsaufwendungen", "bewirtungskosten",
                    "geschaeftsessen", "bewirtete personen", "anlass der bewirtung",
                    "geschaeftlicher anlass",
                    hint = "Bewirtungskosten sind nur zu 70 % abziehbar " +
                        "(§4 Abs. 5 Satz 1 Nr. 2 i. V. m. §9 Abs. 5 EStG); Anlass und " +
                        "Teilnehmer müssen auf dem Beleg vermerkt sein.",
                ),
                // Weak: a Bahnticket is private unless something else says otherwise.
                signal(
                    SignalWeight.WEAK, "Fahrkarte",
                    "fahrkarte", "bahnfahrkarte", "bahnticket", "zugticket", "bahncard",
                    "deutschlandticket", "jobticket", "flugticket", "bordkarte",
                    "deutsche bahn", "db fernverkehr", "db vertrieb", "fahrtkosten",
                ),
                signal(SignalWeight.WEAK, "Übernachtung", "uebernachtung*", "hotelrechnung"),
                signal(SignalWeight.MEDIUM, "Entfernungspauschale", "entfernungspauschale", "pendlerpauschale"),
                signal(
                    SignalWeight.MEDIUM, "Arbeitszimmer/Homeoffice",
                    "arbeitszimmer", "haeusliches arbeitszimmer", "homeoffice*", "tagespauschale",
                ),
                signal(
                    SignalWeight.MEDIUM, "Doppelte Haushaltsführung",
                    "doppelte haushaltsfuehrung", "zweitwohnung", "umzugskostenpauschale",
                    "berufsbedingter umzug", "umzug aus beruflichen gruenden",
                ),
                signal(
                    SignalWeight.STRONG, "Bewerbungskosten",
                    "bewerbung*", "vorstellungsgespraech", "fuehrungszeugnis", "beglaubigte kopie",
                ),
                // Strong: the term names the deduction (€16 Pauschale) and appears on
                // no other kind of document.
                signal(
                    SignalWeight.STRONG, "Kontoführungsgebühr",
                    "kontofuehrungsgebuehr", "kontofuehrung", "kontoentgelt",
                ),
                // Weak: "Werkzeug" is the classic dual-use purchase.
                signal(SignalWeight.WEAK, "Werkzeug", "werkzeug*", "arbeitsgeraet", "messgeraet"),
                signal(SignalWeight.WEAK, "Steuerberatung", "steuerberatungskosten"),
            ),
            negativeSignals = privateSpendingVetoes(
                "Werbungskosten",
                // See privateSpendingVetoes: fuel and gastro receipts are the two
                // commonest GENUINE §9 travel documents, so they may not be vetoed
                // here. The private case is still carried by the NICHT_ABSETZBAR
                // bucket, which scores the same vendors positively.
                includeGastro = false,
                includeFuel = false,
            ) + listOf(
                // §10 Abs. 1 Nr. 7 EStG: Erstausbildung is a Sonderausgabe, never §9.
                signal(
                    SignalWeight.STRONG, "Erstausbildung – schließt Werbungskosten aus",
                    "erstausbildung", "erststudium", "berufsausbildung",
                ),
                // Conscious precision-over-recall trade-off: costs recall on a genuine
                // work laptop bought at Media Markt.
                signal(
                    SignalWeight.STRONG, "Elektronikmarkt – schließt Werbungskosten aus",
                    "media markt", "mediamarkt", "saturn",
                ),
                // Graded, NOT a veto: a Reisekostenabrechnung legitimately lists
                // "Diesel". Two points are enough to keep a bare fuel purchase out of
                // §9 while a documented Dienstfahrt survives.
                signal(
                    SignalWeight.MEDIUM, "Kraftstoff privat – dämpft Werbungskosten",
                    "benzin", "diesel",
                ),
                signal(
                    SignalWeight.STRONG, "Spende/Kirchensteuer – schließt Werbungskosten aus",
                    "zuwendungsbestaetigung", "kirchensteuer",
                ),
                signal(
                    SignalWeight.STRONG, "Urlaub/Privatfeier – schließt Werbungskosten aus",
                    "reisebuero", "pauschalreise", "ferienwohnung", "urlaubsreise", "kreuzfahrt",
                    "kindergeburtstag", "weihnachtsgeschenk",
                ),
                signal(
                    SignalWeight.STRONG, "Kinderbetreuung – schließt Werbungskosten aus",
                    "kindertagesstaette",
                ),
            ),
            // A pensioner has no Arbeitsmittel/Fortbildung in the typical case, but
            // Werbungskosten are not impossible for them (§9a Nr. 3) — halve, never veto.
            implausibleForTaxpayerTypes = setOf("PENSIONER"),
        ),

        // --------------------------------------------------------------- §10
        CategoryProfile(
            category = DeductionCategory.SONDERAUSGABEN,
            ruleId = "sonderausgaben_generic",
            positiveSignals = listOf(
                signal(
                    SignalWeight.STRONG, "Spende/Zuwendung",
                    "spende*", "zuwendungsbestaetigung", "zuwendung", "geldzuwendung", "10b estg",
                ),
                signal(
                    SignalWeight.STRONG, "Gemeinnützige Organisation",
                    "unicef", "unhcr", "aerzte ohne grenzen", "welthungerhilfe",
                    "brot fuer die welt", "misereor", "caritas", "diakonie",
                    "deutsches rotes kreuz", "drk", "malteser", "johanniter",
                    "arbeiter-samariter-bund", "sos-kinderdorf", "dkms", "deutsche krebshilfe",
                    "krebshilfe", "kindernothilfe", "plan international", "world vision",
                    "terre des hommes", "dlrg", "nabu", "tierschutzverein", "tierheim",
                    "aktion mensch",
                ),
                signal(
                    SignalWeight.MEDIUM, "Gemeinnützigkeit bescheinigt",
                    "gemeinnuetzig*", "mildtaetig*", "steuerbeguenstigte zwecke",
                    "freistellungsbescheid", "nach amtlichem muster",
                ),
                // Weak: "Stiftung" is also half of every company name.
                signal(SignalWeight.WEAK, "Stiftung/Förderverein", "stiftung", "foerderverein"),
                signal(
                    SignalWeight.STRONG, "Kirchliche Einrichtung",
                    "kirchengemeinde", "evangelische kirche*", "katholische kirche*", "erzbistum",
                    "bistum", "landeskirche", "pfarramt", "juedische gemeinde",
                    "kirchenbeitragsstelle",
                ),
                signal(
                    SignalWeight.MEDIUM, "Kirchensteuer",
                    "kirchensteuer", "kirchgeld", "kirchenbeitrag", "kultussteuer",
                ),
                signal(
                    SignalWeight.STRONG, "Altersvorsorge",
                    "riester*", "ruerup", "basisrente", "altersvorsorge*",
                ),
                signal(
                    SignalWeight.MEDIUM, "Vorsorgeaufwand",
                    "anlage av", "vorsorgeaufwendungen", "anlage vorsorgeaufwand",
                    "freiwillige rentenversicherung", "rentenversicherungsbeitrag",
                ),
                signal(
                    SignalWeight.STRONG, "Kranken-/Pflegeversicherung",
                    "krankenversicherung*", "pflegeversicherung", "pflegepflichtversicherung",
                    "basisabsicherung", "kv-beitrag", "zusatzbeitrag", "techniker krankenkasse",
                    "aok", "barmer", "knappschaft", "debeka",
                ),
                signal(
                    SignalWeight.STRONG, "Haftpflicht-/Unfallversicherung",
                    "*haftpflichtversicherung", "privathaftpflicht", "unfallversicherung",
                    "berufsunfaehigkeitsversicherung", "risikolebensversicherung",
                    "sterbegeldversicherung",
                ),
                // §10 Abs. 1 Nr. 5 EStG verdrängt §35a (§35a Abs. 5 Satz 1).
                signal(
                    SignalWeight.STRONG, "Kinderbetreuung",
                    "kita", "kita-beitrag", "kindergarten", "waldorfkindergarten",
                    "kindertagesstaette", "kinderkrippe", "tagesmutter", "kindertagespflege",
                    "hortbeitrag",
                ),
                signal(
                    SignalWeight.MEDIUM, "Betreuungsentgelt",
                    "elternbeitrag", "betreuungsentgelt", "ganztagsbetreuung",
                    "kinderbetreuung", "kinderbetreuungskosten",
                ),
                // §10 Abs. 1 Nr. 7 EStG — Erstausbildung, im Gegensatz zur Fortbildung.
                signal(
                    SignalWeight.STRONG, "Erstausbildung/Studium",
                    "erstausbildung", "erststudium", "berufsausbildung", "ausbildungskosten",
                    "studiengebuehren", "semesterbeitrag", "schulgeld", "privatschule",
                    "ersatzschule", "studentenwerk", "studierendensekretariat",
                ),
                signal(
                    SignalWeight.MEDIUM, "Sonderausgaben allgemein",
                    "sonderausgaben", "anlage sonderausgaben", "unterhaltsleistungen",
                    "realsplitting", "anlage u",
                ),
            ),
            negativeSignals = privateSpendingVetoes("Sonderausgaben") + listOf(
                signal(
                    SignalWeight.STRONG, "Nicht begünstigte Versicherung – schließt Sonderausgaben aus",
                    "hausratversicherung", "rechtsschutzversicherung", "kaskoversicherung",
                    "vollkasko", "teilkasko", "wohngebaeudeversicherung", "gebaeudeversicherung",
                    "reiseruecktrittsversicherung", "reiseversicherung", "handyversicherung",
                    "elektronikversicherung",
                ),
                // §10b Abs. 1 Satz 8 EStG schließt nur MITGLIEDSBEITRÄGE an Vereine
                // aus, die den Sport, kulturelle Betätigungen oder Freizeitzwecke
                // fördern — SPENDEN an denselben Verein bleiben voll abziehbar. Daher
                // graded statt Veto: zwei Punkte drücken einen reinen Mitgliedsbeitrag
                // unter die Schwelle, vernichten aber keine Zuwendungsbestätigung.
                signal(
                    SignalWeight.MEDIUM, "Freizeitverein-Mitgliedsbeitrag – dämpft Sonderausgaben",
                    "sportverein", "karnevalsverein", "musikverein", "gesangverein",
                    "heimatverein", "kegelclub",
                ),
                // "aktion mensch" is NOT here: the Soziallotterie also issues proper
                // Zuwendungsbestätigungen for donations. Only the lottery ticket itself
                // is not a Spende.
                signal(
                    SignalWeight.STRONG, "Kein Spendennachweis – schließt Sonderausgaben aus",
                    "lotterielos", "losnummer", "gewinnspiel", "kollekte", "trinkgeld",
                ),
                // Fortbildung ist §9 (unbegrenzt), nicht §10 — die Umkehrung des
                // Erstausbildungs-Vetos bei den Werbungskosten.
                signal(
                    SignalWeight.STRONG, "Fortbildung – schließt Sonderausgaben aus",
                    "fortbildung", "weiterbildung", "umschulung", "zweitstudium", "masterstudium",
                ),
            ),
        ),

        // --------------------------------------------------------------- §33
        CategoryProfile(
            category = DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN,
            ruleId = "aussergewoehnliche_belastungen_generic",
            positiveSignals = listOf(
                signal(
                    SignalWeight.STRONG, "Arztpraxis/Klinik",
                    "arzt", "arztpraxis", "hausarztpraxis", "facharztpraxis", "zahnarztpraxis",
                    "gemeinschaftspraxis", "praxis dr. med*", "mvz",
                    "medizinisches versorgungszentrum", "klinikum", "klinik", "krankenhaus",
                    "universitaetsklinikum", "radiologie", "urologie", "gynaekologie",
                    "augenarzt", "hautarzt", "zahnarzt", "kieferorthopaedie", "orthopaedie*",
                    "laborrechnung",
                ),
                signal(
                    SignalWeight.STRONG, "Heilmittel-Praxis",
                    "physiotherapie", "krankengymnastik", "ergotherapie", "logopaedie",
                    "podologie", "manuelle therapie", "orthopaedietechnik", "dentallabor",
                    "zahntechnik",
                ),
                // Weak: Heilpraktikerleistungen sind nur bei Verordnung abziehbar.
                signal(SignalWeight.WEAK, "Heilpraktiker", "heilpraktiker"),
                signal(
                    SignalWeight.STRONG, "Apotheke/Sanitätshaus",
                    "apotheke", "sanitaetshaus", "optiker", "fielmann", "apollo optik",
                    "amplifon", "geers",
                ),
                // Bare "verordnung" is gone: it fires on the DSGVO footer
                // "Verordnung (EU) 2016/679", which is printed on a large share of
                // German invoices. Only the ärztliche wording counts.
                signal(
                    SignalWeight.MEDIUM, "Ärztliche Verordnung",
                    "rezept*", "aerztliche verordnung", "aerztlicher verordnung",
                    "aerztlich verordnet", "verordnung nr", "heilmittelverordnung",
                    "kassenrezept", "attest*", "amtsaerztliches attest",
                ),
                signal(SignalWeight.MEDIUM, "Gebührenordnung/PZN", "goae", "goz", "pzn"),
                signal(
                    SignalWeight.MEDIUM, "Zuzahlung/Eigenanteil",
                    "zuzahlung", "eigenanteil", "krankheitskosten",
                    "aussergewoehnliche belastung*", "zumutbare belastung",
                ),
                signal(SignalWeight.MEDIUM, "Zahnersatz", "zahnersatz", "zahnkrone", "implantat"),
                // Weak: Prophylaxe/Zahnreinigung sind meist reine Selbstzahlerleistung.
                signal(SignalWeight.WEAK, "Zahnprophylaxe", "prophylaxe", "zahnreinigung"),
                signal(
                    SignalWeight.MEDIUM, "Sehhilfe/Hörgerät",
                    "sehhilfe", "gleitsicht*", "brillenglaeser", "brillengestell",
                    "kontaktlinsen", "hoergeraet*",
                ),
                signal(
                    SignalWeight.MEDIUM, "Hilfsmittel",
                    "hilfsmittel", "heilmittel", "einlagen", "orthese", "prothese", "rollstuhl",
                ),
                signal(SignalWeight.MEDIUM, "Medikament", "medikament*", "arzneimittel"),
                signal(
                    SignalWeight.MEDIUM, "Stationär/Kur/Reha",
                    "stationaerer aufenthalt", "anschlussheilbehandlung", "krankentransport",
                    "kuraufenthalt", "badekur", "kurklinik", "rehaklinik", "reha-klinik",
                    "sanatorium",
                ),
                signal(
                    SignalWeight.MEDIUM, "Pflegekosten",
                    "pflegegrad", "pflegekosten", "pflegeheim", "seniorenheim", "altenheim",
                    "haushaltsersparnis", "behindertenpauschbetrag", "schwerbehindertenausweis",
                ),
                signal(SignalWeight.WEAK, "HNO", "hno"),
            ),
            negativeSignals = privateSpendingVetoes("außergewöhnliche Belastungen") + listOf(
                // Vetoed hard because "tierarzt" contains "arzt" and every vet invoice
                // matches the §33 positives "gemeinschaftspraxis"/"praxis dr. med*".
                CategorySignal(
                    PRIVATE_VET,
                    SignalWeight.STRONG,
                    "Tiermedizin – schließt außergewöhnliche Belastungen aus",
                ),
                signal(
                    SignalWeight.STRONG, "Wellness/Kosmetik – schließt außergewöhnliche Belastungen aus",
                    "kosmetik*", "wellness*", "sauna", "solarium", "yoga",
                    "schoenheitsoperation", "botox", "bleaching", "zahnaufhellung",
                    "faltenbehandlung", "haartransplantation",
                ),
                signal(
                    SignalWeight.STRONG, "Nahrungsergänzung – schließt außergewöhnliche Belastungen aus",
                    "nahrungsergaenzung*", "vitaminpraeparat",
                ),
                // "ohne staerke"/"ohne sehstaerke" instead of the three-word phrase
                // "sonnenbrille ohne staerke": real receipts put the brand between the
                // words ("Sonnenbrille Ray-Ban ohne Stärke"), which a literal
                // three-word alternation can never match.
                signal(
                    SignalWeight.STRONG, "Körperpflege/Baby – schließt außergewöhnliche Belastungen aus",
                    "windeln", "babynahrung", "zahnpasta", "shampoo", "duschgel", "sonnencreme",
                    "ohne staerke", "ohne sehstaerke", "trinkgeld",
                ),
            ),
        ),

        // --------------------------------------------------------- §35a Abs. 3
        // Listed BEFORE Abs. 2 so that a near-tie inside §35a goes to the
        // Handwerkerleistung: Abs. 3 has its own, lower cap (€1.200 vs €4.000) and
        // the Finanzamt expects the two amounts split.
        CategoryProfile(
            category = DeductionCategory.HANDWERKERLEISTUNGEN,
            ruleId = "handwerkerleistungen_35a3",
            positiveSignals = listOf(
                // "galabau", "landschaftsbau" and "gartenbau" are deliberately NOT
                // here: BFH VI R 61/10 splits the Garten case by ACTIVITY, not by
                // trade name — regelmäßige Pflege ist Abs. 2, nur die Neuanlage ist
                // Abs. 3. A GaLaBau vendor doing pure Rasenmähen used to win Abs. 3 on
                // the near-tie and lose the user €2.800 of Höchstbetrag.
                signal(
                    SignalWeight.STRONG, "Handwerksbetrieb",
                    "handwerk*", "malerbetrieb", "malermeister", "maler und lackierer", "maler",
                    "elektriker", "elektroinstallation", "elektrotechnik", "elektromeister",
                    "elektrobetrieb", "sanitaer", "shk", "heizungsbau", "heizungstechnik",
                    "klempnerei", "installateur", "dachdeckerei", "dachdeckermeister", "zimmerei",
                    "schreinerei", "tischlerei", "fliesenleger", "fliesenfachbetrieb",
                    "bodenleger", "parkettleger", "glaserei", "schlosserei", "metallbau",
                    "trockenbau", "stuckateur", "estrich", "geruestbau", "rolladenbau",
                    "fensterbau", "kuechenmontage", "schluesseldienst", "solarteur", "ofenbau",
                    "raumausstatter",
                ),
                signal(
                    SignalWeight.STRONG, "Handwerkliche Arbeiten",
                    "malerarbeiten", "streicharbeiten", "streichen", "tapezieren",
                    "tapezierarbeiten", "lackierarbeiten", "verputzen", "putzarbeiten",
                    "fliesenarbeiten", "verlegearbeiten", "bodenbelagsarbeiten", "elektroarbeiten",
                    "installationsarbeiten", "sanitaerarbeiten", "heizungsinstallation",
                    "pflasterarbeiten", "erdarbeiten", "zaunbau", "gartenneuanlage",
                    "gartengestaltung", "kehrarbeiten", "dichtheitspruefung",
                ),
                // Only terms that describe work on the BUILDING stay strong.
                signal(
                    SignalWeight.STRONG, "Bauliche Instandsetzung",
                    "instandsetzung", "instandhaltung", "*renovierung*", "modernisierung",
                    "*sanierung*", "heizungswartung", "thermenwartung", "heizungscheck",
                    "aufzugswartung", "rohrbruch", "dachreparatur",
                ),
                // ONE weak signal, not three: repair, maintenance and assembly wording
                // says nothing about WHERE the work happened, and a signal counts once
                // per receipt — so an office copier contract reading "Wartungsvertrag,
                // Montage, Reparatur" cannot stack three hints into a verdict.
                // "austausch" and "kundendienst" are gone entirely: "Austausch nur mit
                // Kassenbon" and "Kundendienst: 0800…" are boilerplate printed by
                // clothing shops and online retailers. §35a Abs. 3 Satz 1 EStG requires
                // the Leistung "in einem Haushalt des Steuerpflichtigen", which a bike,
                // phone or sofa repair does not satisfy.
                signal(
                    SignalWeight.WEAK, "Reparatur/Wartung/Montage (Ort offen)",
                    "reparatur*", "repariert", "ausbesserung",
                    "wartungsarbeiten", "wartungsvertrag",
                    "montage", "montagearbeiten", "monteur",
                    hint = "Begünstigt ist nur eine Leistung IM Haushalt " +
                        "(§35a Abs. 3 Satz 1 EStG) — eine Reparatur in der Werkstatt " +
                        "des Anbieters zählt nicht.",
                ),
                // BMF-Schreiben v. 09.11.2016 Rz. 22 und BFH VI R 1/13: die gesamte
                // Schornsteinfegerleistung ist §35a Abs. 3, nicht Abs. 2.
                signal(
                    SignalWeight.STRONG, "Schornsteinfeger",
                    "*schornsteinfeger*", "kaminkehrer", "feuerstaettenschau", "kehrgebuehr",
                ),
                signal(SignalWeight.STRONG, "Rohr-/Abflussreinigung", "rohrreinigung", "abflussreinigung"),
                // Bare "notdienst" is gone — it is also the Apotheken-Notdienst and a
                // shop's after-hours hotline. Only the trade compounds remain.
                signal(
                    SignalWeight.MEDIUM, "Handwerker-Notdienst",
                    "sanitaernotdienst", "rohrnotdienst", "heizungsnotdienst",
                    "elektronotdienst", "schluesselnotdienst", "havariedienst",
                ),
                signal(SignalWeight.MEDIUM, "Hinweis §35a Abs. 3", "35a abs. 3"),
            ),
            negativeSignals = privateSpendingVetoes("Handwerkerleistungen") +
                section35aVetoes("Handwerkerleistungen"),
            // §35a needs an Arbeitskosten split and non-cash payment that
            // ReceiptTextParser structurally cannot extract from a photo.
            confidenceCap = 0.65,
        ),

        // --------------------------------------------------------- §35a Abs. 2
        CategoryProfile(
            category = DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
            ruleId = "haushaltsnahe_35a2",
            positiveSignals = listOf(
                signal(
                    SignalWeight.STRONG, "Haushaltsnahe Dienstleistung",
                    "haushaltsnahe dienstleistung*", "haushaltsnahe aufwendungen", "35a abs. 2",
                    "bescheinigung nach 35a",
                ),
                signal(
                    SignalWeight.STRONG, "Reinigungsdienst im Haushalt",
                    "gebaeudereinigung", "gebaeudeservice", "reinigungsservice", "reinigungsfirma",
                    "reinigungskraft", "hausreinigung", "wohnungsreinigung",
                    "unterhaltsreinigung", "treppenhausreinigung", "grundreinigung",
                ),
                signal(SignalWeight.STRONG, "Fenster-/Glasreinigung", "fensterputzer", "fensterreinigung", "glasreinigung"),
                // BFH VI R 61/10: Pflege ist Abs. 2, Neuanlage ist Abs. 3. Nur die
                // TÄTIGKEIT entscheidet — der Firmenname ("Garten- und
                // Landschaftsbau …") darf die Zuordnung nicht kippen.
                signal(
                    SignalWeight.STRONG, "Gartenpflege",
                    "gartenpflege", "garten- und landschaftspflege", "gruenpflege", "rasenmaehen",
                    "rasenpflege", "heckenschnitt", "heckenpflege", "baumschnitt",
                    "gehoelzschnitt", "laubentfernung",
                ),
                signal(
                    SignalWeight.STRONG, "Winterdienst",
                    "winterdienst", "raeumdienst", "streudienst", "schneeraeumung",
                    "schneeraeumen", "gehwegreinigung",
                ),
                signal(
                    SignalWeight.STRONG, "Hausmeisterservice",
                    "hausmeisterservice", "hausmeisterdienst", "hausmeistertaetigkeit*",
                    "hausmeisterleistungen",
                ),
                signal(
                    SignalWeight.STRONG, "Pflege-/Betreuungsdienst im Haushalt",
                    "pflegedienst", "ambulanter pflegedienst", "sozialstation", "haushaltshilfe",
                    "putzhilfe", "seniorenbetreuung", "alltagsbegleitung", "betreuungsdienst",
                    "grundpflege", "hauswirtschaft*", "betreuungsleistung*",
                ),
                signal(
                    SignalWeight.STRONG, "Privatumzug",
                    "umzugsunternehmen", "umzugsservice", "umzugsfirma", "moebelspedition",
                    "privatumzug",
                ),
                // "hausverwaltung" is deliberately NOT a signal: BMF-Schreiben
                // v. 09.11.2016, Anlage 1, lists the Verwaltergebühr as NICHT
                // begünstigt. Only the separately certified Arbeitskosten inside the
                // Abrechnung qualify — and those are named by "Bescheinigung nach
                // §35a"/"haushaltsnahe Dienstleistungen" above.
                //
                // Weak, plus a hint: a Nebenkostenabrechnung is mostly Heizung,
                // Wasser, Grundsteuer and Versicherung. It may not carry a verdict on
                // its own, because the credit would be computed on the whole
                // Nachzahlung instead of the certified Arbeitskostenanteil.
                signal(
                    SignalWeight.WEAK, "Nebenkostenabrechnung",
                    "nebenkostenabrechnung", "betriebskostenabrechnung", "hausgeldabrechnung",
                    "wohngeldabrechnung",
                    hint = "Aus einer Nebenkostenabrechnung ist nur der gesondert " +
                        "bescheinigte Arbeitskostenanteil begünstigt, nicht der " +
                        "gesamte Rechnungsbetrag.",
                ),
            ),
            negativeSignals = privateSpendingVetoes("haushaltsnahe Dienstleistungen") +
                section35aVetoes("haushaltsnahe Dienstleistungen") +
                listOf(
                    signal(
                        SignalWeight.STRONG,
                        "Schornsteinfeger ist Handwerkerleistung – schließt haushaltsnahe Dienstleistungen aus",
                        "*schornsteinfeger*", "kaminkehrer", "kehrgebuehr", "feuerstaettenschau",
                    ),
                    signal(
                        SignalWeight.STRONG,
                        "Kinderbetreuung ist Sonderausgabe – schließt haushaltsnahe Dienstleistungen aus",
                        "kita", "kindergarten", "kindertagesstaette", "kinderkrippe", "tagesmutter",
                        "kinderbetreuung*",
                    ),
                ),
            confidenceCap = 0.65,
        ),

        // ----------------------------------------------------- privater Konsum
        CategoryProfile(
            category = DeductionCategory.NICHT_ABSETZBAR,
            // No § can be cited for private spending — that is the point of the bucket.
            ruleId = null,
            positiveSignals = listOf(
                signal(
                    SignalWeight.STRONG, "Privater Konsum",
                    "tabak*", "zigarett*", "spirituos*", "lotto*", "wettbuero", "spielhalle",
                ),
                signal(
                    SignalWeight.MEDIUM, "Lebensmittel/Privat",
                    "pfand", "leergut", "suessware*", "tiefkuehlkost", "backwaren",
                ),
                CategorySignal(PRIVATE_SUPERMARKET, SignalWeight.STRONG, "Supermarkt/Discounter"),
                CategorySignal(PRIVATE_FOOD_SHOPS, SignalWeight.STRONG, "Getränke-/Back-/Fleischwaren"),
                CategorySignal(PRIVATE_GASTRO, SignalWeight.STRONG, "Gastronomie"),
                CategorySignal(PRIVATE_LEISURE, SignalWeight.STRONG, "Freizeit/Unterhaltung"),
                CategorySignal(PRIVATE_FUEL, SignalWeight.STRONG, "Tankstelle/Kraftstoff"),
                CategorySignal(PRIVATE_DROGERIE, SignalWeight.STRONG, "Drogerie/Körperpflege"),
                CategorySignal(PRIVATE_APPAREL, SignalWeight.STRONG, "Bekleidung/Spielwaren"),
                // Read in the other direction from the §33 veto: a vet invoice gets a
                // REASONED "nicht absetzbar" (§12 Nr. 1 EStG) instead of the
                // "no features found" fallback.
                CategorySignal(PRIVATE_VET, SignalWeight.STRONG, "Tierarzt/Tiermedizin"),
            ),
        ),
    )
}
