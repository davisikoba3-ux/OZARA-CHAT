package com.ozara.plus.ai

import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class NgrokEndpoint(
    val id: String,
    val publicUrl: String,
    val proto: String,
    val type: String,
    val hostport: String
)

object NgrokApiClient {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun isConfigured(): Boolean {
        val key = BuildConfig.NGROK_API_KEY.trim()
        return key.isNotEmpty() && key != "NGROK_API_KEY_DEFAULT_VALUE"
    }

    suspend fun fetchActiveEndpoints(): Result<List<NgrokEndpoint>> = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.NGROK_API_KEY.trim()
        if (!isConfigured()) {
            return@withContext Result.failure(
                IllegalStateException("NGROK_API_KEY is not configured in the AI Studio Secrets panel.")
            )
        }
        try {
            val request = Request.Builder()
                .url("https://api.ngrok.com/endpoints")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Ngrok-Version", "2")
                .addHeader("Accept", "application/json")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = runCatching {
                        JSONObject(raw).optString("msg").ifBlank { response.message }
                    }.getOrDefault(response.message)
                    return@withContext Result.failure(
                        IllegalStateException("ngrok API HTTP ${response.code}: $errMsg")
                    )
                }
                val root = JSONObject(raw)
                val arr = root.optJSONArray("endpoints") ?: JSONArray()
                val endpoints = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val url = obj.optString("public_url")
                        if (url.isNotBlank()) {
                            add(
                                NgrokEndpoint(
                                    id = obj.optString("id"),
                                    publicUrl = url,
                                    proto = obj.optString("proto"),
                                    type = obj.optString("type"),
                                    hostport = obj.optString("hostport")
                                )
                            )
                        }
                    }
                }
                Result.success(endpoints)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun queryEndpointChat(
        endpointUrl: String,
        prompt: String,
        historyPairs: List<Pair<String, String>>
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanBase = endpointUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("No active ngrok endpoint selected."))
        }
        try {
            val messagesArray = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", "You are Oza AI inside OZARA+."))
                historyPairs.takeLast(8).forEach { (role, content) ->
                    put(JSONObject().put("role", role).put("content", content))
                }
                put(JSONObject().put("role", "user").put("content", prompt))
            }
            val bodyJson = JSONObject()
                .put("messages", messagesArray)
                .put("prompt", prompt)
                .put("stream", false)

            val targetUrl = when {
                cleanBase.endsWith("/v1/chat/completions") || cleanBase.endsWith("/chat") -> cleanBase
                else -> "$cleanBase/v1/chat/completions"
            }

            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .addHeader("Content-Type", "application/json")
                .addHeader("ngrok-skip-browser-warning", "true")
                .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))

            val apiKey = BuildConfig.NGROK_API_KEY.trim()
            if (isConfigured()) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("ngrok endpoint returned HTTP ${response.code}: ${raw.take(180)}")
                    )
                }
                val parsed = parseFlexibleAiReply(raw)
                if (parsed.isBlank()) {
                    Result.failure(IllegalStateException("ngrok tunnel returned an empty AI response."))
                } else {
                    Result.success(parsed)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseFlexibleAiReply(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return runCatching {
            val json = JSONObject(trimmed)
            val choices = json.optJSONArray("choices")
            if (choices != null && choices.length() > 0) {
                val first = choices.optJSONObject(0)
                val msgContent = first?.optJSONObject("message")?.optString("content")
                if (!msgContent.isNullOrBlank()) return msgContent
                val textField = first?.optString("text")
                if (!textField.isNullOrBlank()) return textField
            }
            json.optString("reply")
                .ifBlank { json.optString("response") }
                .ifBlank { json.optString("text") }
                .ifBlank { json.optJSONObject("message")?.optString("content").orEmpty() }
        }.getOrDefault(trimmed)
    }
}
