package de.hemati.steuerapp.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

// kotlinx.serialization DTOs for the Anthropic Messages API
// (POST https://api.anthropic.com/v1/messages).
//
// IMPORTANT — parameters that are 400 (Bad Request) on claude-opus-4-8 and are
// therefore intentionally ABSENT from these models:
//   - temperature / top_p / top_k
//   - thinking.budget_tokens
// Thinking is simply omitted (equivalent to no extended thinking). Do not add
// these fields back.

/** Shared Json instance for the Claude API. */
val ClaudeJson: Json = Json {
    // Do not serialize null fields (e.g. omit system / output_config when unset).
    explicitNulls = false
    // Tolerate new/unknown fields the API may add over time.
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class ClaudeRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int = 4096,
    val system: String? = null,
    val messages: List<ClaudeMessage>,
    @SerialName("output_config") val outputConfig: OutputConfig? = null,
)

@Serializable
data class ClaudeMessage(
    val role: String,
    val content: String,
)

/**
 * Structured-output request wrapper. Maps to the JSON body field
 * "output_config": { "format": { ... } }.
 */
@Serializable
data class OutputConfig(
    val format: OutputFormat,
)

@Serializable
data class OutputFormat(
    val type: String = "json_schema",
    val schema: JsonObject,
)

@Serializable
data class ClaudeResponse(
    val content: List<ContentBlock> = emptyList(),
    @SerialName("stop_reason") val stopReason: String? = null,
    val model: String? = null,
)

@Serializable
data class ContentBlock(
    val type: String,
    val text: String? = null,
)

/** Error envelope returned by the API on non-2xx responses. */
@Serializable
data class ClaudeErrorBody(
    val type: String? = null,
    val error: ClaudeError? = null,
)

@Serializable
data class ClaudeError(
    val type: String? = null,
    val message: String? = null,
)
