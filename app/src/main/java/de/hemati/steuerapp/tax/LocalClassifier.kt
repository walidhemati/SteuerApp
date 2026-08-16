package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.TaxEffect
import de.hemati.steuerapp.ocr.ParsedReceipt

/**
 * Offline tax verdict for one receipt. ALWAYS produced — there is no failure mode.
 * Carries only the verdict half; vendor/date/amounts stay in [ParsedReceipt] and are
 * merged by ReceiptAssessment.fromLocal, so this type never duplicates parser output.
 *
 * @property category the winning bucket, or [DeductionCategory.NICHT_ABSETZBAR] when
 *   nothing cleared the evidence threshold.
 * @property deductible derived from [DeductionCategory.effect], never from [confidence]:
 *   a low-confidence Werbungskosten row must stay deductible and visibly uncertain
 *   rather than silently vanish from `RulesEngine.summarize`, which filters on this flag.
 * @property confidence already clamped to 0.0..1.0 by the classifier; see the model doc.
 * @property citedParagraph verbatim from TaxRuleTable, null for NICHT_ABSETZBAR/unknown.
 * @property reason short German rationale, NEVER blank.
 * @property matchedKeywords German labels of the signals that fired, strongest first; empty
 *   when nothing matched. This is what makes the verdict auditable by the user, so it
 *   contains only what the text positively evidenced — the §35a preconditions (unbare
 *   Zahlung, ausgewiesene Arbeitskosten) are NOT signals and are reported in [reason],
 *   in the direction the document actually supports.
 * @property score raw weighted score of the winning category (exposed for tests/debug).
 * @property runnerUp second-best category, null when at most one scored.
 */
data class LocalVerdict(
    val category: DeductionCategory,
    val deductible: Boolean,
    val confidence: Double,
    val citedParagraph: String?,
    val reason: String,
    val matchedKeywords: List<String>,
    val score: Int,
    val runnerUp: DeductionCategory?,
)

/**
 * Rules-based offline classifier. Stateless, deterministic, JVM-unit-testable.
 *
 * This is the DEFAULT classifier of the app: it must produce a usable verdict with no
 * API key, no network and no tax profile, which is why [classify] has no failure path
 * at all. The Claude route is an optional enhancement layered on top by the
 * coordinator, never a precondition.
 *
 * German reason strings are built here rather than in strings.xml because the API
 * contract fixes [LocalVerdict.reason] as a plain String and this package must stay
 * free of Android imports to remain unit-testable. The UI-facing labels around the
 * verdict (provenance row, confidence explanation) do live in strings.xml.
 */
object LocalClassifier {

    // --- confidence tuning (public so LocalClassifierTest can assert against them) ---

    /** Points at which the ramp reaches [MAX_CONFIDENCE]; more evidence adds nothing. */
    const val SCORE_SATURATION = 8

    /** Floor of the ramp: a verdict that cleared the threshold is never near-zero. */
    const val MIN_CONFIDENCE = 0.20

    /**
     * Hard ceiling. A keyword engine that never sees the payment method, the
     * labour/material split or the document type must not claim near-certainty.
     */
    const val MAX_CONFIDENCE = 0.90

    /** Confidence of the "nothing matched" fallback verdict. */
    const val UNKNOWN_CONFIDENCE = 0.10

    /** One signal — even a STRONG one — is a hint, not a finding. */
    const val SINGLE_SIGNAL_CAP = 0.45

    /** Two categories within [AMBIGUITY_MARGIN] points cannot both be trusted. */
    const val AMBIGUOUS_CAP = 0.50

    /** Werbungskosten vs §35a genuinely depends on taxpayerType, which is unknown here. */
    const val NO_PROFILE_CAP = 0.60

    /** The applied rules are from a neighbouring year, so the § may have moved. */
    const val UNTABULATED_YEAR_CAP = 0.70

    /**
     * §35a Abs. 5 Satz 3 EStG requires an invoice, non-cash payment AND separately
     * stated Arbeitskosten. When the OCR text does not evidence all of them the
     * category is still awarded, but the verdict is explicitly marked unproven.
     */
    const val SECTION_35A_UNPROVEN_CAP = 0.40

    /**
     * Ceiling for the "§35a service, but paid in cash" verdict. Kept low because the
     * receipt may still be deductible under a different, unrecognised rule.
     */
    const val CASH_PAYMENT_CAP = 0.40

    /**
     * Below this, the evidence is a single hint and the receipt stays unclassified.
     *
     * Three, not two: two points is exactly one [SignalWeight.MEDIUM] hit, so at 2 a
     * single ordinary keyword produced a full deductible verdict — a payment-method
     * line was enough to award a §35a Handwerkerleistung. At 3 only a
     * [SignalWeight.STRONG] signal (a trade name or a term that names the deduction
     * itself) can carry a receipt alone; everything weaker needs corroboration.
     * ClassifierCorpusTest pins this relation against [SignalWeight].
     */
    const val MIN_CATEGORY_SCORE = 3

    /** Score gap below which the runner-up is a serious alternative. */
    const val AMBIGUITY_MARGIN = 2

    /**
     * Gap within which [PRECEDENCE] decides instead of the raw score.
     *
     * Grounded in §35a Abs. 5 Satz 1 EStG, which makes §35a subsidiary to
     * Werbungskosten, Sonderausgaben and außergewöhnliche Belastungen: when two
     * buckets are effectively tied the legally senior one must win, not whichever
     * happened to collect one more keyword.
     */
    const val NEAR_TIE_MARGIN = 1

    /**
     * Legal precedence order, most senior first (§35a Abs. 5 Satz 1 EStG). Applied only
     * inside [NEAR_TIE_MARGIN]; a clearly higher score always wins on its own.
     * NICHT_ABSETZBAR is last so a real category beats "private" on a tie.
     */
    private val PRECEDENCE = listOf(
        DeductionCategory.WERBUNGSKOSTEN,
        DeductionCategory.SONDERAUSGABEN,
        DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN,
        DeductionCategory.HANDWERKERLEISTUNGEN,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
        DeductionCategory.NICHT_ABSETZBAR,
    )

    /** The two §35a buckets, which share the Abs. 5 Satz 3 preconditions. */
    private val SECTION_35A = setOf(
        DeductionCategory.HANDWERKERLEISTUNGEN,
        DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
    )

    private const val REASON_UNKNOWN =
        "Keine eindeutigen steuerlichen Merkmale im Belegtext gefunden. Der Beleg wurde " +
            "vorsorglich als nicht absetzbar eingestuft — bitte selbst prüfen."

    private const val HINT_NO_PROFILE =
        " Kein Steuerprofil hinterlegt — die Einschätzung ist dadurch ungenauer."

    private const val HINT_35A =
        " Begünstigt sind nur die Arbeitskosten; unbare Zahlung ist Voraussetzung (§35a EStG)."

    private const val HINT_35A_UNPROVEN =
        " Nachweis prüfen: Rechnung, unbare Zahlung und getrennt ausgewiesene Arbeitskosten " +
            "erforderlich (§35a Abs. 5 Satz 3 EStG)."

    /**
     * Counterpart of [HINT_35A_UNPROVEN]. The two preconditions are reported in the
     * reason rather than as `matchedKeywords` entries, because they are NOT evidence
     * that a begünstigte Leistung exists — scoring them was what turned every card
     * receipt into a Handwerkerleistung.
     */
    private const val HINT_35A_PROVEN =
        " Arbeitskosten und unbare Zahlung sind im Belegtext ausgewiesen — Rechnung und " +
            "Zahlungsnachweis aufbewahren."

    /**
     * Classifies [parsed]/[ocrText] against [ClassifierCorpus] for [taxYear].
     * [profile] may be null — a profile-less receipt is still classified, capped at
     * [NO_PROFILE_CAP], and the reason says so.
     *
     * Never throws and never returns null: empty or garbage OCR text yields the
     * unknown verdict, which is a valid, user-readable answer.
     */
    fun classify(
        ocrText: String,
        parsed: ParsedReceipt,
        profile: TaxProfileEntity?,
        taxYear: Int,
    ): LocalVerdict {
        val text = matchableText(ocrText, parsed)
        val scores = scoreNormalized(text, profile)

        // Only categories with surviving points compete; a vetoed or unmatched bucket
        // must not become a runner-up and drag the confidence down through the
        // ambiguity cap.
        val ranked = scores.entries
            .filter { it.value.points > 0 }
            .sortedWith(
                compareByDescending<Map.Entry<DeductionCategory, CategoryScore>> { it.value.points }
                    .thenBy { precedenceOf(it.key) },
            )

        val topPoints = ranked.firstOrNull()?.value?.points ?: 0
        if (topPoints < MIN_CATEGORY_SCORE) return unknownVerdict()

        val winnerEntry = ranked
            .filter { it.value.points >= topPoints - NEAR_TIE_MARGIN }
            .minByOrNull { precedenceOf(it.key) }
            ?: ranked.first()
        val winner = winnerEntry.key
        val winnerScore = winnerEntry.value
        val runnerUpEntry = ranked.firstOrNull { it.key != winner }

        val orderedSignals = winnerScore.matched.sortedByDescending { it.weight.points }
        val keywords = orderedSignals.map { it.label }
        // Caveats of the signals that actually decided, strongest signal first. They
        // qualify the AMOUNT (Bewirtung 70 %, Nebenkostenabrechnung nur der
        // bescheinigte Arbeitskostenanteil), which the category alone cannot express.
        val signalHints = orderedSignals.mapNotNull { it.hint }.distinct()

        // §35a Abs. 5 Satz 3 EStG: unbare Zahlung is a statutory precondition, not a
        // soft indicator, so cash is a structural gate rather than a score penalty.
        if (winner in SECTION_35A &&
            ClassifierCorpus.matchesUnnegated(ClassifierCorpus.cashPaymentPattern, text)
        ) {
            return cashBlockedVerdict(winner, winnerScore.points, keywords)
        }

        val paragraph = citedParagraphFor(winner, taxYear)
        val ambiguous = runnerUpEntry != null &&
            (winnerScore.points - runnerUpEntry.value.points) <= AMBIGUITY_MARGIN
        val alternative = runnerUpEntry?.key?.takeIf { ambiguous }
        val yearTabulated = TaxRuleTable.isTabulated(taxYear)
        val unproven35a = winner in SECTION_35A && !hasFull35aEvidence(text)

        var confidence = ramp(winnerScore.points)
        if (winnerScore.matched.size == 1) confidence = minOf(confidence, SINGLE_SIGNAL_CAP)
        if (ambiguous) confidence = minOf(confidence, AMBIGUOUS_CAP)
        if (profile == null) confidence = minOf(confidence, NO_PROFILE_CAP)
        if (!yearTabulated) confidence = minOf(confidence, UNTABULATED_YEAR_CAP)
        profileFor(winner)?.confidenceCap?.let { confidence = minOf(confidence, it) }
        if (unproven35a) confidence = minOf(confidence, SECTION_35A_UNPROVEN_CAP)

        val reason = buildString {
            append("Lokal eingestuft als ")
            append(winner.displayName)
            if (paragraph != null) {
                append(" (")
                append(paragraph)
                append(")")
            }
            if (keywords.isEmpty()) {
                append(" ohne einzeln benennbare Merkmale.")
            } else {
                append(" anhand der erkannten Merkmale: ")
                append(keywords.joinToString(", "))
                append(".")
            }
            for (hint in signalHints) {
                append(" ")
                append(hint)
            }
            if (profile == null) append(HINT_NO_PROFILE)
            if (winner in SECTION_35A) append(HINT_35A)
            if (alternative != null) {
                append(" ")
                append(alternative.displayName)
                append(" kommt ebenfalls in Betracht.")
            }
            if (!yearTabulated) {
                append(" Für ")
                append(taxYear)
                append(" liegen keine geprüften Regeln vor; angewendet wurden die Regeln für ")
                append(TaxRuleTable.effectiveYear(taxYear))
                append(".")
            }
            // The §35a preconditions are reported HERE, never as matchedKeywords, and
            // only in the direction the text actually supports.
            if (winner in SECTION_35A) {
                append(if (unproven35a) HINT_35A_UNPROVEN else HINT_35A_PROVEN)
            }
        }

        return LocalVerdict(
            category = winner,
            deductible = winner.effect != TaxEffect.NONE,
            confidence = confidence.coerceIn(0.0, 1.0),
            citedParagraph = paragraph,
            reason = reason,
            matchedKeywords = keywords,
            score = winnerScore.points,
            runnerUp = runnerUpEntry?.key,
        )
    }

    /**
     * Per-category weighted score. Exposed so tests can pin the corpus independently.
     *
     * Every profile category is present in the result, including the ones that scored
     * zero or were vetoed, so a test can distinguish "no evidence" (points 0, [
     * CategoryScore.matched] empty) from "vetoed" (points 0, matched non-empty).
     */
    fun scoreCategories(
        ocrText: String,
        parsed: ParsedReceipt,
        profile: TaxProfileEntity?,
    ): Map<DeductionCategory, CategoryScore> =
        scoreNormalized(matchableText(ocrText, parsed), profile)

    /** Intermediate scoring result for one bucket. */
    data class CategoryScore(val points: Int, val matched: List<CategorySignal>)

    // ---- internals --------------------------------------------------------

    /**
     * The parsed vendor is appended to the OCR text so a vendor pattern still fires
     * when the parser picked the shop name out of a noisy first line. Double matching
     * is harmless: a signal counts at most once per receipt (dedupe by label), which
     * is also what stops a word repeated 30 times on a long till roll from inflating
     * the score.
     */
    private fun matchableText(ocrText: String, parsed: ParsedReceipt): String =
        ClassifierCorpus.normalize(ocrText + " " + parsed.vendor.orEmpty())

    private fun scoreNormalized(
        text: String,
        profile: TaxProfileEntity?,
    ): Map<DeductionCategory, CategoryScore> {
        val result = LinkedHashMap<DeductionCategory, CategoryScore>()
        for (categoryProfile in ClassifierCorpus.profiles) {
            val matched = categoryProfile.positiveSignals
                .filter { it.pattern.containsMatchIn(text) }
                .distinctBy { it.label }
            var points = matched.sumOf { it.weight.points }

            // A STRONG negative is a hard veto and the corpus only uses one where the
            // term rules the category out no matter what else is on the document
            // (Kfz work is never "im Haushalt"). Where a receipt CAN legitimately
            // belong to the category despite the term — "Diesel" on a
            // Reisekostenabrechnung, "Sportverein" on a Zuwendungsbestätigung — the
            // corpus uses a graded negative, which subtracts instead of annihilating.
            var vetoed = false
            for (negative in categoryProfile.negativeSignals) {
                if (!ClassifierCorpus.matchesUnnegated(negative.pattern, text)) continue
                if (negative.weight == SignalWeight.STRONG) vetoed = true
                points -= negative.weight.points
            }

            if (!vetoed &&
                profile != null &&
                profile.taxpayerType in categoryProfile.implausibleForTaxpayerTypes
            ) {
                // Integer division: halving is a dampener, not a veto.
                points /= 2
            }

            result[categoryProfile.category] = CategoryScore(
                points = if (vetoed) 0 else points.coerceAtLeast(0),
                matched = matched,
            )
        }
        return result
    }

    /**
     * The monotone part: non-decreasing in [points], saturating at
     * [SCORE_SATURATION].
     *
     * The caps applied on top are constants, but two of them depend on facts OUTSIDE
     * the winner's own evidence: [AMBIGUOUS_CAP] engages when a runner-up comes
     * within [AMBIGUITY_MARGIN], and [SINGLE_SIGNAL_CAP] on the number of matched
     * signals. Adding evidence to the WINNER therefore never lowers the confidence,
     * but adding evidence for a COMPETING category can — deliberately, because a
     * receipt that fits two buckets equally well is genuinely less certain.
     */
    private fun ramp(points: Int): Double {
        val raw = minOf(points, SCORE_SATURATION) / SCORE_SATURATION.toDouble()
        return MIN_CONFIDENCE + raw * (MAX_CONFIDENCE - MIN_CONFIDENCE)
    }

    private fun precedenceOf(category: DeductionCategory): Int =
        PRECEDENCE.indexOf(category).let { if (it < 0) PRECEDENCE.size else it }

    private fun profileFor(category: DeductionCategory): CategoryProfile? =
        ClassifierCorpus.profiles.firstOrNull { it.category == category }

    /**
     * Resolves the § from the SAME [TaxRuleTable] that feeds
     * `RulesEngine.rulesPromptSummary`, so a local § and a Claude § are byte-identical
     * anchors and the PDF's "§" column never shows an em dash for a locally
     * classified deductible receipt.
     */
    private fun citedParagraphFor(category: DeductionCategory, taxYear: Int): String? {
        val ruleId = profileFor(category)?.ruleId ?: return null
        return TaxRuleTable.rulesFor(taxYear).firstOrNull { it.id == ruleId }?.paragraph
    }

    /**
     * True when the text evidences BOTH remaining §35a preconditions.
     *
     * Uses the same negation guard as the cash gate: with a raw `containsMatchIn`, a
     * receipt reading "Keine Arbeitskosten gesondert ausgewiesen" and "Zahlung ohne
     * Überweisung" counted as PROOF of both preconditions and raised the reported
     * confidence from 0.40 to 0.65 — the verdict asserted the exact opposite of the
     * document.
     */
    private fun hasFull35aEvidence(text: String): Boolean =
        ClassifierCorpus.matchesUnnegated(ClassifierCorpus.nonCashPaymentPattern, text) &&
            ClassifierCorpus.matchesUnnegated(ClassifierCorpus.labourCostPattern, text)

    private fun unknownVerdict(): LocalVerdict = LocalVerdict(
        category = DeductionCategory.NICHT_ABSETZBAR,
        deductible = false,
        confidence = UNKNOWN_CONFIDENCE,
        citedParagraph = null,
        reason = REASON_UNKNOWN,
        matchedKeywords = emptyList(),
        score = 0,
        runnerUp = null,
    )

    /**
     * A §35a service paid in cash. §35a Abs. 5 Satz 3 EStG denies the
     * Steuerermäßigung outright, so the verdict is NICHT_ABSETZBAR — but the evidence
     * and the blocked category are kept in [LocalVerdict.matchedKeywords] and
     * [LocalVerdict.runnerUp] so the user can see exactly why, and re-file with a
     * bank transfer next time.
     */
    private fun cashBlockedVerdict(
        blocked: DeductionCategory,
        points: Int,
        keywords: List<String>,
    ): LocalVerdict = LocalVerdict(
        category = DeductionCategory.NICHT_ABSETZBAR,
        deductible = false,
        confidence = minOf(ramp(points), CASH_PAYMENT_CAP).coerceIn(0.0, 1.0),
        citedParagraph = null,
        reason = buildString {
            append("Als ")
            append(blocked.displayName)
            append(" erkannt")
            if (keywords.isNotEmpty()) {
                append(" (")
                append(keywords.joinToString(", "))
                append(")")
            }
            append(
                ", aber es wurde eine Barzahlung erkannt — §35a EStG verlangt eine unbare " +
                    "Zahlung (§35a Abs. 5 Satz 3 EStG). Der Beleg ist daher nicht absetzbar.",
            )
        },
        matchedKeywords = keywords,
        score = points,
        runnerUp = blocked,
    )
}
