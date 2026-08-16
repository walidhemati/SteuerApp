package de.hemati.steuerapp.analysis

import de.hemati.steuerapp.api.AnalyzeResult
import de.hemati.steuerapp.api.ReceiptAnalyzer
import de.hemati.steuerapp.api.ReceiptVerdict
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.ocr.ParsedReceipt
import de.hemati.steuerapp.tax.LocalClassifier
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the optional AI step actually did. Exactly one value per capture.
 *
 * Kept separate from the verdict itself so the UI can say "the AI step failed, you are
 * looking at the local estimate" without the verdict card having to model an error state.
 */
enum class AiStatus {
    /** Toggle off in Settings — Claude was never contacted. The normal, default state. */
    DISABLED,

    /** Toggle on but no API key stored — Claude was never contacted. */
    NO_API_KEY,

    /** Claude answered and its verdict was adopted. */
    USED,

    /** Key vanished between the check and the request (interceptor threw). Local used. */
    FAILED_NO_KEY,

    /** IO/HTTP failure, or the analyzer could not even be built. Local used. */
    FAILED_NETWORK,

    /** Unreadable or empty-shell response. Local used. */
    FAILED_PARSE,
    ;

    /** True for the three states the UI must surface as "KI-Schritt fehlgeschlagen". */
    val isFailure: Boolean
        get() = this == FAILED_NO_KEY || this == FAILED_NETWORK || this == FAILED_PARSE
}

/**
 * Result of one classification round.
 *
 * [assessment] is ALWAYS present — there is no empty or error outcome, which is the whole
 * point of the refactor. [localAssessment] is retained even when the AI verdict won, so
 * the choice of engine stays auditable; the UI is not required to render it.
 *
 * @property aiErrorDetail raw failure message for the notice, null unless
 *   [aiStatus].isFailure.
 * @property profileMissing true when no tax profile was stored. Not an error: the verdict
 *   is simply less confident and says so, and the UI can nudge toward the profile screen.
 */
data class AnalysisOutcome(
    val assessment: ReceiptAssessment,
    val localAssessment: ReceiptAssessment,
    val aiStatus: AiStatus,
    val aiErrorDetail: String? = null,
    val profileMissing: Boolean = false,
)

/**
 * Runs the offline classifier on every capture and, only if the user asked for it, layers
 * the Claude analysis on top.
 *
 * Takes SUPPLIERS rather than a `Context` on purpose:
 *  - it makes "read the flag at call time" structural. Two ReceiptViewModel instances
 *    exist (capture and detail, one per NavBackStackEntry); a flag captured at
 *    construction would go stale the moment the user flips the Settings switch and
 *    navigates back.
 *  - [analyzerProvider] is only invoked inside the AI branch, so the whole Retrofit stack
 *    stays unbuilt on a device that never enables AI.
 *
 * @param isAiEnabled reads [de.hemati.steuerapp.data.prefs.AppPreferences].
 * @param hasApiKey reads [de.hemati.steuerapp.security.ApiKeyStore].
 */
class ReceiptClassificationCoordinator(
    private val isAiEnabled: () -> Boolean,
    private val hasApiKey: () -> Boolean,
    private val analyzerProvider: () -> ReceiptAnalyzer,
) {

    /**
     * Runs the local classifier unconditionally, then optionally the AI step.
     *
     * Never returns null or an empty result, and never throws for any failure of the AI
     * step — every one of them degrades to the local verdict plus an [AiStatus] the UI can
     * explain. (A [CancellationException] does propagate: the caller's coroutine is
     * already dead and swallowing it would break structured concurrency.)
     *
     * Everything runs on [Dispatchers.IO] because both flag reads hit SharedPreferences
     * files — `app_prefs` is cold on first access — and the AI branch does network I/O.
     */
    suspend fun classify(
        ocrText: String,
        parsed: ParsedReceipt,
        profile: TaxProfileEntity?,
        taxYear: Int,
    ): AnalysisOutcome = withContext(Dispatchers.IO) {
        // INVARIANT: the local verdict is computed FIRST and unconditionally, before any
        // preference is even read. It is the floor under every branch below.
        val local = ReceiptAssessment.fromLocal(
            LocalClassifier.classify(ocrText, parsed, profile, taxYear),
            parsed,
        )
        val profileMissing = profile == null

        fun localOutcome(status: AiStatus, detail: String? = null) = AnalysisOutcome(
            assessment = local,
            localAssessment = local,
            aiStatus = status,
            aiErrorDetail = detail,
            profileMissing = profileMissing,
        )

        // Row 1: AI off. The common case, and not a degraded one.
        if (!isAiEnabled()) return@withContext localOutcome(AiStatus.DISABLED)

        // Row 2: AI on but unusable. Not a dead end any more — the user keeps the verdict
        // and gets a hint that the key is missing.
        if (!hasApiKey()) return@withContext localOutcome(AiStatus.NO_API_KEY)

        // Rows 3-8. analyzerProvider() is inside the runCatching because building the
        // Retrofit stack can itself throw, and that must not kill the capture either.
        val result = try {
            analyzerProvider().analyze(ocrText, profile, taxYear)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext localOutcome(
                AiStatus.FAILED_NETWORK,
                e.message ?: e::class.java.simpleName,
            )
        }

        when (result) {
            is AnalyzeResult.Success ->
                if (result.verdict.isUsable()) {
                    // The user enabled AI and supplied a key — two deliberate acts — and
                    // Claude sees strictly more (profile, rule table, full text) than the
                    // keyword engine. Its answer wins, and verdictSource records that
                    // honestly. The local verdict is kept for auditability, not discarded.
                    AnalysisOutcome(
                        assessment = ReceiptAssessment.fromClaude(result.verdict, parsed),
                        localAssessment = local,
                        aiStatus = AiStatus.USED,
                        profileMissing = profileMissing,
                    )
                } else {
                    // Schema-shaped but content-free: must not beat a real local verdict.
                    localOutcome(AiStatus.FAILED_PARSE, EMPTY_RESPONSE_DETAIL)
                }

            AnalyzeResult.ApiKeyMissing ->
                // The key vanished between the check and the request. A failure, not the
                // dead end row 2 covers.
                localOutcome(AiStatus.FAILED_NO_KEY)

            is AnalyzeResult.NetworkError -> localOutcome(AiStatus.FAILED_NETWORK, result.message)
            is AnalyzeResult.ParseError -> localOutcome(AiStatus.FAILED_PARSE, result.message)
        }
    }

    companion object {

        private const val EMPTY_RESPONSE_DETAIL = "Leere Antwort ohne verwertbaren Inhalt."

        /**
         * Tax year of the RECEIPT, not of the scan.
         *
         * A December-2025 receipt photographed in 2026 must be filed under 2025, or
         * `RulesEngine.summarize`'s `it.taxYear == taxYear` filter drops it from that
         * year's return entirely. Implausible parses (OCR noise, a year past next year)
         * fall back to today.
         */
        fun taxYearFor(parsed: ParsedReceipt, today: LocalDate = LocalDate.now()): Int =
            parsed.dateIso?.take(4)?.toIntOrNull()?.takeIf { it in 2000..(today.year + 1) }
                ?: today.year

        /** An AI Success with no usable content is treated as a parse failure. */
        internal fun ReceiptVerdict.isUsable(): Boolean =
            category.isNotBlank() || reason.isNotBlank() || citedParagraph.isNotBlank()
    }
}
