package com.ozara.plus.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream

private const val TAG = "OzaAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

object OzaAiRepository {

    private val assistantInstruction: Content by lazy {
        content {
            text(
                "You are Oza AI, a fast, creative Meta AI-style assistant inside OZARA+. " +
                    "Answer clearly, concisely, and helpfully. If a user asks to generate an image, " +
                    "confirm or craft crisp visual details."
            )
        }
    }

    private fun createTextModel(modelName: String, budgetTokens: Int): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingBudget = budgetTokens
                }
            },
            systemInstruction = assistantInstruction
        )

    private val primaryTextModel: GenerativeModel by lazy {
        createTextModel(modelName = "gemini-4-hydrogen", budgetTokens = 512)
    }

    private val fallbackTextModel: GenerativeModel by lazy {
        createTextModel(modelName = "gemini-3.5-flash-lite", budgetTokens = 0)
    }

    private val imageGenModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryTextModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackTextModel) }
    }

    suspend fun streamChatTurn(
        history: List<Content>,
        userPrompt: String,
        attachmentBitmap: Bitmap? = null,
        onPartialText: suspend (String) -> Unit
    ): String {
        val fullText = runWithFallback { model ->
            val accumulated = StringBuilder()
            if (attachmentBitmap != null) {
                val safeBitmap = downscaleBitmap(attachmentBitmap, 1280)
                val multimodalContent = content("user") {
                    image(safeBitmap)
                    text(userPrompt)
                }
                model.generateContentStream(multimodalContent).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onPartialText(accumulated.toString())
                    }
                }
            } else {
                val chat = model.startChat(history = history)
                chat.sendMessageStream(userPrompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onPartialText(accumulated.toString())
                    }
                }
            }
            accumulated.toString()
        }
        return fullText
    }

    suspend fun translateText(
        sourceText: String,
        targetLanguageName: String
    ): String? = runCatching {
        runWithFallback { model ->
            val prompt = "Translate the following message naturally into $targetLanguageName. " +
                "Reply with ONLY the translated text and nothing else:\n\n$sourceText"
            model.generateContent(prompt).text?.trim()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    suspend fun generateAndSaveImage(
        context: Context,
        promptText: String,
        referenceBitmap: Bitmap? = null
    ): File = withContext(Dispatchers.IO) {
        val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
            val response = if (referenceBitmap != null) {
                val safeBitmap = downscaleBitmap(referenceBitmap, 1280)
                imageGenModel.generateContent(
                    content {
                        image(safeBitmap)
                        text(promptText)
                    }
                )
            } else {
                imageGenModel.generateContent(promptText)
            }
            val imagePart = response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()
            imagePart?.image
        } ?: throw IllegalStateException("No image was returned by the model.")

        saveBitmapToMediaDir(context, bitmap)
    }

    fun decodeUriToBitmap(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.getOrNull()
    }

    private fun saveBitmapToMediaDir(context: Context, bitmap: Bitmap): File {
        val mediaDir = File(context.filesDir, "ozara_media").apply { mkdirs() }
        val file = File(mediaDir, "oza_ai_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        return file
    }

    private fun downscaleBitmap(source: Bitmap, maxDimension: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxDimension && h <= maxDimension) return source
        val scale = minOf(maxDimension.toFloat() / w, maxDimension.toFloat() / h)
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    fun isImagePrompt(prompt: String): Boolean {
        val lower = prompt.trim().lowercase()
        if (lower.startsWith("/imagine")) return true
        val triggers = listOf(
            "generate image",
            "generate an image",
            "create image",
            "create an image",
            "create photo",
            "create a photo",
            "make image",
            "make an image",
            "draw ",
            "paint ",
            "illustration of",
            "picture of",
            "image of",
            "imagine "
        )
        return triggers.any { lower.contains(it) }
    }

    fun extractImagePrompt(rawPrompt: String): String {
        val trimmed = rawPrompt.trim()
        return when {
            trimmed.lowercase().startsWith("/imagine") ->
                trimmed.drop(8).trim().ifBlank { "imaginative digital art" }
            trimmed.lowercase().startsWith("imagine ") ->
                trimmed.drop(8).trim().ifBlank { "imaginative digital art" }
            else -> trimmed
        }
    }
}
