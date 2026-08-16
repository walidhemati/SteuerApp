package de.hemati.steuerapp.api

import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.tax.RulesEngine

/**
 * Builds the (system, user) prompt pair for a receipt analysis request.
 *
 * The system prompt embeds [RulesEngine.rulesPromptSummary] VERBATIM so the
 * model cites the exact same §§ as the on-device rules table — the local
 * summary and the model never diverge on legal anchors. The user message
 * contains ONLY the OCR text; receipt image bytes are never sent (privacy).
 */
object PromptBuilder {

    /** @return Pair(systemPrompt, userMessage). */
    fun build(
        ocrText: String,
        profile: TaxProfileEntity?,
        taxYear: Int,
    ): Pair<String, String> {
        val rules = RulesEngine.rulesPromptSummary(taxYear)
        val categories = VerdictSchema.categoryWireNames.joinToString(", ")

        val steuerklasse = profile?.steuerklasse?.toString() ?: "unbekannt"
        val taxpayerType = profile?.taxpayerType ?: "unbekannt"
        val maritalStatus = profile?.maritalStatus ?: "unbekannt"

        val system = buildString {
            appendLine(
                "Du bist ein deutscher Steuer-Assistent für den PRIVATEN, " +
                    "einzelnen Nutzer dieser App (keine Steuerberatung im Sinne des StBerG, " +
                    "Nutzung ausschließlich zur eigenen Steuererklärung)."
            )
            appendLine()
            appendLine(
                "Aufgabe: Analysiere den per On-Device-OCR extrahierten Belegtext und " +
                    "entscheide INDIVIDUALISIERT für das folgende Steuerprofil, ob und in " +
                    "welcher Kategorie der Beleg absetzbar ist."
            )
            appendLine()
            appendLine("Steuerprofil des Nutzers:")
            appendLine("- Steuerklasse: $steuerklasse")
            appendLine("- Steuerpflichtigen-Typ: $taxpayerType")
            appendLine("- Familienstand: $maritalStatus")
            appendLine("- Steuerjahr: $taxYear")
            appendLine()
            appendLine(rules)
            appendLine()
            appendLine(
                "Wichtige Vorgaben:\n" +
                    "- Berücksichtige das konkrete Profil (z. B. Werbungskosten nur bei " +
                    "Arbeitnehmern relevant, § 35a nur für privaten Haushalt).\n" +
                    "- Das Feld \"category\" MUSS exakt einer dieser Werte sein: $categories.\n" +
                    "- Wenn nicht absetzbar, setze category = NICHT_ABSETZBAR und deductible = false.\n" +
                    "- Zitiere im Feld \"citedParagraph\" den maßgeblichen Paragraphen (z. B. \"§ 9a EStG\").\n" +
                    "- Beträge in Cent (Ganzzahl). Datum als yyyy-MM-dd.\n" +
                    "- Verwende KEINE als [UNVERIFIZIERT] markierten Zahlen als gesichert.\n" +
                    "- Antworte ausschließlich im vorgegebenen JSON-Schema."
            )
        }.trim()

        val user = buildString {
            appendLine("Belegtext (OCR, nur Text — kein Bild):")
            appendLine("\"\"\"")
            appendLine(ocrText.trim())
            appendLine("\"\"\"")
        }.trim()

        return system to user
    }
}
