package com.example.engine

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "GeminiAiClient"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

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

data class GeminiChatTurn(
  val role: String, // "user" or "model"
  val text: String,
)

data class GeminiTurnResult(
  val text: String,
  val modelUsed: String,
  val usedFallback: Boolean,
)

/**
 * Gemini client backed by Firebase AI Logic (`Firebase.ai`) and App Check.
 * Requires no API key and automatically fails over from `gemini-4-hydrogen`
 * (ThinkingLevel.LOW) to `gemini-3.5-flash-lite` (ThinkingLevel.MINIMAL) on
 * transient availability failures or primary timeouts.
 */
class GeminiAiClient {
  private val defaultPrimaryModel: GenerativeModel by lazy {
    createModel(
      modelName = DEFAULT_MODEL,
      level = thinkingLevelFor(DEFAULT_MODEL),
      systemPrompt = null,
      temperature = 0.25f,
      topP = 0.9f,
    )
  }

  private val defaultFallbackModel: GenerativeModel by lazy {
    createModel(
      modelName = FALLBACK_MODEL,
      level = thinkingLevelFor(FALLBACK_MODEL),
      systemPrompt = null,
      temperature = 0.25f,
      topP = 0.9f,
    )
  }

  private fun thinkingLevelFor(modelName: String): ThinkingLevel =
    when (modelName.trim()) {
      FALLBACK_MODEL -> ThinkingLevel.MINIMAL
      // gemini-4-hydrogen and gemini-3.8-flash reject MINIMAL with HTTP 400; LOW minimizes latency safely.
      else -> ThinkingLevel.LOW
    }

  private fun resolvePrimaryModel(requestedModel: String): String {
    val clean = requestedModel.trim()
    return if (clean in SUPPORTED_MODELS) clean else DEFAULT_MODEL
  }

  private fun createModel(
    modelName: String,
    level: ThinkingLevel,
    systemPrompt: String?,
    temperature: Float,
    topP: Float,
    responseMimeTypeValue: String? = null,
    responseSchemaValue: Schema? = null,
    maxOutputTokensValue: Int? = null,
  ): GenerativeModel = Firebase.ai.generativeModel(
    modelName = modelName,
    generationConfig = generationConfig {
      this.temperature = temperature.coerceIn(0f, 1.5f)
      this.topP = topP.coerceIn(0.1f, 1f)
      if (maxOutputTokensValue != null) {
        this.maxOutputTokens = maxOutputTokensValue
      }
      if (responseMimeTypeValue != null) {
        this.responseMimeType = responseMimeTypeValue
      }
      if (responseSchemaValue != null) {
        this.responseSchema = responseSchemaValue
      }
      thinkingConfig = thinkingConfig {
        thinkingLevel = level
      }
    },
    systemInstruction = systemPrompt?.takeIf { it.isNotBlank() }?.let { prompt ->
      content { text(prompt) }
    },
  )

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
    primaryName: String,
    primary: GenerativeModel,
    fallback: GenerativeModel?,
    onAttemptStart: (modelName: String, isFallback: Boolean) -> Unit = { _, _ -> },
    block: suspend (GenerativeModel, String, Boolean) -> T,
  ): T {
    try {
      onAttemptStart(primaryName, false)
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary, primaryName, false) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      if (fallback == null) throw e
      Log.w(TAG, "Primary model $primaryName timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to $FALLBACK_MODEL", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (fallback == null || !isTransientAiFailure(e)) {
        throw e
      }
      Log.w(TAG, "Primary model $primaryName hit transient error; falling back to $FALLBACK_MODEL", e)
    }
    onAttemptStart(FALLBACK_MODEL, true)
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, FALLBACK_MODEL, true) }
  }

  suspend fun generateChatTurnStream(
    requestedModel: String,
    systemPrompt: String,
    history: List<GeminiChatTurn>,
    userMessage: String,
    temperature: Double,
    topP: Double,
    attachedImages: List<Bitmap> = emptyList(),
    onAttemptStart: (modelName: String, isFallback: Boolean) -> Unit = { _, _ -> },
    onChunk: (String) -> Unit,
  ): GeminiTurnResult {
    val primaryName = resolvePrimaryModel(requestedModel)
    val tempF = temperature.toFloat()
    val topPF = topP.toFloat()

    val primaryModel = createModel(
      modelName = primaryName,
      level = thinkingLevelFor(primaryName),
      systemPrompt = systemPrompt,
      temperature = tempF,
      topP = topPF,
    )
    val fallbackModel = if (primaryName == FALLBACK_MODEL) {
      null
    } else {
      createModel(
        modelName = FALLBACK_MODEL,
        level = thinkingLevelFor(FALLBACK_MODEL),
        systemPrompt = systemPrompt,
        temperature = tempF,
        topP = topPF,
      )
    }

    val sdkHistory: List<Content> = buildList {
      var lastRole: String? = null
      for (turn in history) {
        val cleanText = turn.text.trim()
        if (cleanText.isBlank()) continue
        val role = if (turn.role == "model" || turn.role == "assistant") "model" else "user"
        if (isEmpty() && role != "user") continue
        if (role == lastRole) continue
        add(content(role) { text(cleanText) })
        lastRole = role
      }
      // Ensure the final entry in history is not "user" before sending the next user turn
      if (lastRole == "user" && isNotEmpty()) {
        removeAt(lastIndex)
      }
    }

    return runWithFallback(
      primaryName = primaryName,
      primary = primaryModel,
      fallback = fallbackModel,
      onAttemptStart = onAttemptStart,
    ) { model, activeModelName, usedFallback ->
      val chat = model.startChat(history = sdkHistory)
      val accumulated = StringBuilder()
      val stream = if (attachedImages.isNotEmpty()) {
        val userContent = content("user") {
          attachedImages.forEach { bitmap -> image(bitmap) }
          text(userMessage)
        }
        chat.sendMessageStream(userContent)
      } else {
        chat.sendMessageStream(userMessage)
      }
      stream.collect { chunk ->
        val delta = chunk.text
        if (!delta.isNullOrEmpty()) {
          accumulated.append(delta)
          onChunk(delta)
        }
      }
      val reply = accumulated.toString()
      if (reply.isBlank()) {
        error("Gemini ($activeModelName) returned an empty response.")
      }
      GeminiTurnResult(
        text = reply,
        modelUsed = activeModelName,
        usedFallback = usedFallback,
      )
    }
  }

  /**
   * Generates a structured autonomous execution plan via Firebase AI Logic JSON mode.
   * Uses `maxOutputTokens = 4096` and `generateContentStream()` on both primary and fallback models.
   */
  suspend fun generateExecutionPlan(
    requestedModel: String,
    goal: String,
    enabledTools: List<ToolDefinition>,
    memoryContext: String = "",
    attachedImages: List<Bitmap> = emptyList(),
    onAttemptStart: (modelName: String, isFallback: Boolean) -> Unit = { _, _ -> },
  ): Result<AgentPlan> {
    val primaryName = resolvePrimaryModel(requestedModel)
    val planSchema = Schema.obj(
      mapOf(
        "goal" to Schema.string("Short normalized goal statement"),
        "summary" to Schema.string("One-sentence strategy summary"),
        "steps" to Schema.array(
          Schema.obj(
            mapOf(
              "title" to Schema.string("Concise actionable step title"),
              "toolHint" to Schema.string("Exact tool name from the available list, or 'none' if pure reasoning"),
            ),
          ),
          description = "Ordered list of 2 to 6 execution steps",
        ),
      ),
    )

    val toolList = if (enabledTools.isEmpty()) {
      "none"
    } else {
      enabledTools.joinToString("\n") { "- ${it.name}: ${it.description}" }
    }

    val systemInstruction = buildString {
      appendLine("You are an autonomous agent planner. Break down the user's goal into 2 to 6 concrete, ordered steps.")
      appendLine("Only set toolHint to an exact tool name from the available tools list, or 'none' for analysis/writing steps.")
      appendLine("Available tools:")
      appendLine(toolList)
      if (memoryContext.isNotBlank()) {
        appendLine()
        appendLine("Relevant saved memory:")
        appendLine(memoryContext.trim())
      }
    }.trim()

    val primaryModel = createModel(
      modelName = primaryName,
      level = thinkingLevelFor(primaryName),
      systemPrompt = systemInstruction,
      temperature = 0.2f,
      topP = 0.9f,
      responseMimeTypeValue = "application/json",
      responseSchemaValue = planSchema,
      maxOutputTokensValue = 4096,
    )
    val fallbackModel = if (primaryName == FALLBACK_MODEL) {
      null
    } else {
      createModel(
        modelName = FALLBACK_MODEL,
        level = thinkingLevelFor(FALLBACK_MODEL),
        systemPrompt = systemInstruction,
        temperature = 0.2f,
        topP = 0.9f,
        responseMimeTypeValue = "application/json",
        responseSchemaValue = planSchema,
        maxOutputTokensValue = 4096,
      )
    }

    return try {
      val jsonText = runWithFallback(
        primaryName = primaryName,
        primary = primaryModel,
        fallback = fallbackModel,
        onAttemptStart = onAttemptStart,
      ) { model, activeModelName, _ ->
        val promptContent = content("user") {
          attachedImages.forEach { bitmap -> image(bitmap) }
          text("Create an execution plan for: $goal")
        }
        val buffer = StringBuilder()
        model.generateContentStream(promptContent).collect { chunk ->
          val delta = chunk.text
          if (!delta.isNullOrEmpty()) buffer.append(delta)
        }
        val raw = buffer.toString().trim()
        if (raw.isBlank()) {
          error("Planner ($activeModelName) returned an empty plan.")
        }
        raw
      }

      val obj = JSONObject(jsonText)
      val stepsArr = obj.optJSONArray("steps")
      val steps = buildList {
        if (stepsArr != null) {
          for (i in 0 until stepsArr.length()) {
            val s = stepsArr.optJSONObject(i) ?: continue
            val title = s.optString("title").trim()
            if (title.isBlank()) continue
            val hint = s.optString("toolHint").trim()
            add(
              AgentPlanStep(
                index = i + 1,
                title = title,
                toolHint = if (hint.equals("none", ignoreCase = true)) "" else hint,
                status = PlanStepStatus.PENDING,
              )
            )
          }
        }
      }
      if (steps.isEmpty()) {
        Result.failure(IllegalStateException("Planner did not return any actionable steps."))
      } else {
        Result.success(
          AgentPlan(
            goal = obj.optString("goal").trim().ifBlank { goal.take(80) },
            summary = obj.optString("summary").trim(),
            steps = steps.take(6),
          )
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Structured planning failed", e)
      Result.failure(e)
    }
  }

  suspend fun testConnection(requestedModel: String = DEFAULT_MODEL): CloudConnectionResult {
    val startMs = System.currentTimeMillis()
    val primaryName = resolvePrimaryModel(requestedModel)
    val useDefaults = primaryName == DEFAULT_MODEL
    val primary = if (useDefaults) {
      defaultPrimaryModel
    } else {
      createModel(
        modelName = primaryName,
        level = thinkingLevelFor(primaryName),
        systemPrompt = null,
        temperature = 0.0f,
        topP = 0.9f,
      )
    }
    val fallback = if (primaryName == FALLBACK_MODEL) {
      null
    } else if (useDefaults) {
      defaultFallbackModel
    } else {
      createModel(
        modelName = FALLBACK_MODEL,
        level = thinkingLevelFor(FALLBACK_MODEL),
        systemPrompt = null,
        temperature = 0.0f,
        topP = 0.9f,
      )
    }

    return try {
      val result = runWithFallback(
        primaryName = primaryName,
        primary = primary,
        fallback = fallback,
      ) { model, activeModelName, usedFallback ->
        val buffer = StringBuilder()
        model.generateContentStream("Reply with exactly: OK").collect { chunk ->
          val delta = chunk.text
          if (!delta.isNullOrEmpty()) buffer.append(delta)
        }
        GeminiTurnResult(
          text = buffer.toString().trim(),
          modelUsed = activeModelName,
          usedFallback = usedFallback,
        )
      }
      val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
      val fallbackNote = if (result.usedFallback) " (via fallback)" else ""
      CloudConnectionResult(
        ok = true,
        latencyMs = latency,
        message = "Connected to ${result.modelUsed}$fallbackNote in ${latency}ms • Response: ${result.text.take(40)}",
        discoveredModels = SUPPORTED_MODELS,
      )
    } catch (e: TimeoutCancellationException) {
      Log.e(TAG, "Gemini connection test timed out", e)
      CloudConnectionResult(
        ok = false,
        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
        message = "Gemini request timed out. Please try again.",
        discoveredModels = SUPPORTED_MODELS,
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Gemini connection test failed", e)
      CloudConnectionResult(
        ok = false,
        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
        message = e.localizedMessage ?: "Gemini connection failed.",
        discoveredModels = SUPPORTED_MODELS,
      )
    }
  }

  companion object {
    const val DEFAULT_MODEL = "gemini-4-hydrogen"
    const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
    const val ALT_MODEL = "gemini-3.8-flash"

    val SUPPORTED_MODELS: List<String> = listOf(
      DEFAULT_MODEL,
      ALT_MODEL,
      FALLBACK_MODEL,
    )
  }
}
