package com.mai.assistant.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GgufValidationResult(
    val valid: Boolean,
    val uri: String = "",
    val fileName: String = "",
    val sizeBytes: Long = 0L,
    val ggufVersion: Int = 0,
    val error: String? = null,
)

/**
 * Handles persistent SAF Storage Model Picker URIs for external .gguf weights
 * (e.g. Qwen2.5-1.5B-Instruct-Q4_K_M.gguf or Llama-3.2-1B-Instruct).
 * Zero weights are bundled inside the APK so updates never re-download 1 GB files.
 */
object LocalModelManager {
    private val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

    fun persistAndInspect(context: Context, uri: Uri): GgufValidationResult {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Some document providers don't support persistable grants; continue inspecting cleanly
        }

        var fileName = uri.lastPathSegment ?: "model.gguf"
        var sizeBytes = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) fileName = c.getString(nameIdx)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) sizeBytes = c.getLong(sizeIdx)
                }
            }

        if (!fileName.lowercase().endsWith(".gguf")) {
            return GgufValidationResult(
                valid = false,
                fileName = fileName,
                error = "Selected file '$fileName' does not end with .gguf.",
            )
        }

        return try {
            val header = ByteArray(8)
            val read = context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: -1
            if (read < 8) {
                return GgufValidationResult(
                    valid = false,
                    fileName = fileName,
                    error = "File is too small or unreadable.",
                )
            }
            val magicOk = header.copyOfRange(0, 4).contentEquals(GGUF_MAGIC)
            if (!magicOk) {
                return GgufValidationResult(
                    valid = false,
                    fileName = fileName,
                    error = "Invalid GGUF header magic. Choose a valid quantized .gguf model file.",
                )
            }
            val version = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            GgufValidationResult(
                valid = true,
                uri = uri.toString(),
                fileName = fileName,
                sizeBytes = sizeBytes,
                ggufVersion = version,
            )
        } catch (e: Exception) {
            GgufValidationResult(
                valid = false,
                fileName = fileName,
                error = "Could not inspect model file: ${e.message}",
            )
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format("%.2f GB", gb)
        else String.format("%.0f MB", bytes.toDouble() / (1024.0 * 1024.0))
    }
}
