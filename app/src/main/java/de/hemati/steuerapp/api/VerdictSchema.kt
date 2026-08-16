package de.hemati.steuerapp.api

import de.hemati.steuerapp.data.model.DeductionCategory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Builds the JSON Schema used for Claude structured outputs. The schema mirrors
 * [ReceiptVerdict] exactly: object type, every property listed in `required`,
 * `additionalProperties` = false so the model cannot invent extra fields, and
 * `category` constrained to the six [DeductionCategory] wire names (the enum
 * constant names). Keeping the enum list derived from [DeductionCategory]
 * guarantees the schema, the parser fallback, and the local rules table agree.
 */
object VerdictSchema {

    /** The six accepted category wire values (DeductionCategory constant names). */
    val categoryWireNames: List<String> = DeductionCategory.entries.map { it.name }

    val schema: JsonObject = buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        putJsonObject("properties") {
            putJsonObject("vendor") {
                put("type", "string")
                put("description", "Name des Händlers/Leistungserbringers laut Beleg.")
            }
            putJsonObject("date") {
                put("type", "string")
                put("description", "Belegdatum im Format yyyy-MM-dd.")
            }
            putJsonObject("grossAmountCents") {
                put("type", "integer")
                put("description", "Bruttobetrag in Cent (z. B. 12,50 € => 1250).")
            }
            putJsonObject("vatAmountCents") {
                // Nullable in the DTO -> allow integer or null in the schema.
                putJsonArray("type") {
                    add("integer")
                    add("null")
                }
                put("description", "Enthaltene Umsatzsteuer in Cent, falls erkennbar, sonst null.")
            }
            putJsonObject("category") {
                put("type", "string")
                putJsonArray("enum") {
                    categoryWireNames.forEach { add(it) }
                }
                put("description", "Eine der zulässigen Kategorien (Wire-Name).")
            }
            putJsonObject("deductible") {
                put("type", "boolean")
                put("description", "Ist der Beleg für dieses individuelle Profil absetzbar?")
            }
            putJsonObject("confidence") {
                put("type", "number")
                // NOTE: numeric constraints (minimum/maximum/multipleOf) are NOT
                // supported by Claude structured outputs. The Python/TS SDKs strip
                // them client-side; this app calls the REST API directly, so sending
                // them would make the request 400. The 0–1 range is stated in the
                // description and re-checked in Kotlin (coerceIn) after parsing.
                put("description", "Sicherheit der Einschätzung zwischen 0 und 1.")
            }
            putJsonObject("citedParagraph") {
                put("type", "string")
                put("description", "Zitierter Paragraph, z. B. \"§ 35a Abs. 3 EStG\".")
            }
            putJsonObject("reason") {
                put("type", "string")
                put("description", "Kurze Begründung der individualisierten Entscheidung.")
            }
        }
        putJsonArray("required") {
            add("vendor")
            add("date")
            add("grossAmountCents")
            add("vatAmountCents")
            add("category")
            add("deductible")
            add("confidence")
            add("citedParagraph")
            add("reason")
        }
    }
}
