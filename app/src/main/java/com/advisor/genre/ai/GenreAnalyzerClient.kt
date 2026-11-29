package com.advisor.genre.ai

import android.util.Base64
import com.advisor.genre.data.model.AiAnalysisResult
import com.advisor.genre.data.model.ApiProvider
import com.advisor.genre.data.model.AppSettings
import com.advisor.genre.data.model.AudioCaptureSource
import com.advisor.genre.data.model.GenreVerdict
import com.advisor.genre.data.model.ParsedReviewPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
private data class RawAiVerdict(
    val verdict: String = "UNSURE",
    val confidence: Int = 50,
    val reasoning: String = "",
    @SerialName("suggested_genres")
    val suggestedGenres: List<String> = emptyList()
)

class GenreAnalyzerClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun analyze(
        settings: AppSettings,
        page: ParsedReviewPage,
        wavBytes: ByteArray?,
        audioSource: AudioCaptureSource
    ): AiAnalysisResult = withContext(Dispatchers.IO) {
        require(settings.apiKey.isNotBlank()) { "请先在「设置」页面填写 API Key" }

        val userPrompt = GenrePromptBuilder.buildUserPrompt(page, audioSource)
        val rawText = when (settings.provider) {
            ApiProvider.GEMINI -> callGeminiApi(settings, userPrompt, wavBytes)
            ApiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatibleApi(settings, userPrompt, wavBytes)
        }

        parseVerdictJson(rawText, audioSource)
    }

    suspend fun testConnection(settings: AppSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(settings.apiKey.isNotBlank()) { "API Key 不能为空" }
            val probePrompt = """请回复合法 JSON：{"verdict":"YES","confidence":100,"reasoning":"连接测试成功","suggested_genres":["流行"]}"""
            val text = when (settings.provider) {
                ApiProvider.GEMINI -> callGeminiApi(settings, probePrompt, null)
                ApiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatibleApi(settings, probePrompt, null)
            }
            val parsed = parseVerdictJson(text, AudioCaptureSource.METADATA_ONLY)
            "连接成功！模型响应：${parsed.reasoning.ifBlank { parsed.verdict.label }}"
        }
    }

    private fun callGeminiApi(
        settings: AppSettings,
        userPrompt: String,
        wavBytes: ByteArray?
    ): String {
        val model = settings.modelName.trim()
            .removePrefix("models/")
            .ifBlank { ApiProvider.GEMINI.defaultModel }

        // Prefer the modern Interactions API (/v1beta/interactions); if a custom relay
        // does not support it yet, transparently fall back to :generateContent.
        val interactionsAttempt = runCatching {
            callGeminiInteractionsApi(settings, model, userPrompt, wavBytes)
        }
        if (interactionsAttempt.isSuccess) {
            return interactionsAttempt.getOrThrow()
        }
        return callGeminiGenerateContentApi(settings, model, userPrompt, wavBytes)
    }

    private fun callGeminiInteractionsApi(
        settings: AppSettings,
        model: String,
        userPrompt: String,
        wavBytes: ByteArray?
    ): String {
        val base = settings.baseUrl.trim().trimEnd('/')
        val url = "$base/v1beta/interactions"

        val inputItems = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", "${GenrePromptBuilder.systemPrompt}\n\n$userPrompt")
            })
            if (wavBytes != null && wavBytes.isNotEmpty()) {
                val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
                add(buildJsonObject {
                    put("type", "audio")
                    put("mime_type", "audio/wav")
                    put("data", b64)
                })
            }
        }

        val bodyJson = buildJsonObject {
            put("model", model)
            put("store", false)
            put("input", inputItems)
        }

        val req = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", settings.apiKey.trim())
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini Interactions API 请求失败 (${resp.code}): ${respBody.take(300)}")
            }
            val root = json.parseToJsonElement(respBody).jsonObject

            // Extract text from Interactions API response (supports outputs[], steps[].content[], or output_text)
            val extracted = extractInteractionsText(root)
            if (extracted.isNotBlank()) return extracted
            throw IllegalStateException("Gemini Interactions API 未返回文本内容: ${respBody.take(200)}")
        }
    }

    private fun extractInteractionsText(root: JsonObject): String {
        val direct = root["output_text"]?.jsonPrimitive?.content
        if (!direct.isNullOrBlank()) return direct

        val outputs = root["outputs"]?.jsonArray
        if (outputs != null) {
            val texts = outputs.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                obj["text"]?.jsonPrimitive?.content
            }
            if (texts.isNotEmpty()) return texts.joinToString("\n")
        }

        val steps = root["steps"]?.jsonArray
        if (steps != null) {
            val texts = steps.flatMap { step ->
                val content = (step as? JsonObject)?.get("content") as? JsonArray ?: return@flatMap emptyList()
                content.mapNotNull { item ->
                    (item as? JsonObject)?.get("text")?.jsonPrimitive?.content
                }
            }
            if (texts.isNotEmpty()) return texts.joinToString("\n")
        }

        return ""
    }

    private fun callGeminiGenerateContentApi(
        settings: AppSettings,
        model: String,
        userPrompt: String,
        wavBytes: ByteArray?
    ): String {
        val base = settings.baseUrl.trim().trimEnd('/')
        val url = "$base/v1beta/models/$model:generateContent?key=${settings.apiKey.trim()}"

        val parts = buildJsonArray {
            add(buildJsonObject { put("text", userPrompt) })
            if (wavBytes != null && wavBytes.isNotEmpty()) {
                val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
                add(buildJsonObject {
                    put("inline_data", buildJsonObject {
                        put("mime_type", "audio/wav")
                        put("data", b64)
                    })
                })
            }
        }

        val bodyJson = buildJsonObject {
            put("system_instruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", GenrePromptBuilder.systemPrompt) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", parts)
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
            })
        }

        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini API 请求失败 (${resp.code}): ${respBody.take(300)}")
            }
            val root = json.parseToJsonElement(respBody).jsonObject
            val candidates = root["candidates"]?.jsonArray
                ?: throw IllegalStateException("Gemini 未返回 candidates: ${respBody.take(200)}")
            val contentParts = candidates.firstOrNull()
                ?.jsonObject?.get("content")
                ?.jsonObject?.get("parts")
                ?.jsonArray
                ?: throw IllegalStateException("Gemini 响应缺少 parts")
            return contentParts
                .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
                .joinToString("\n")
        }
    }

    private fun callOpenAiCompatibleApi(
        settings: AppSettings,
        userPrompt: String,
        wavBytes: ByteArray?
    ): String {
        val base = settings.baseUrl.trim().trimEnd('/')
        val endpoint = if (base.endsWith("/v1")) "$base/chat/completions" else "$base/v1/chat/completions"
        val model = settings.modelName.trim().ifBlank { ApiProvider.OPENAI_COMPATIBLE.defaultModel }

        val userContent: Any = if (wavBytes != null && wavBytes.isNotEmpty()) {
            val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
            buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", userPrompt)
                })
                add(buildJsonObject {
                    put("type", "input_audio")
                    put("input_audio", buildJsonObject {
                        put("data", b64)
                        put("format", "wav")
                    })
                })
            }
        } else {
            JsonPrimitive(userPrompt)
        }

        val bodyJson = buildJsonObject {
            put("model", model)
            put("temperature", 0.2)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", GenrePromptBuilder.systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    when (userContent) {
                        is JsonArray -> put("content", userContent)
                        is JsonPrimitive -> put("content", userContent)
                    }
                })
            })
        }

        val req = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer ${settings.apiKey.trim()}")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("OpenAI 兼容接口失败 (${resp.code}): ${respBody.take(300)}")
            }
            val root = json.parseToJsonElement(respBody).jsonObject
            val choices = root["choices"]?.jsonArray
                ?: throw IllegalStateException("接口未返回 choices: ${respBody.take(200)}")
            val msgObj = choices.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                ?: throw IllegalStateException("接口响应缺少 message")
            val contentElem = msgObj["content"]
            return when (contentElem) {
                is JsonPrimitive -> contentElem.content
                is JsonObject -> contentElem.toString()
                is JsonArray -> contentElem.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("\n")
                else -> ""
            }
        }
    }

    private fun parseVerdictJson(rawText: String, audioSource: AudioCaptureSource): AiAnalysisResult {
        val cleaned = rawText
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val startIdx = cleaned.indexOf('{')
        val endIdx = cleaned.lastIndexOf('}')
        val jsonSlice = if (startIdx >= 0 && endIdx > startIdx) {
            cleaned.substring(startIdx, endIdx + 1)
        } else {
            cleaned
        }

        val raw = runCatching {
            json.decodeFromString<RawAiVerdict>(jsonSlice)
        }.getOrElse {
            RawAiVerdict(
                verdict = "UNSURE",
                confidence = 50,
                reasoning = "模型输出非标准 JSON：${cleaned.take(60)}"
            )
        }

        val verdict = when (raw.verdict.trim().uppercase()) {
            "YES", "TRUE", "正确", "是" -> GenreVerdict.YES
            "NO", "FALSE", "错误", "否" -> GenreVerdict.NO
            else -> GenreVerdict.UNSURE
        }

        return AiAnalysisResult(
            verdict = verdict,
            confidence = raw.confidence.coerceIn(0, 100),
            reasoning = raw.reasoning.ifBlank { "AI 未提供详细理由" },
            suggestedGenres = raw.suggestedGenres.take(4),
            audioSource = audioSource,
            fromCache = false
        )
    }
}
