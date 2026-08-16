package de.hemati.steuerapp.api

import retrofit2.http.Body
import retrofit2.http.POST

/**
 * Retrofit interface for the Anthropic Messages API. Headers (x-api-key,
 * anthropic-version, content-type) are injected by the OkHttp interceptor
 * configured in [ClaudeClient], so they are not declared here.
 */
interface ClaudeApi {

    @POST("v1/messages")
    suspend fun createMessage(@Body req: ClaudeRequest): ClaudeResponse
}
