package de.hemati.steuerapp.api

import android.content.Context
import de.hemati.steuerapp.data.db.TaxProfileEntity
import kotlinx.serialization.SerializationException
import java.io.IOException

/**
 * Result of a receipt analysis, modelled as a sealed type so the UI can react
 * to each failure mode explicitly (missing key vs. network vs. parse error).
 */
sealed interface AnalyzeResult {
    data class Success(val verdict: ReceiptVerdict) : AnalyzeResult
    data object ApiKeyMissing : AnalyzeResult
    data class NetworkError(val message: String) : AnalyzeResult
    data class ParseError(val message: String) : AnalyzeResult
}

/**
 * Orchestrates one receipt-analysis round-trip:
 *  1. Builds the (system, user) prompt from OCR text + tax profile.
 *  2. Calls Claude with the [VerdictSchema] structured-output config.
 *  3. Decodes the first content block's text into a [ReceiptVerdict].
 *
 * Only the extracted OCR TEXT is ever transmitted — never the receipt image.
 */
class ReceiptAnalyzer(context: Context) {

    private val appContext = context.applicationContext
    private val api: ClaudeApi = ClaudeClient.create(appContext)

    suspend fun analyze(
        ocrText: String,
        profile: TaxProfileEntity?,
        taxYear: Int,
    ): AnalyzeResult {
        val (system, user) = PromptBuilder.build(ocrText, profile, taxYear)

        val request = ClaudeRequest(
            model = ClaudeClient.MODEL,
            maxTokens = 4096,
            system = system,
            messages = listOf(ClaudeMessage(role = "user", content = user)),
            outputConfig = OutputConfig(
                format = OutputFormat(
                    type = "json_schema",
                    schema = VerdictSchema.schema,
                ),
            ),
        )

        val response = try {
            api.createMessage(request)
        } catch (e: ApiKeyMissingException) {
            return AnalyzeResult.ApiKeyMissing
        } catch (e: IOException) {
            return AnalyzeResult.NetworkError(e.message ?: "Netzwerkfehler")
        } catch (e: Exception) {
            // Retrofit/HTTP errors (HttpException etc.) surface here.
            return AnalyzeResult.NetworkError(e.message ?: "Unbekannter API-Fehler")
        }

        val text = response.content.firstOrNull { it.type == "text" && it.text != null }?.text
            ?: response.content.firstOrNull { it.text != null }?.text
            ?: return AnalyzeResult.ParseError("Leere Antwort von der API.")

        return try {
            val verdict = ClaudeJson.decodeFromString(ReceiptVerdict.serializer(), text)
                .let { it.copy(confidence = it.confidence.coerceIn(0.0, 1.0)) }
            AnalyzeResult.Success(verdict)
        } catch (e: SerializationException) {
            AnalyzeResult.ParseError(e.message ?: "Antwort konnte nicht gelesen werden.")
        } catch (e: IllegalArgumentException) {
            AnalyzeResult.ParseError(e.message ?: "Ungültiges Antwortformat.")
        }
    }
}
