package de.hemati.steuerapp

import android.content.Context
import de.hemati.steuerapp.analysis.ReceiptClassificationCoordinator
import de.hemati.steuerapp.api.ReceiptAnalyzer
import de.hemati.steuerapp.data.db.AppDatabase
import de.hemati.steuerapp.data.prefs.AppPreferences
import de.hemati.steuerapp.data.repo.ReceiptRepository
import de.hemati.steuerapp.data.repo.TaxProfileRepository
import de.hemati.steuerapp.ocr.OcrService
import de.hemati.steuerapp.security.ApiKeyStore
import de.hemati.steuerapp.security.DbPassphraseProvider
import de.hemati.steuerapp.security.ImageCrypto

/**
 * Minimal hand-rolled dependency container.
 *
 * A single-user, single-process app does not warrant a DI framework (Hilt/Dagger),
 * so we expose lazily-constructed singletons here. [init] must be called once from
 * [SteuerApp.onCreate] AFTER `TinkKeyManager.init`, because building the encrypted
 * database reads the Tink-wrapped SQLCipher passphrase.
 *
 * ViewModels obtain their collaborators through the `factory` helpers on each
 * screen (steps 9–11), which read from these singletons.
 */
object ServiceLocator {

    @Volatile
    private var appContext: Context? = null

    private fun requireContext(): Context =
        appContext ?: error("ServiceLocator.init(context) must be called before use")

    /**
     * Application [Context] for collaborators that legitimately need one
     * (e.g. [de.hemati.steuerapp.security.ApiKeyStore] / [de.hemati.steuerapp.security.DataWiper]
     * used by the Settings ViewModel). Always the application context, never an Activity.
     */
    val applicationContext: Context get() = requireContext()

    /** Wires the application context. Idempotent. */
    @Synchronized
    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    /** Encrypted Room/SQLCipher database. Passphrase comes from Tink-wrapped storage. */
    val database: AppDatabase by lazy {
        val ctx = requireContext()
        val passphrase = DbPassphraseProvider.getOrCreate(ctx)
        // SupportOpenHelperFactory takes ownership of the byte[] and zeroes it after open.
        AppDatabase.build(ctx, passphrase)
    }

    /** File-at-rest encryption for receipt images (Tink StreamingAEAD). */
    val imageCrypto: ImageCrypto by lazy { ImageCrypto(requireContext()) }

    val receiptRepository: ReceiptRepository by lazy {
        ReceiptRepository(database.receiptDao())
    }

    val taxProfileRepository: TaxProfileRepository by lazy {
        TaxProfileRepository(database.taxProfileDao())
    }

    /** On-device ML Kit OCR (no network). */
    val ocrService: OcrService by lazy { OcrService() }

    /**
     * Claude-backed receipt analyzer. Reads the API key from the encrypted
     * [ApiKeyStore] at call time, so a key entered later in Settings takes effect
     * without recreating this instance.
     *
     * Stays `lazy` and is dereferenced ONLY from inside the coordinator's AI branch:
     * on a device that never enables AI the whole Retrofit/OkHttp stack is never built.
     */
    val receiptAnalyzer: ReceiptAnalyzer by lazy { ReceiptAnalyzer(requireContext()) }

    /**
     * The classifier entry point used by the capture pipeline: local rules always,
     * Claude only on explicit opt-in.
     *
     * Both gates are passed as lambdas so they are evaluated per capture rather than
     * captured here — the user can flip the Settings switch or store a key at any time,
     * and the very next capture must see it.
     */
    val classificationCoordinator: ReceiptClassificationCoordinator by lazy {
        ReceiptClassificationCoordinator(
            isAiEnabled = { AppPreferences.isAiEnabled(requireContext()) },
            hasApiKey = { ApiKeyStore.hasKey(requireContext()) },
            analyzerProvider = { receiptAnalyzer },
        )
    }
}
