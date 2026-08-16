package de.hemati.steuerapp.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * On-device optical character recognition for receipt images.
 *
 * PRIVACY: OCR runs fully on-device via ML Kit Text Recognition v2. Only the
 * extracted plain TEXT produced here is ever forwarded to the Claude API —
 * the raw image bytes never leave the device.
 *
 * The default Latin recognizer covers German text including umlauts (ä/ö/ü)
 * and the sharp s (ß), so no additional language model is required.
 */
class OcrService {

    private val recognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /**
     * Recognizes text in [bitmap] and returns the full recognized text block.
     *
     * ML Kit exposes its result as a Google Play Services [com.google.android.gms.tasks.Task].
     * We bridge it to a coroutine with [suspendCancellableCoroutine] rather than
     * pulling in kotlinx-coroutines-play-services (not in the version catalog),
     * keeping the dependency surface minimal.
     */
    suspend fun recognize(bitmap: Bitmap): String =
        suspendCancellableCoroutine { continuation ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    continuation.resume(visionText.text)
                }
                .addOnFailureListener { e ->
                    continuation.resumeWithException(e)
                }
        }

    /** Releases the underlying detector. Call when the service is no longer needed. */
    fun close() {
        recognizer.close()
    }
}
