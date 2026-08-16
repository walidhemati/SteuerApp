package de.hemati.steuerapp.ocr

/**
 * Result of parsing raw OCR text into structured receipt fields.
 *
 * All fields are nullable: parsing is a best-effort heuristic used only to
 * PREFILL the capture form and as a FALLBACK. The Claude API output is
 * authoritative and overrides anything produced here.
 *
 * Amounts are represented in integer cents to avoid floating-point rounding.
 */
data class ParsedReceipt(
    val dateIso: String? = null,
    val vendor: String? = null,
    val grossCents: Long? = null,
    val vatCents: Long? = null,
    /**
     * The separately stated Arbeitskosten of a craftsman invoice, when the
     * invoice states exactly one unambiguous figure for it.
     *
     * §35a EStG subsidises only labour, so this single number decides whether
     * the credit is right or five times too high. Precisely because of that, the
     * parser stays silent (null) on any ambiguity rather than guessing — see
     * [ReceiptTextParser.parseLabourCost].
     */
    val labourCostCents: Long? = null,
)

/**
 * Pure-Kotlin, unit-testable heuristic parser for German retail receipts.
 *
 * No Android dependencies so it can be exercised in plain JVM unit tests.
 */
object ReceiptTextParser {

    // dd.MM.yyyy or dd.MM.yy
    private val DATE_DMY = Regex("""\b(\d{1,2})\.(\d{1,2})\.(\d{2,4})\b""")
    // yyyy-MM-dd
    private val DATE_ISO = Regex("""\b(\d{4})-(\d{1,2})-(\d{1,2})\b""")

    // German decimal amount: 1.234,56 or 1234,56 optionally followed by €/EUR.
    private val AMOUNT = Regex("""(?<!\d)(\d{1,3}(?:\.\d{3})*|\d{1,6}),(\d{2})(?!\d)""")

    private val TOTAL_KEYWORDS =
        Regex("""(?i)\b(SUMME|GESAMT(?:BETRAG|SUMME)?|TOTAL|BETRAG|ZU\s+ZAHLEN|ENDBETRAG)\b""")
    /**
     * VAT line markers.
     *
     * The word boundaries are load-bearing. Without them the `UST` alternative
     * matches inside ordinary German words — `Baustelle`, `Austausch`, `August`
     * all contain "ust" — and since [parseVat] takes the LARGEST amount on a line
     * it considers a VAT line, an address line like "Baustelle Hauptstr. 5 …
     * 1.200,00" would be read as €1.200 of VAT. That mattered from the moment
     * the net amount started deciding the §6 Abs. 2 EStG 800 € GWG check: a
     * fabricated VAT figure shrinks the computed net and silences a warning the
     * user needed.
     */
    private val VAT_KEYWORDS = Regex(
        """(?i)(\bMWST\b|\bMW\.?\s?ST\b|\bUST\b|\bU\.?\s?ST\b|\bMEHRWERTSTEUER\b|""" +
            """\b19\s*%|\b7\s*%)""",
    )

    /**
     * Terms a German craftsman's invoice uses for the labour share that §35a
     * Abs. 3 EStG requires to be stated separately.
     *
     * Deliberately narrow. Broad terms like "Dienstleistung" or "Leistung"
     * appear on almost every invoice and would attach a labour figure to
     * receipts that have none, turning an honest "unknown" into a wrong number.
     */
    private val LABOUR_KEYWORDS = Regex(
        """(?i)\b(ARBEITSKOSTEN|LOHNKOSTEN|ARBEITSLOHN|LOHNANTEIL|ARBEITSANTEIL|""" +
            """MONTAGEKOSTEN|ARBEITSLEISTUNG|ARBEITSZEIT)\b""",
    )

    fun parse(text: String): ParsedReceipt {
        val lines = text.lines()

        return ParsedReceipt(
            dateIso = parseDate(text),
            vendor = parseVendor(lines),
            grossCents = parseGross(lines),
            vatCents = parseVat(lines),
            labourCostCents = parseLabourCost(lines),
        )
    }

    // ---- date -------------------------------------------------------------

    private fun parseDate(text: String): String? {
        DATE_ISO.find(text)?.let { m ->
            val (y, mo, d) = m.destructured
            return isoOrNull(y.toInt(), mo.toInt(), d.toInt())
        }
        DATE_DMY.find(text)?.let { m ->
            val (d, mo, yRaw) = m.destructured
            val year = yRaw.toInt().let { if (yRaw.length == 2) 2000 + it else it }
            return isoOrNull(year, mo.toInt(), d.toInt())
        }
        return null
    }

    private fun isoOrNull(year: Int, month: Int, day: Int): String? {
        if (month !in 1..12 || day !in 1..31) return null
        return "%04d-%02d-%02d".format(year, month, day)
    }

    // ---- amounts ----------------------------------------------------------

    /** Converts a German-formatted amount match into integer cents. */
    private fun toCents(match: MatchResult): Long {
        val whole = match.groupValues[1].replace(".", "")
        val fraction = match.groupValues[2]
        return whole.toLong() * 100 + fraction.toLong()
    }

    private fun allAmounts(line: String): List<Long> =
        AMOUNT.findAll(line).map { toCents(it) }.toList()

    /**
     * Picks the gross total: prefer the max plausible amount on a line that
     * mentions a total keyword; otherwise fall back to the overall max amount.
     */
    private fun parseGross(lines: List<String>): Long? {
        val keywordAmounts = lines
            .filter { TOTAL_KEYWORDS.containsMatchIn(it) }
            .flatMap { allAmounts(it) }
        if (keywordAmounts.isNotEmpty()) return keywordAmounts.max()

        val all = lines.flatMap { allAmounts(it) }
        return all.maxOrNull()
    }

    /** Picks the VAT amount near a VAT keyword; smallest such amount is a safer guess. */
    private fun parseVat(lines: List<String>): Long? {
        val vatAmounts = lines
            .filter { VAT_KEYWORDS.containsMatchIn(it) }
            .flatMap { allAmounts(it) }
        // Prefer the largest VAT figure on VAT lines (the summed VAT), if any.
        return vatAmounts.maxOrNull()
    }

    // ---- §35a labour share ------------------------------------------------

    /**
     * Extracts the separately stated Arbeitskosten, but ONLY when the invoice
     * leaves no room for interpretation.
     *
     * The rule is deliberately strict: take the amount from a line naming the
     * labour share, and only if that line carries exactly ONE amount. If the
     * line carries several ("Arbeitskosten 500,00  19 % 95,00  595,00") there is
     * no way to tell net from gross from line total, and §35a is computed on the
     * gross labour — so guessing would either understate the user's credit or
     * inflate it. When the naming line has no amount at all (a common two-column
     * layout where the figure lands on the next OCR line) the following
     * non-empty line is tried under the same single-amount rule.
     *
     * Returning null is the safe outcome: the engine then falls back to the
     * gross invoice AND keeps its "this is an upper bound" warning, and the user
     * can type the figure from the invoice by hand.
     */
    private fun parseLabourCost(lines: List<String>): Long? {
        for ((index, line) in lines.withIndex()) {
            if (!LABOUR_KEYWORDS.containsMatchIn(line)) continue

            val onThisLine = allAmounts(line)
            if (onThisLine.size == 1) return onThisLine.single()
            if (onThisLine.size > 1) continue // ambiguous — do not guess

            // Two-column layout: the figure may have wrapped to the next line.
            val next = lines.drop(index + 1).firstOrNull { it.isNotBlank() } ?: continue
            val onNextLine = allAmounts(next)
            if (onNextLine.size == 1) return onNextLine.single()
        }
        return null
    }

    // ---- vendor -----------------------------------------------------------

    /** First non-empty line that is neither a date nor a bare amount. */
    private fun parseVendor(lines: List<String>): String? {
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (DATE_DMY.containsMatchIn(line) || DATE_ISO.containsMatchIn(line)) continue
            // Skip lines that are essentially just an amount / currency noise.
            val stripped = line.replace(AMOUNT, "").replace(Regex("""[€\s]|EUR""", RegexOption.IGNORE_CASE), "")
            if (stripped.isEmpty()) continue
            // Require at least one letter so we don't pick separator/number rows.
            if (!line.any { it.isLetter() }) continue
            return line
        }
        return null
    }
}
