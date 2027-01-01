package com.mai.assistant.engine

import android.content.Context
import android.net.Uri
import com.mai.assistant.data.ModelDownloadState
import com.mai.assistant.data.RecommendedModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * 1-tap in-app .gguf auto-downloader storing models in a persistent folder
 * (surviving APK updates). Supports HTTP Range Resume, Cancel, live MB/s + %,
 * and GGUF header verification on completion.
 */
object ModelDownloader {

    val RECOMMENDED_MODELS: List<RecommendedModel> = listOf(
        RecommendedModel(
            id = "qwen2.5-3b-q4",
            label = "Qwen2.5-3B-Instruct (Smarter)",
            fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
            approxSize = "~1.9 GB",
            url = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            description = "Smarter reasoning & stronger Hinglish quality (needs ~3.5 GB free RAM)",
        ),
        RecommendedModel(
            id = "qwen2.5-1.5b-q4",
            label = "Qwen2.5-1.5B-Instruct (Fast & Balanced)",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            approxSize = "~1.0 GB",
            url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            description = "Best speed balance for Redmi 12 5G (fast, great Hinglish/English)",
        ),
        RecommendedModel(
            id = "llama-3.2-1b-q4",
            label = "Llama-3.2-1B-Instruct (Ultra Light)",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            approxSize = "~0.8 GB",
            url = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            description = "Fastest & lightest RAM footprint for older/budget devices",
        ),
    )

    fun modelsDir(context: Context): File {
        val dir = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    suspend fun downloadWithResume(
        context: Context,
        model: RecommendedModel,
        onProgress: (ModelDownloadState) -> Unit,
    ): GgufValidationResult = withContext(Dispatchers.IO) {
        val dir = modelsDir(context)
        val finalFile = File(dir, model.fileName)
        val partFile = File(dir, "${model.fileName}.part")

        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(model.url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10000
                readTimeout = 20000
                if (existingBytes > 0L) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                }
            }
            val code = conn.responseCode
            val resumed = code == HttpURLConnection.HTTP_PARTIAL
            if (!resumed && code != HttpURLConnection.HTTP_OK) {
                return@withContext GgufValidationResult(
                    valid = false,
                    fileName = model.fileName,
                    error = "Download server returned HTTP $code.",
                )
            }
            if (!resumed) {
                existingBytes = 0L
            }

            val contentLen = conn.contentLengthLong.coerceAtLeast(0L)
            val totalBytes = if (contentLen > 0L) existingBytes + contentLen else 0L
            var downloaded = existingBytes
            val startTime = System.currentTimeMillis()
            var lastEmit = 0L

            conn.inputStream.use { input ->
                RandomAccessFile(partFile, "rw").use { raf ->
                    if (resumed) raf.seek(existingBytes) else raf.setLength(0L)
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (!coroutineContext.isActive) {
                            onProgress(
                                ModelDownloadState(
                                    active = false,
                                    modelId = model.id,
                                    fileName = model.fileName,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    percent = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0,
                                    paused = true,
                                )
                            )
                            return@withContext GgufValidationResult(
                                valid = false,
                                fileName = model.fileName,
                                error = "Download paused. Tap Resume anytime.",
                            )
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 250L) {
                            lastEmit = now
                            val elapsedSec = ((now - startTime).coerceAtLeast(1L)) / 1000.0
                            val speedMbps = ((downloaded - existingBytes) / (1024.0 * 1024.0) / elapsedSec).toFloat()
                            val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
                            onProgress(
                                ModelDownloadState(
                                    active = true,
                                    modelId = model.id,
                                    fileName = model.fileName,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    speedMbps = speedMbps,
                                    percent = pct,
                                )
                            )
                        }
                    }
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                return@withContext GgufValidationResult(
                    valid = false,
                    fileName = model.fileName,
                    error = "Failed to finalize downloaded file.",
                )
            }

            // Validate GGUF magic header
            val header = ByteArray(8)
            finalFile.inputStream().use { it.read(header) }
            val magicOk = header[0] == 'G'.code.toByte() && header[1] == 'G'.code.toByte() &&
                header[2] == 'U'.code.toByte() && header[3] == 'F'.code.toByte()
            if (!magicOk) {
                return@withContext GgufValidationResult(
                    valid = false,
                    fileName = model.fileName,
                    error = "Downloaded file failed GGUF header verification.",
                )
            }
            val version = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            GgufValidationResult(
                valid = true,
                uri = Uri.fromFile(finalFile).toString(),
                fileName = model.fileName,
                sizeBytes = finalFile.length(),
                ggufVersion = version,
            )
        } catch (e: Exception) {
            GgufValidationResult(
                valid = false,
                fileName = model.fileName,
                error = "Download error: ${e.message}",
            )
        } finally {
            conn?.disconnect()
        }
    }
}
