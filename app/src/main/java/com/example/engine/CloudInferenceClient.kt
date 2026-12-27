package com.example.engine

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

enum class ExecutionMode(val label: String, val shortLabel: String) {
  LOCAL_ONLY("Local Only", "LOCAL"),
  HYBRID("Hybrid (Local → Cloud)", "HYBRID"),
  CLOUD_ONLY("Cloud API", "CLOUD"),
}

enum class CloudProvider(
  val displayName: String,
  val baseUrl: String,
  val defaultModel: String,
  val suggestedModels: List<String>,
  val pricingNote: String,
  val requiresKey: Boolean = true,
) {
  GEMINI_FIREBASE(
    displayName = "Gemini (Firebase AI)",
    baseUrl = "",
    defaultModel = GeminiAiClient.DEFAULT_MODEL,
    suggestedModels = GeminiAiClient.SUPPORTED_MODELS,
    pricingNote = "Built-in Gemini via Firebase AI Logic — no API key needed. Auto-failover to gemini-3.5-flash-lite.",
    requiresKey = false,
  ),
  OPENROUTER(
    displayName = "OpenRouter Free",
    baseUrl = "https://openrouter.ai/api/v1",
    defaultModel = "openrouter/free",
    suggestedModels = listOf(
      "openrouter/free",
      "meta-llama/llama-3.3-70b-instruct:free",
      "qwen/qwen3-coder:free",
      "google/gemma-3-27b-it:free",
    ),
    pricingNote = "Zero-cost auto-router & :free models (50 req/day free tier).",
    requiresKey = true,
  ),
  GROQ(
    displayName = "Groq Free Tier",
    baseUrl = "https://api.groq.com/openai/v1",
    defaultModel = "llama-3.3-70b-versatile",
    suggestedModels = listOf(
      "llama-3.3-70b-versatile",
      "llama-3.1-8b-instant",
      "qwen/qwen3-32b",
    ),
    pricingNote = "Ultra-fast open-weights inference with native tool calling.",
    requiresKey = true,
  ),
  HUGGINGFACE_ROUTER(
    displayName = "HF Inference Router",
    baseUrl = "https://router.huggingface.co/v1",
    defaultModel = "Qwen/Qwen3-32B",
    suggestedModels = listOf(
      "Qwen/Qwen3-32B",
      "meta-llama/Llama-3.3-70B-Instruct",
      "deepseek-ai/DeepSeek-R1:fastest",
    ),
    pricingNote = "Reuses your HF token (HF PRO includes $2/mo credits; pay-as-you-go otherwise).",
    requiresKey = true,
  ),
  CUSTOM_OPENAI(
    displayName = "Custom OpenAI-Compatible",
    baseUrl = "https://api.cerebras.ai/v1",
    defaultModel = "llama3.1-8b",
    suggestedModels = listOf("llama3.1-8b"),
    pricingNote = "Any OpenAI-compatible free API or self-hosted server (Ollama/LM Studio/vLLM).",
    requiresKey = false,
  ),
}

data class CloudMessage(
  val role: String, // "system", "user", "assistant", "tool"
  val content: String? = null,
  val toolCalls: List<CloudToolCall> = emptyList(),
  val toolCallId: String? = null,
  val toolName: String? = null,
)

data class CloudToolCall(
  val id: String,
  val name: String,
  val argumentsJson: String,
)

data class CloudTurnResult(
  val text: String,
  val toolCalls: List<CloudToolCall>,
  val modelUsed: String,
  val promptTokens: Int = 0,
  val completionTokens: Int = 0,
)

data class CloudConnectionResult(
  val ok: Boolean,
  val latencyMs: Long,
  val message: String,
  val discoveredModels: List<String> = emptyList(),
)

/**
 * Lightweight OpenAI-compatible HTTPS client for free cloud inference providers
 * (OpenRouter :free, Groq, Hugging Face Router, and custom endpoints).
 * Supports native `tools` JSON schema function calling as well as XML `<tool_call>` fallback.
 */
class CloudInferenceClient(
  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .followRedirects(true)
    .build(),
) {
  private val jsonMedia = "application/json; charset=utf-8".toMediaType()

  fun resolveBaseUrl(provider: CloudProvider, customBaseUrl: String): String {
    val raw = if (provider == CloudProvider.CUSTOM_OPENAI && customBaseUrl.isNotBlank()) {
      customBaseUrl.trim()
    } else {
      provider.baseUrl
    }
    return raw.trimEnd('/')
  }

  suspend fun chatCompletion(
    provider: CloudProvider,
    baseUrl: String,
    apiKey: String,
    modelId: String,
    messages: List<CloudMessage>,
    tools: List<ToolDefinition>,
    temperature: Double,
    topP: Double,
  ): Result<CloudTurnResult> = withContext(Dispatchers.IO) {
    runCatching {
      if (provider == CloudProvider.GEMINI_FIREBASE) {
        error("Gemini (Firebase AI) routes through Firebase.ai, not OpenAI-compatible HTTP.")
      }
      val cleanBase = resolveBaseUrl(provider, baseUrl)
      require(cleanBase.startsWith("https://")) {
        "Cloud endpoint must use https:// for secure API key transport."
      }
      val key = apiKey.trim()
      if (provider.requiresKey && key.isBlank()) {
        error("Add your free ${provider.displayName} API key in Settings first.")
      }
      val targetModel = modelId.trim().ifBlank { provider.defaultModel }

      val payload = JSONObject().apply {
        put("model", targetModel)
        put("temperature", temperature.coerceIn(0.0, 1.5))
        put("top_p", topP.coerceIn(0.1, 1.0))
        put("messages", encodeMessages(messages))
        if (tools.isNotEmpty()) {
          put("tools", encodeTools(tools))
          put("tool_choice", "auto")
        }
      }

      val reqBuilder = Request.Builder()
        .url("$cleanBase/chat/completions")
        .header("Content-Type", "application/json")
        .header("User-Agent", "LocalForge-Android/1.0")
        .post(payload.toString().toRequestBody(jsonMedia))
      if (key.isNotBlank()) {
        reqBuilder.header("Authorization", "Bearer $key")
      }
      if (provider == CloudProvider.OPENROUTER) {
        reqBuilder.header("X-Title", "LocalForge Android Harness")
      }

      httpClient.newCall(reqBuilder.build()).execute().use { response ->
        val bodyStr = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
          val detail = runCatching {
            JSONObject(bodyStr).optJSONObject("error")?.optString("message")
              ?: JSONObject(bodyStr).optString("message")
          }.getOrNull().orEmpty().ifBlank { bodyStr.take(220) }

          val hint = when (response.code) {
            401, 403 -> " Check your API key in Settings."
            402 -> " Account requires credits (try OpenRouter 'openrouter/free' or Groq Free Tier)."
            429 -> " Free tier rate limit hit — retry shortly or switch provider."
            else -> ""
          }
          error("${provider.displayName} HTTP ${response.code}: $detail$hint")
        }

        val json = JSONObject(bodyStr)
        val choice = json.getJSONArray("choices").getJSONObject(0)
        val msg = choice.getJSONObject("message")
        val content = if (msg.isNull("content")) "" else msg.optString("content", "")
        val toolCallsArr = msg.optJSONArray("tool_calls") ?: JSONArray()
        val parsedCalls = buildList {
          for (i in 0 until toolCallsArr.length()) {
            val tc = toolCallsArr.getJSONObject(i)
            val fn = tc.optJSONObject("function") ?: continue
            val name = fn.optString("name").trim()
            if (name.isBlank()) continue
            val argsStr = fn.optString("arguments", "{}").ifBlank { "{}" }
            add(
              CloudToolCall(
                id = tc.optString("id").ifBlank { "call_${System.currentTimeMillis()}_$i" },
                name = name,
                argumentsJson = argsStr,
              )
            )
          }
        }
        val usage = json.optJSONObject("usage")
        CloudTurnResult(
          text = content,
          toolCalls = parsedCalls,
          modelUsed = json.optString("model").ifBlank { targetModel },
          promptTokens = usage?.optInt("prompt_tokens", 0) ?: 0,
          completionTokens = usage?.optInt("completion_tokens", 0) ?: 0,
        )
      }
    }
  }

  suspend fun testConnectionAndListModels(
    provider: CloudProvider,
    baseUrl: String,
    apiKey: String,
  ): CloudConnectionResult = withContext(Dispatchers.IO) {
    val startMs = System.currentTimeMillis()
    if (provider == CloudProvider.GEMINI_FIREBASE) {
      return@withContext CloudConnectionResult(
        ok = false,
        latencyMs = 0L,
        message = "Gemini (Firebase AI) uses Firebase AI Logic rather than OpenAI-compatible endpoints.",
      )
    }
    val cleanBase = resolveBaseUrl(provider, baseUrl)
    if (!cleanBase.startsWith("https://")) {
      return@withContext CloudConnectionResult(
        ok = false,
        latencyMs = 0L,
        message = "Endpoint must start with https://",
      )
    }
    try {
      val reqBuilder = Request.Builder()
        .url("$cleanBase/models")
        .header("User-Agent", "LocalForge-Android/1.0")
      if (apiKey.isNotBlank()) {
        reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
      }
      httpClient.newCall(reqBuilder.build()).execute().use { resp ->
        val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          return@withContext CloudConnectionResult(
            ok = false,
            latencyMs = latency,
            message = "HTTP ${resp.code} from $cleanBase (${body.take(120)})",
          )
        }
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        val ids = buildList {
          for (i in 0 until data.length()) {
            val id = data.optJSONObject(i)?.optString("id").orEmpty()
            if (id.isNotBlank()) add(id)
          }
        }
        val prioritized = if (provider == CloudProvider.OPENROUTER) {
          (listOf("openrouter/free") + ids.filter { it.endsWith(":free") }).distinct().take(25)
        } else {
          ids.take(25)
        }
        CloudConnectionResult(
          ok = true,
          latencyMs = latency,
          message = "Connected in ${latency}ms • ${ids.size} models available.",
          discoveredModels = prioritized,
        )
      }
    } catch (e: Exception) {
      CloudConnectionResult(
        ok = false,
        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
        message = e.message ?: "Unable to reach endpoint",
      )
    }
  }

  private fun encodeMessages(messages: List<CloudMessage>): JSONArray {
    val arr = JSONArray()
    for (m in messages) {
      arr.put(
        JSONObject().apply {
          put("role", m.role)
          if (m.role == "tool") {
            put("tool_call_id", m.toolCallId ?: "call_0")
            if (!m.toolName.isNullOrBlank()) put("name", m.toolName)
            put("content", m.content.orEmpty())
          } else if (m.role == "assistant" && m.toolCalls.isNotEmpty()) {
            if (!m.content.isNullOrBlank()) put("content", m.content) else put("content", JSONObject.NULL)
            val tcArr = JSONArray()
            m.toolCalls.forEach { tc ->
              tcArr.put(
                JSONObject().apply {
                  put("id", tc.id)
                  put("type", "function")
                  put(
                    "function",
                    JSONObject()
                      .put("name", tc.name)
                      .put("arguments", tc.argumentsJson)
                  )
                }
              )
            }
            put("tool_calls", tcArr)
          } else {
            put("content", m.content.orEmpty())
          }
        }
      )
    }
    return arr
  }

  private fun encodeTools(tools: List<ToolDefinition>): JSONArray {
    val arr = JSONArray()
    for (tool in tools) {
      arr.put(
        JSONObject().apply {
          put("type", "function")
          put("function", tool.toSchemaJson())
        }
      )
    }
    return arr
  }
}
