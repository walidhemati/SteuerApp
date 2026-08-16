package de.hemati.steuerapp.api

import android.content.Context
import de.hemati.steuerapp.security.ApiKeyStore
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Thrown when no Claude API key is stored. Extends [IOException] so it
 * propagates cleanly out of the OkHttp interceptor chain and can be caught by
 * [ReceiptAnalyzer] and mapped to a user-facing state.
 */
class ApiKeyMissingException :
    IOException("Kein Claude-API-Schlüssel gespeichert. Bitte in den Einstellungen eintragen.")

/**
 * Builds the Retrofit-backed [ClaudeApi]. The API key is read from
 * [ApiKeyStore] AT CALL TIME by an interceptor (never captured at construction,
 * so a key entered later takes effect without rebuilding the client).
 *
 * Model id MUST be exactly "claude-opus-4-8" (do not append date suffixes).
 * Required headers: x-api-key, anthropic-version: 2023-06-01, content-type.
 */
// Do NOT send temperature/top_p/top_k or thinking.budget_tokens — all return
// 400 on this model; extended thinking is omitted entirely.
object ClaudeClient {

    /** Exact model id — do not append date suffixes. */
    const val MODEL: String = "claude-opus-4-8"

    private const val BASE_URL = "https://api.anthropic.com/"
    private const val ANTHROPIC_VERSION = "2023-06-01"

    private val contentType = "application/json".toMediaType()

    fun create(context: Context): ClaudeApi {
        val appContext = context.applicationContext

        val authInterceptor = Interceptor { chain ->
            val apiKey = ApiKeyStore.load(appContext)
                ?: throw ApiKeyMissingException()
            val request = chain.request().newBuilder()
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
                .header("content-type", "application/json")
                .build()
            chain.proceed(request)
        }

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .connectTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        val json: Json = ClaudeJson

        return Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttp)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(ClaudeApi::class.java)
    }
}
