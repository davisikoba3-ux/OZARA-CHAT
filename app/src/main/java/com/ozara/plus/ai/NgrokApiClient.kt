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
            val endpointsRes = queryNgrokList(
                url = "https://api.ngrok.com/endpoints",
                arrayKey = "endpoints",
                apiKey = apiKey
            )
            endpointsRes.onFailure { err ->
                return@withContext Result.failure(err)
            }
            val combined = endpointsRes.getOrDefault(emptyList()).toMutableList()
            if (combined.isEmpty()) {
                val tunnelsRes = queryNgrokList(
                    url = "https://api.ngrok.com/tunnels",
                    arrayKey = "tunnels",
                    apiKey = apiKey
                )
                tunnelsRes.getOrNull()?.forEach { t ->
                    if (combined.none { it.publicUrl == t.publicUrl }) {
                        combined.add(t)
                    }
                }
            }
            Result.success(combined)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun queryNgrokList(
        url: String,
        arrayKey: String,
        apiKey: String
    ): Result<List<NgrokEndpoint>> {
        val request = Request.Builder()
            .url(url)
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
                val hint = if ((response.code == 401 || response.code == 403) &&
                    apiKey.contains("_") && !apiKey.startsWith("ak_")
                ) {
                    " (This looks like an ngrok CLI Authtoken; create a REST API Key in dashboard.ngrok.com/api or paste a live tunnel URL below.)"
                } else {
                    ""
                }
                return Result.failure(
                    IllegalStateException("ngrok API HTTP ${response.code}: $errMsg$hint")
                )
            }
            val root = JSONObject(raw)
            val arr = root.optJSONArray(arrayKey) ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val publicUrl = obj.optString("public_url")
                    if (publicUrl.isNotBlank()) {
                        add(
                            NgrokEndpoint(
                                id = obj.optString("id").ifBlank { publicUrl },
                                publicUrl = publicUrl,
                                proto = obj.optString("proto").ifBlank { "https" },
                                type = obj.optString("type").ifBlank { arrayKey },
                                hostport = obj.optString("hostport")
                            )
                        )
                    }
                }
            }
            return Result.success(items)
        }
    }

    suspend fun queryEndpointChat(
        endpointUrl: String,
        prompt: String,
        historyPairs: List<Pair<String, String>>
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanBase = endpointUrl.trim().trimEnd('/')
        if (cleanBase.isBlank() || (!cleanBase.startsWith("https://") && !cleanBase.startsWith("http://"))) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter a valid https:// ngrok tunnel URL.")
            )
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

            val candidateUrls = when {
                cleanBase.endsWith("/v1/chat/completions") ||
                    cleanBase.endsWith("/api/chat") ||
                    cleanBase.endsWith("/chat") -> listOf(cleanBase)
                else -> listOf(
                    "$cleanBase/v1/chat/completions",
                    "$cleanBase/api/chat",
                    "$cleanBase/chat",
                    cleanBase
                )
            }

            var lastCode = 0
            var lastBody = ""
            for (targetUrl in candidateUrls) {
                val request = Request.Builder()
                    .url(targetUrl)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "application/json")
                    .addHeader("ngrok-skip-browser-warning", "true")
                    .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    lastCode = response.code
                    lastBody = raw
                    if (response.isSuccessful) {
                        val parsed = parseFlexibleAiReply(raw)
                        if (parsed.isNotBlank()) {
                            return@withContext Result.success(parsed)
                        }
                    } else if (response.code != 404 && response.code != 405 && candidateUrls.size > 1) {
                        return@withContext Result.failure(
                            IllegalStateException("ngrok endpoint returned HTTP ${response.code}: ${raw.take(180)}")
                        )
                    }
                }
            }
            if (lastCode in 200..299) {
                Result.failure(IllegalStateException("ngrok tunnel returned an empty AI response."))
            } else {
                Result.failure(
                    IllegalStateException("ngrok endpoint returned HTTP $lastCode: ${lastBody.take(180)}")
                )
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
                .ifBlank { json.optString("output") }
                .ifBlank { json.optString("answer") }
                .ifBlank { json.optString("text") }
                .ifBlank { json.optJSONObject("message")?.optString("content").orEmpty() }
        }.getOrDefault(trimmed)
    }
}
