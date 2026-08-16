package de.hemati.steuerapp.security

import android.content.Context
import com.google.crypto.tink.StreamingAead
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Encrypts and decrypts receipt image files at rest using Tink StreamingAEAD.
 *
 * The file name is used as associated data so ciphertext cannot be silently
 * moved/renamed to impersonate another receipt. Encrypted images live under
 * context.filesDir/receipts/.
 */
class ImageCrypto(private val context: Context) {

    private val streamingAead: StreamingAead = TinkKeyManager.streamingAead(context)

    /** Directory holding encrypted receipt images (created on demand). */
    fun receiptsDir(): File =
        File(context.filesDir, RECEIPTS_DIR).apply { if (!exists()) mkdirs() }

    /** Encrypts [plain] into [dest], binding the ciphertext to dest's file name. */
    fun encryptToFile(plain: ByteArray, dest: File) {
        dest.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val aad = dest.name.toByteArray(Charsets.UTF_8)
        dest.outputStream().use { fileOut ->
            streamingAead.newEncryptingStream(fileOut, aad).use { cipherOut ->
                cipherOut.write(plain)
            }
        }
    }

    /** Decrypts [src] fully into memory, verifying it against src's file name. */
    fun decryptFromFile(src: File): ByteArray {
        val aad = src.name.toByteArray(Charsets.UTF_8)
        val buffer = ByteArrayOutputStream()
        src.inputStream().use { fileIn ->
            streamingAead.newDecryptingStream(fileIn, aad).use { cipherIn ->
                cipherIn.copyTo(buffer)
            }
        }
        return buffer.toByteArray()
    }

    companion object {
        const val RECEIPTS_DIR = "receipts"
    }
}
