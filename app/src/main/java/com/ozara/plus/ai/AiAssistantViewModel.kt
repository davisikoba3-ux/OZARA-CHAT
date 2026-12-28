package com.ozara.plus.ai

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

private const val TAG = "AiAssistantViewModel"

sealed interface AiTurnUiState {
    data object Idle : AiTurnUiState
    data object Loading : AiTurnUiState
    data class Streaming(val partialText: String) : AiTurnUiState
    data class GeneratingImage(val prompt: String) : AiTurnUiState
    data class Success(val info: String = "") : AiTurnUiState
    data class Error(val message: String) : AiTurnUiState
}

enum class AiBackendMode {
    FIREBASE_AI,
    NGROK_TUNNEL
}

sealed interface NgrokConnectionState {
    data object NotConfigured : NgrokConnectionState
    data object Checking : NgrokConnectionState
    data class Connected(val endpoints: List<NgrokEndpoint>) : NgrokConnectionState
    data class Error(val message: String) : NgrokConnectionState
}

data class OzaAiMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val imagePath: String = "",
    val sourceBadge: String = "",
    val isStreaming: Boolean = false,
    val isError: Boolean = false
)

data class AiAssistantUiState(
    val messages: List<OzaAiMessage> = emptyList(),
    val turnState: AiTurnUiState = AiTurnUiState.Idle,
    val backendMode: AiBackendMode = AiBackendMode.FIREBASE_AI,
    val ngrokState: NgrokConnectionState = NgrokConnectionState.NotConfigured,
    val selectedNgrokEndpoint: NgrokEndpoint? = null,
    val savedTunnelUrl: String = "",
    val forceImagineMode: Boolean = false,
    val attachedBitmap: Bitmap? = null,
    val attachedPreviewUri: String = ""
)

class AiAssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(
        AiAssistantUiState(
            messages = listOf(
                OzaAiMessage(
                    isUser = false,
                    text = "Hey! I'm Oza AI. Ask me anything, attach a photo to edit/analyze, or tap Imagine to create AI artwork right here or inside any OZARA+ chat.",
                    sourceBadge = "Oza AI • Gemini"
                )
            )
        )
    )
    val uiState: StateFlow<AiAssistantUiState> = _uiState.asStateFlow()

    private val geminiHistory = mutableListOf<Content>()
    private val ngrokHistory = mutableListOf<Pair<String, String>>()

    private val prefs = application.getSharedPreferences("ozara_ai_prefs", android.content.Context.MODE_PRIVATE)

    init {
        val savedUrl = prefs.getString("custom_ngrok_url", "").orEmpty().trim()
        if (savedUrl.isNotBlank()) {
            _uiState.update { it.copy(savedTunnelUrl = savedUrl) }
        }
        refreshNgrokStatus()
    }

    fun toggleImagineMode() {
        _uiState.update { it.copy(forceImagineMode = !it.forceImagineMode) }
    }

    fun setBackendMode(mode: AiBackendMode, endpoint: NgrokEndpoint? = null) {
        _uiState.update { cur ->
            cur.copy(
                backendMode = mode,
                selectedNgrokEndpoint = endpoint ?: cur.selectedNgrokEndpoint
            )
        }
    }

    fun connectCustomTunnelUrl(rawUrl: String): Boolean {
        val clean = rawUrl.trim().trimEnd('/')
        if (!clean.startsWith("https://") && !clean.startsWith("http://")) {
            return false
        }
        prefs.edit().putString("custom_ngrok_url", clean).apply()
        val manualEp = NgrokEndpoint(
            id = "manual_${clean.hashCode()}",
            publicUrl = clean,
            proto = if (clean.startsWith("https://")) "https" else "http",
            type = "manual",
            hostport = clean.removePrefix("https://").removePrefix("http://")
        )
        _uiState.update { cur ->
            cur.copy(
                savedTunnelUrl = clean,
                backendMode = AiBackendMode.NGROK_TUNNEL,
                selectedNgrokEndpoint = manualEp
            )
        }
        return true
    }

    fun attachPhotoFromUri(uri: Uri) {
        val bmp = OzaAiRepository.decodeUriToBitmap(getApplication(), uri)
        if (bmp != null) {
            _uiState.update {
                it.copy(
                    attachedBitmap = bmp,
                    attachedPreviewUri = uri.toString()
                )
            }
        }
    }

    fun clearAttachedPhoto() {
        _uiState.update { it.copy(attachedBitmap = null, attachedPreviewUri = "") }
    }

    fun refreshNgrokStatus() {
        if (!NgrokApiClient.isConfigured()) {
            _uiState.update { it.copy(ngrokState = NgrokConnectionState.NotConfigured) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(ngrokState = NgrokConnectionState.Checking) }
            NgrokApiClient.fetchActiveEndpoints()
                .onSuccess { endpoints ->
                    _uiState.update { cur ->
                        val nextSelected = cur.selectedNgrokEndpoint
                            ?.takeIf { sel -> endpoints.any { it.id == sel.id } }
                            ?: endpoints.firstOrNull()
                        cur.copy(
                            ngrokState = NgrokConnectionState.Connected(endpoints),
                            selectedNgrokEndpoint = nextSelected
                        )
                    }
                }
                .onFailure { err ->
                    Log.e(TAG, "ngrok endpoint check failed", err)
                    _uiState.update {
                        it.copy(
                            ngrokState = NgrokConnectionState.Error(
                                err.localizedMessage ?: "Failed to query ngrok API."
                            )
                        )
                    }
                }
        }
    }

    fun sendPrompt(rawInput: String) {
        val prompt = rawInput.trim()
        if (prompt.isBlank()) return
        val current = _uiState.value
        if (current.turnState is AiTurnUiState.Loading ||
            current.turnState is AiTurnUiState.Streaming ||
            current.turnState is AiTurnUiState.GeneratingImage
        ) {
            return
        }

        val attachedBmp = current.attachedBitmap
        val attachedUri = current.attachedPreviewUri
        val isImagine = current.forceImagineMode || OzaAiRepository.isImagePrompt(prompt)

        val userMsg = OzaAiMessage(
            isUser = true,
            text = prompt,
            imagePath = attachedUri
        )

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                attachedBitmap = null,
                attachedPreviewUri = "",
                forceImagineMode = false
            )
        }

        if (isImagine) {
            generateImageTurn(
                cleanPrompt = OzaAiRepository.extractImagePrompt(prompt),
                referenceBitmap = attachedBmp
            )
        } else if (current.backendMode == AiBackendMode.NGROK_TUNNEL && current.selectedNgrokEndpoint != null) {
            sendNgrokTurn(prompt, current.selectedNgrokEndpoint)
        } else {
            sendGeminiChatTurn(prompt, attachedBmp)
        }
    }

    private fun generateImageTurn(cleanPrompt: String, referenceBitmap: Bitmap?) {
        val pendingId = UUID.randomUUID().toString()
        val pendingBubble = OzaAiMessage(
            id = pendingId,
            isUser = false,
            text = "Creating AI image for \"$cleanPrompt\" (usually takes 30–60s)...",
            sourceBadge = "Oza AI • Nano Banana 2.1",
            isStreaming = true
        )
        _uiState.update {
            it.copy(
                messages = it.messages + pendingBubble,
                turnState = AiTurnUiState.GeneratingImage(cleanPrompt)
            )
        }

        viewModelScope.launch {
            try {
                val file = OzaAiRepository.generateAndSaveImage(
                    context = getApplication(),
                    promptText = cleanPrompt,
                    referenceBitmap = referenceBitmap
                )
                replaceBubble(
                    pendingId,
                    OzaAiMessage(
                        id = pendingId,
                        isUser = false,
                        text = cleanPrompt,
                        imagePath = file.absolutePath,
                        sourceBadge = "Oza AI • Image Created"
                    )
                )
                _uiState.update { it.copy(turnState = AiTurnUiState.Success()) }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Image generation timed out", e)
                val msg = "Image generation timed out after 60 seconds. Please try again."
                markBubbleError(pendingId, msg)
            } catch (e: QuotaExceededException) {
                Log.e(TAG, "Image generation quota exceeded", e)
                val msg = "Rate limit or quota exceeded for image generation. Please check Firebase Blaze billing/quota."
                markBubbleError(pendingId, msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                val msg = e.localizedMessage ?: "Image generation failed."
                markBubbleError(pendingId, msg)
            }
        }
    }

    private fun sendGeminiChatTurn(prompt: String, attachmentBitmap: Bitmap?) {
        val streamingId = UUID.randomUUID().toString()
        val pendingBubble = OzaAiMessage(
            id = streamingId,
            isUser = false,
            text = "Thinking...",
            sourceBadge = "Oza AI • Gemini",
            isStreaming = true
        )
        _uiState.update {
            it.copy(
                messages = it.messages + pendingBubble,
                turnState = AiTurnUiState.Loading
            )
        }

        viewModelScope.launch {
            try {
                val replyText = OzaAiRepository.streamChatTurn(
                    history = geminiHistory.toList(),
                    userPrompt = prompt,
                    attachmentBitmap = attachmentBitmap
                ) { partial ->
                    _uiState.update { cur ->
                        cur.copy(
                            turnState = AiTurnUiState.Streaming(partial),
                            messages = cur.messages.map { m ->
                                if (m.id == streamingId) m.copy(text = partial, isStreaming = true) else m
                            }
                        )
                    }
                }
                if (replyText.isNotBlank()) {
                    if (attachmentBitmap == null) {
                        geminiHistory.add(content("user") { text(prompt) })
                        geminiHistory.add(content("model") { text(replyText) })
                    }
                    replaceBubble(
                        streamingId,
                        OzaAiMessage(
                            id = streamingId,
                            isUser = false,
                            text = replyText,
                            sourceBadge = "Oza AI • Gemini"
                        )
                    )
                    _uiState.update { it.copy(turnState = AiTurnUiState.Success()) }
                } else {
                    markBubbleError(streamingId, "Model returned an empty response.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini chat timed out", e)
                markBubbleError(streamingId, "Response timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini chat failed", e)
                markBubbleError(streamingId, e.localizedMessage ?: "AI request failed.")
            }
        }
    }

    private fun sendNgrokTurn(prompt: String, endpoint: NgrokEndpoint) {
        val pendingId = UUID.randomUUID().toString()
        val pendingBubble = OzaAiMessage(
            id = pendingId,
            isUser = false,
            text = "Contacting ${endpoint.publicUrl}...",
            sourceBadge = "ngrok • ${endpoint.publicUrl.removePrefix("https://")}",
            isStreaming = true
        )
        _uiState.update {
            it.copy(
                messages = it.messages + pendingBubble,
                turnState = AiTurnUiState.Loading
            )
        }

        viewModelScope.launch {
            NgrokApiClient.queryEndpointChat(
                endpointUrl = endpoint.publicUrl,
                prompt = prompt,
                historyPairs = ngrokHistory
            ).onSuccess { reply ->
                ngrokHistory.add("user" to prompt)
                ngrokHistory.add("assistant" to reply)
                replaceBubble(
                    pendingId,
                    OzaAiMessage(
                        id = pendingId,
                        isUser = false,
                        text = reply,
                        sourceBadge = "ngrok • ${endpoint.publicUrl.removePrefix("https://")}"
                    )
                )
                _uiState.update { it.copy(turnState = AiTurnUiState.Success()) }
            }.onFailure { err ->
                Log.e(TAG, "ngrok endpoint query failed", err)
                markBubbleError(
                    pendingId,
                    err.localizedMessage ?: "Failed to query ngrok tunnel."
                )
            }
        }
    }

    private fun replaceBubble(id: String, replacement: OzaAiMessage) {
        _uiState.update { cur ->
            cur.copy(messages = cur.messages.map { if (it.id == id) replacement else it })
        }
    }

    private fun markBubbleError(id: String, errorMessage: String) {
        _uiState.update { cur ->
            cur.copy(
                turnState = AiTurnUiState.Error(errorMessage),
                messages = cur.messages.map {
                    if (it.id == id) {
                        it.copy(
                            text = "Error: $errorMessage",
                            isStreaming = false,
                            isError = true,
                            sourceBadge = "Oza AI • Error"
                        )
                    } else it
                }
            )
        }
    }
}
