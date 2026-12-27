package com.example.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.LocalForgeApplication
import com.example.data.local.AgentSessionEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.DownloadedModelEntity
import com.example.data.local.HarnessSettings
import com.example.data.local.ToolToggleEntity
import com.example.engine.AgentPlan
import com.example.engine.CloudMessage
import com.example.engine.CloudProvider
import com.example.engine.ExecutionMode
import com.example.engine.GeminiChatTurn
import com.example.engine.PlanStepStatus
import com.example.engine.RuntimePhase
import com.example.engine.RuntimeStatus
import com.example.engine.ToolCallParser
import com.example.engine.ToolDefinition
import com.example.engine.ToolJsonCodec
import com.example.engine.ToolTraceStep
import com.example.ui.components.AgentAttachedImage
import com.example.ui.components.decodeSampledBitmap
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AgentLiveState(
  val isRunning: Boolean = false,
  val streamingText: String = "",
  val activeTraces: List<ToolTraceStep> = emptyList(),
  val statusHint: String = "",
  val activeSourceLabel: String = "",
  val errorMessage: String? = null,
  val activePlan: AgentPlan? = null,
  val planError: String? = null,
  val isPlanning: Boolean = false,
)

class AgentViewModel(app: Application) : AndroidViewModel(app) {
  private val container = (app as LocalForgeApplication).container
  private val chatDao = container.database.agentChatDao()
  private val noteDao = container.database.localNoteDao()
  private val modelDao = container.database.downloadedModelDao()
  private val toolRegistryDao = container.database.toolRegistryDao()
  private val toolExecutor = container.toolExecutor
  private val engineManager = container.engineManager
  private val cloudClient = container.cloudClient
  private val geminiClient = container.geminiClient
  private val cloudSync = container.cloudSync
  private val preferences = container.preferences

  private val _currentSessionId = MutableStateFlow<String?>(null)
  val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()

  val sessions: StateFlow<List<AgentSessionEntity>> = chatDao.observeSessions()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val downloadedModels: StateFlow<List<DownloadedModelEntity>> = modelDao.observeAll()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val tools: StateFlow<List<ToolDefinition>> = toolExecutor.observeAllTools()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val settings: StateFlow<HarnessSettings> = preferences.settingsFlow
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HarnessSettings())

  val runtimeStatus: StateFlow<RuntimeStatus> = engineManager.status

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val messages: StateFlow<List<ChatMessageEntity>> = _currentSessionId
    .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else chatDao.observeMessages(id) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  private val _liveState = MutableStateFlow(AgentLiveState())
  val liveState: StateFlow<AgentLiveState> = _liveState.asStateFlow()

  private val _pendingImages = MutableStateFlow<List<AgentAttachedImage>>(emptyList())
  val pendingImages: StateFlow<List<AgentAttachedImage>> = _pendingImages.asStateFlow()

  private val _planningEnabled = MutableStateFlow(false)
  val planningEnabled: StateFlow<Boolean> = _planningEnabled.asStateFlow()

  private val _autoMemoryEnabled = MutableStateFlow(true)
  val autoMemoryEnabled: StateFlow<Boolean> = _autoMemoryEnabled.asStateFlow()

  private var runJob: Job? = null

  init {
    viewModelScope.launch {
      container.downloadManager.reconcileLocalFiles()
      val existing = sessions.value.firstOrNull()
      if (existing != null) {
        _currentSessionId.value = existing.id
      }
    }
  }

  fun setExecutionMode(mode: ExecutionMode) {
    viewModelScope.launch {
      preferences.updateExecutionMode(mode)
    }
  }

  fun selectSession(sessionId: String) {
    if (_liveState.value.isRunning) return
    _currentSessionId.value = sessionId
    viewModelScope.launch {
      val s = settings.value
      val enabledTools = toolExecutor.getEnabledTools()
      val systemPrompt = ToolCallParser.buildSystemPrompt(s.systemPrompt, enabledTools)
      engineManager.resetConversation(systemPrompt, s)
    }
  }

  fun startNewSession() {
    if (_liveState.value.isRunning) stopGeneration()
    viewModelScope.launch {
      val id = UUID.randomUUID().toString()
      val session = AgentSessionEntity(
        id = id,
        title = "New Agent Run",
        modelId = runtimeStatus.value.modelId,
      )
      chatDao.upsertSession(session)
      cloudSync.pushSession(session)
      _currentSessionId.value = id
      _liveState.value = AgentLiveState()
      val s = settings.value
      val enabledTools = toolExecutor.getEnabledTools()
      engineManager.resetConversation(ToolCallParser.buildSystemPrompt(s.systemPrompt, enabledTools), s)
    }
  }

  fun deleteSession(sessionId: String) {
    viewModelScope.launch {
      chatDao.deleteSession(sessionId)
      cloudSync.deleteSession(sessionId)
      if (_currentSessionId.value == sessionId) {
        _currentSessionId.value = null
      }
    }
  }

  fun toggleTool(tool: ToolDefinition) {
    viewModelScope.launch {
      if (tool.isBuiltIn) {
        toolRegistryDao.setToolToggle(ToolToggleEntity(tool.name, !tool.isEnabled))
      } else {
        val current = toolRegistryDao.getCustomTools().find { it.name == tool.name } ?: return@launch
        val updated = current.copy(isEnabled = !current.isEnabled)
        toolRegistryDao.updateCustomTool(updated)
        cloudSync.pushCustomTool(updated)
      }
    }
  }

  fun loadModel(model: DownloadedModelEntity, backend: String) {
    viewModelScope.launch {
      val s = preferences.getCurrent()
      val enabledTools = toolExecutor.getEnabledTools()
      val systemPrompt = ToolCallParser.buildSystemPrompt(s.systemPrompt, enabledTools)
      val result = engineManager.loadModel(model, backend, systemPrompt, s)
      result.onSuccess { resolvedBackend ->
        modelDao.markLoaded(model.id, resolvedBackend)
        preferences.updateActiveModelId(model.id)
      }
    }
  }

  fun unloadModel() {
    viewModelScope.launch {
      engineManager.unloadModel()
    }
  }

  fun dismissError() {
    _liveState.update { it.copy(errorMessage = null) }
  }

  fun dismissFallbackNotice() {
    engineManager.clearFallbackNotice()
  }

  fun stopGeneration() {
    engineManager.cancelActiveGeneration()
    runJob?.cancel()
    runJob = null
    _liveState.update {
      it.copy(
        isRunning = false,
        statusHint = "Cancelled",
      )
    }
  }

  fun togglePlanningMode() {
    _planningEnabled.update { !it }
  }

  fun toggleAutoMemory() {
    _autoMemoryEnabled.update { !it }
  }

  fun addAttachedImage(uri: Uri) {
    if (_pendingImages.value.size >= 4) {
      _liveState.update { it.copy(errorMessage = "Attach up to 4 images per turn.") }
      return
    }
    viewModelScope.launch {
      val bitmap = withContext(Dispatchers.IO) {
        decodeSampledBitmap(getApplication(), uri, maxDimension = 1280)
      }
      if (bitmap == null) {
        _liveState.update { it.copy(errorMessage = "Could not load selected image.") }
        return@launch
      }
      _pendingImages.update { current ->
        current + AgentAttachedImage(
          id = UUID.randomUUID().toString(),
          uri = uri,
          bitmap = bitmap,
        )
      }
    }
  }

  fun removeAttachedImage(id: String) {
    _pendingImages.update { list -> list.filterNot { it.id == id } }
  }

  fun clearAttachedImages() {
    _pendingImages.value = emptyList()
  }

  fun buildSessionTranscript(): String {
    val current = messages.value
    if (current.isEmpty()) return ""
    return buildString {
      appendLine("LocalForge Agent Transcript")
      appendLine("---------------------------")
      current.forEach { msg ->
        val speaker = if (msg.role == "user") "You" else "Agent (${msg.backend ?: "LocalForge"})"
        appendLine()
        appendLine("$speaker:")
        appendLine(msg.content)
      }
    }.trim()
  }

  fun regenerateLastResponse() {
    if (_liveState.value.isRunning) return
    val lastUser = messages.value.lastOrNull { it.role == "user" } ?: return
    val cleanedPrompt = lastUser.content
      .replace(Regex("""\n\[Attached \d+ images?]$"""), "")
      .trim()
    if (cleanedPrompt.isNotBlank()) {
      sendPrompt(cleanedPrompt)
    }
  }

  fun sendPrompt(rawPrompt: String) {
    val imagesSnapshot = _pendingImages.value
    val prompt = rawPrompt.trim().ifBlank {
      if (imagesSnapshot.isNotEmpty()) "Analyze the attached image(s) carefully and describe key insights." else ""
    }
    if (prompt.isBlank() || _liveState.value.isRunning) return
    _pendingImages.value = emptyList()

    runJob = viewModelScope.launch {
      val currentSettings = preferences.getCurrent()
      val status = runtimeStatus.value
      val localReady = status.phase == RuntimePhase.READY
      val cloudReady = currentSettings.isCloudConfigured()
      val hasImages = imagesSnapshot.isNotEmpty()
      val attachedBitmaps = imagesSnapshot.map { it.bitmap }

      val useCloudInitially = when (currentSettings.executionMode) {
        ExecutionMode.LOCAL_ONLY -> {
          if (hasImages) {
            _liveState.update {
              it.copy(errorMessage = "Image analysis requires Gemini (Firebase AI). Switch to Hybrid or Cloud mode.")
            }
            _pendingImages.value = imagesSnapshot
            return@launch
          }
          if (!localReady) {
            _liveState.update {
              it.copy(errorMessage = "Local Only mode: load a .litertlm model in Models, or switch to Hybrid/Cloud.")
            }
            return@launch
          }
          false
        }
        ExecutionMode.CLOUD_ONLY -> {
          if (!cloudReady) {
            _liveState.update {
              it.copy(errorMessage = "Configure a free ${currentSettings.cloudProvider.displayName} API key in Settings first.")
            }
            _pendingImages.value = imagesSnapshot
            return@launch
          }
          if (hasImages && currentSettings.cloudProvider != CloudProvider.GEMINI_FIREBASE) {
            _liveState.update {
              it.copy(errorMessage = "Vision input uses Gemini (Firebase AI). Select Gemini in Settings to analyze images.")
            }
            _pendingImages.value = imagesSnapshot
            return@launch
          }
          true
        }
        ExecutionMode.HYBRID -> {
          when {
            hasImages && currentSettings.cloudProvider == CloudProvider.GEMINI_FIREBASE && cloudReady -> true
            hasImages -> {
              _liveState.update {
                it.copy(errorMessage = "Select Gemini (Firebase AI) in Settings to analyze attached images.")
              }
              _pendingImages.value = imagesSnapshot
              return@launch
            }
            localReady -> false
            cloudReady -> true
            else -> {
              _liveState.update {
                it.copy(errorMessage = "Hybrid mode needs either a loaded local .litertlm model or a free Cloud API key in Settings.")
              }
              return@launch
            }
          }
        }
      }

      val sessionId = ensureActiveSession(prompt, if (useCloudInitially) currentSettings.cloudModelId else status.modelId)
      val enabledTools = toolExecutor.getEnabledTools()
      val historyBefore = chatDao.getMessages(sessionId)
      val memoryContext = if (_autoMemoryEnabled.value) buildMemoryContext(prompt) else ""

      val persistedContent = if (hasImages) {
        "$prompt\n[Attached ${imagesSnapshot.size} image${if (imagesSnapshot.size > 1) "s" else ""}]"
      } else {
        prompt
      }

      val userMessage = ChatMessageEntity(
        id = UUID.randomUUID().toString(),
        sessionId = sessionId,
        role = "user",
        content = persistedContent,
        modelName = if (useCloudInitially) currentSettings.cloudModelId else status.modelName,
        backend = if (useCloudInitially) {
          if (currentSettings.cloudProvider == CloudProvider.GEMINI_FIREBASE) "GEMINI" else "CLOUD • ${currentSettings.cloudProvider.displayName}"
        } else {
          "LOCAL ${status.backend}"
        },
      )
      chatDao.upsertMessage(userMessage)
      chatDao.touchSession(sessionId)
      cloudSync.pushMessage(userMessage)

      if (useCloudInitially) {
        runCloudAgentLoop(
          sessionId = sessionId,
          prompt = prompt,
          history = historyBefore,
          settings = currentSettings,
          enabledTools = enabledTools,
          isFallback = false,
          memoryContext = memoryContext,
          attachedImages = attachedBitmaps,
        )
      } else {
        runLocalAgentLoop(
          sessionId = sessionId,
          prompt = prompt,
          history = historyBefore,
          status = status,
          settings = currentSettings,
          enabledTools = enabledTools,
          memoryContext = memoryContext,
        )
      }
    }
  }

  private suspend fun buildMemoryContext(prompt: String): String = withContext(Dispatchers.IO) {
    runCatching {
      val keywords = Regex("""[a-zA-Z0-9]{4,}""")
        .findAll(prompt.lowercase())
        .map { it.value }
        .filter { it !in setOf("this", "that", "with", "from", "what", "when", "where", "your", "have", "make", "tell", "about", "please", "could", "would") }
        .distinct()
        .take(3)
        .toList()

      val matched = linkedMapOf<Long, com.example.data.local.LocalNoteEntity>()
      for (kw in keywords) {
        noteDao.search(kw).take(3).forEach { matched[it.id] = it }
      }
      if (matched.isEmpty()) {
        noteDao.getAll().filter { it.tags.contains("memory", ignoreCase = true) }.take(3)
          .forEach { matched[it.id] = it }
      }
      matched.values.take(5).joinToString("\n") { n ->
        "- [${n.title}] (${n.tags.ifBlank { "note" }}): ${n.content.replace('\n', ' ').take(220)}"
      }
    }.getOrDefault("")
  }

  private suspend fun runLocalAgentLoop(
    sessionId: String,
    prompt: String,
    history: List<ChatMessageEntity>,
    status: RuntimeStatus,
    settings: HarnessSettings,
    enabledTools: List<ToolDefinition>,
    memoryContext: String = "",
  ) {
    val allowedNames = enabledTools.map { it.name }.toSet()
    val systemPrompt = ToolCallParser.buildSystemPrompt(
      basePrompt = settings.systemPrompt,
      enabledTools = enabledTools,
      memoryContext = memoryContext,
    )
    val traces = mutableListOf<ToolTraceStep>()
    var nextInput = prompt
    val startedAt = System.currentTimeMillis()
    var totalCharsGenerated = 0
    var finalAnswer = ""

    _liveState.value = AgentLiveState(
      isRunning = true,
      activeSourceLabel = "LOCAL ${status.backend}",
      statusHint = "Thinking locally on ${status.backend}...",
    )

    try {
      for (step in 1..settings.maxToolSteps) {
        _liveState.update {
          it.copy(
            streamingText = "",
            statusHint = if (step == 1) "Generating locally (${status.backend})..." else "Step $step/${settings.maxToolSteps} • Reasoning with tool output...",
          )
        }
        val rawOutput = engineManager.generateTurn(
          prompt = nextInput,
          systemPrompt = systemPrompt,
          settings = settings,
          onChunk = { chunk ->
            _liveState.update { state -> state.copy(streamingText = state.streamingText + chunk) }
          },
        )
        totalCharsGenerated += rawOutput.length

        val toolCalls = ToolCallParser.parseAllToolCalls(rawOutput, allowedNames)
        if (toolCalls.isEmpty()) {
          finalAnswer = ToolCallParser.stripThinkingAndToolTags(rawOutput).ifBlank { rawOutput.trim() }
          break
        }

        val resultBlocks = StringBuilder()
        var anyError = false
        for (tc in toolCalls) {
          val (out, ok) = executeAndTrackTool(
            traces = traces,
            sessionId = sessionId,
            toolName = tc.name,
            argsJson = tc.argumentsJson,
          )
          if (!ok) anyError = true
          resultBlocks.appendLine("<tool_result name=\"${tc.name}\">$out</tool_result>")
        }

        if (step == settings.maxToolSteps) {
          val cleaned = ToolCallParser.stripThinkingAndToolTags(rawOutput)
          finalAnswer = if (cleaned.isNotBlank()) {
            "$cleaned\n\n(Reached max tool steps: ${settings.maxToolSteps})"
          } else {
            "Executed ${traces.size} tool call(s) and reached step limit (${settings.maxToolSteps})."
          }
        } else {
          val retryNote = if (anyError) " One or more tool calls returned an error—inspect required_parameters and retry or explain." else ""
          nextInput = "${resultBlocks.toString().trim()}\nNow use these tool results to invoke additional tools if needed or give a clear final answer.$retryNote"
        }
      }

      val durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
      val tokPerSec = ((totalCharsGenerated / 4.0).coerceAtLeast(1.0)) / (durationMs / 1000.0)
      saveMessageAndSync(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "assistant",
          content = finalAnswer.ifBlank { "Done." },
          traceJson = ToolJsonCodec.encodeTraces(traces),
          tokensPerSec = tokPerSec,
          durationMs = durationMs,
          modelName = status.modelName,
          backend = "LOCAL ${status.backend}",
        )
      )
      chatDao.touchSession(sessionId)
      _liveState.value = AgentLiveState()
    } catch (_: CancellationException) {
      saveStoppedMessage(sessionId, traces, startedAt, status.modelName, "LOCAL ${status.backend}")
    } catch (e: Exception) {
      val canFallback = settings.executionMode == ExecutionMode.HYBRID &&
        settings.fallbackToCloudOnError &&
        settings.isCloudConfigured()
      if (canFallback) {
        _liveState.update {
          it.copy(
            statusHint = "Local error — failing over to ${settings.cloudProvider.displayName}...",
            activeSourceLabel = "HYBRID → CLOUD",
          )
        }
        runCloudAgentLoop(
          sessionId = sessionId,
          prompt = prompt,
          history = history,
          settings = settings,
          enabledTools = enabledTools,
          isFallback = true,
          memoryContext = memoryContext,
        )
      } else {
        saveMessageAndSync(
          ChatMessageEntity(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            role = "assistant",
            content = e.message ?: "Local inference failed.",
            traceJson = ToolJsonCodec.encodeTraces(traces),
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
            modelName = status.modelName,
            backend = "LOCAL ${status.backend}",
            isError = true,
          )
        )
        _liveState.value = AgentLiveState(errorMessage = e.message)
      }
    } finally {
      runJob = null
    }
  }

  private suspend fun runCloudAgentLoop(
    sessionId: String,
    prompt: String,
    history: List<ChatMessageEntity>,
    settings: HarnessSettings,
    enabledTools: List<ToolDefinition>,
    isFallback: Boolean,
    memoryContext: String = "",
    attachedImages: List<Bitmap> = emptyList(),
  ) {
    val provider = settings.cloudProvider
    if (provider == CloudProvider.GEMINI_FIREBASE) {
      runGeminiAgentLoop(
        sessionId = sessionId,
        prompt = prompt,
        history = history,
        settings = settings,
        enabledTools = enabledTools,
        isFallback = isFallback,
        memoryContext = memoryContext,
        attachedImages = attachedImages,
      )
      return
    }
    val apiKey = settings.activeCloudApiKey()
    val allowedNames = enabledTools.map { it.name }.toSet()
    val systemPrompt = ToolCallParser.buildSystemPrompt(
      basePrompt = settings.systemPrompt,
      enabledTools = enabledTools,
      memoryContext = memoryContext,
    )
    val traces = mutableListOf<ToolTraceStep>()
    val startedAt = System.currentTimeMillis()
    var totalCompletionTokens = 0
    var usedModelName = settings.cloudModelId.ifBlank { provider.defaultModel }
    var finalAnswer = ""
    val badgeLabel = if (isFallback) "HYBRID CLOUD • ${provider.displayName}" else "CLOUD • ${provider.displayName}"

    val cloudMessages = mutableListOf<CloudMessage>().apply {
      add(CloudMessage(role = "system", content = systemPrompt))
      history.takeLast(12).forEach { msg ->
        if (!msg.isError && (msg.role == "user" || msg.role == "assistant")) {
          add(CloudMessage(role = msg.role, content = msg.content))
        }
      }
      add(CloudMessage(role = "user", content = prompt))
    }

    _liveState.value = AgentLiveState(
      isRunning = true,
      activeSourceLabel = badgeLabel,
      statusHint = "Calling ${provider.displayName} (${usedModelName})...",
    )

    try {
      for (step in 1..settings.maxToolSteps) {
        _liveState.update {
          it.copy(
            statusHint = if (step == 1) {
              "${if (isFallback) "Fallback → " else ""}${provider.displayName} • $usedModelName"
            } else {
              "Step $step/${settings.maxToolSteps} • Sending local tool results to cloud..."
            },
          )
        }
        val turn = cloudClient.chatCompletion(
          provider = provider,
          baseUrl = settings.customCloudBaseUrl,
          apiKey = apiKey,
          modelId = settings.cloudModelId,
          messages = cloudMessages,
          tools = enabledTools,
          temperature = settings.temperature,
          topP = settings.topP,
        ).getOrThrow()

        usedModelName = turn.modelUsed
        totalCompletionTokens += turn.completionTokens.coerceAtLeast(turn.text.length / 4)

        if (turn.toolCalls.isNotEmpty()) {
          cloudMessages.add(
            CloudMessage(
              role = "assistant",
              content = turn.text.takeIf { it.isNotBlank() },
              toolCalls = turn.toolCalls,
            )
          )
          for (tc in turn.toolCalls) {
            val (out, _) = executeAndTrackTool(traces, sessionId, tc.name, tc.argumentsJson)
            cloudMessages.add(
              CloudMessage(
                role = "tool",
                toolCallId = tc.id,
                toolName = tc.name,
                content = out,
              )
            )
          }
          if (step == settings.maxToolSteps) {
            finalAnswer = turn.text.ifBlank {
              "Executed ${traces.size} tool call(s) and reached step limit (${settings.maxToolSteps})."
            }
          }
          continue
        }

        // XML <tool_call> fallback (supports multiple batched calls per turn)
        val xmlCalls = ToolCallParser.parseAllToolCalls(turn.text, allowedNames)
        if (xmlCalls.isNotEmpty() && step < settings.maxToolSteps) {
          cloudMessages.add(CloudMessage(role = "assistant", content = turn.text))
          val resultBlocks = StringBuilder()
          var anyError = false
          for (tc in xmlCalls) {
            val (out, ok) = executeAndTrackTool(traces, sessionId, tc.name, tc.argumentsJson)
            if (!ok) anyError = true
            resultBlocks.appendLine("<tool_result name=\"${tc.name}\">$out</tool_result>")
          }
          val retryNote = if (anyError) " Some tool calls failed—check required_parameters and retry or explain." else ""
          cloudMessages.add(
            CloudMessage(
              role = "user",
              content = "${resultBlocks.toString().trim()}\nNow continue reasoning or provide the final concise answer.$retryNote",
            )
          )
          continue
        }

        finalAnswer = ToolCallParser.stripThinkingAndToolTags(turn.text).ifBlank { turn.text.trim() }
        break
      }

      val durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
      val tokPerSec = totalCompletionTokens.coerceAtLeast(1) / (durationMs / 1000.0)
      saveMessageAndSync(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "assistant",
          content = finalAnswer.ifBlank { "Done." },
          traceJson = ToolJsonCodec.encodeTraces(traces),
          tokensPerSec = tokPerSec,
          durationMs = durationMs,
          modelName = usedModelName,
          backend = badgeLabel,
        )
      )
      chatDao.touchSession(sessionId)
      _liveState.value = AgentLiveState()
    } catch (_: CancellationException) {
      saveStoppedMessage(sessionId, traces, startedAt, usedModelName, badgeLabel)
    } catch (e: Exception) {
      saveMessageAndSync(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "assistant",
          content = e.message ?: "Cloud API request failed.",
          traceJson = ToolJsonCodec.encodeTraces(traces),
          durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
          modelName = usedModelName,
          backend = badgeLabel,
          isError = true,
        )
      )
      _liveState.value = AgentLiveState(errorMessage = e.message)
    } finally {
      runJob = null
    }
  }

  private suspend fun runGeminiAgentLoop(
    sessionId: String,
    prompt: String,
    history: List<ChatMessageEntity>,
    settings: HarnessSettings,
    enabledTools: List<ToolDefinition>,
    isFallback: Boolean,
    memoryContext: String = "",
    attachedImages: List<Bitmap> = emptyList(),
  ) {
    val allowedNames = enabledTools.map { it.name }.toSet()
    val traces = mutableListOf<ToolTraceStep>()
    val startedAt = System.currentTimeMillis()
    var totalCharsGenerated = 0
    var usedModelName = settings.cloudModelId.ifBlank { CloudProvider.GEMINI_FIREBASE.defaultModel }
    var usedAnyFallbackModel = false
    var finalAnswer = ""
    val baseBadge = if (isFallback) "HYBRID • Gemini (Firebase AI)" else "GEMINI • Firebase AI"

    val geminiHistory = mutableListOf<GeminiChatTurn>().apply {
      history.takeLast(12).forEach { msg ->
        if (!msg.isError && (msg.role == "user" || msg.role == "assistant")) {
          add(GeminiChatTurn(role = if (msg.role == "assistant") "model" else "user", text = msg.content))
        }
      }
    }
    var nextUserInput = prompt
    var activePlan: AgentPlan? = null

    _liveState.value = AgentLiveState(
      isRunning = true,
      activeSourceLabel = baseBadge,
      statusHint = if (_planningEnabled.value) "Planning execution steps..." else "Connecting to Gemini ($usedModelName)...",
      isPlanning = _planningEnabled.value,
    )

    try {
      if (_planningEnabled.value) {
        val planResult = geminiClient.generateExecutionPlan(
          requestedModel = settings.cloudModelId,
          goal = prompt,
          enabledTools = enabledTools,
          memoryContext = memoryContext,
          attachedImages = attachedImages,
          onAttemptStart = { modelName, isModelFallback ->
            usedModelName = modelName
            if (isModelFallback) usedAnyFallbackModel = true
            _liveState.update { state ->
              state.copy(
                statusHint = if (isModelFallback) "Planning on fallback $modelName..." else "Planning with Gemini ($modelName)...",
              )
            }
          },
        )
        planResult.onSuccess { plan ->
          activePlan = plan
          _liveState.update { it.copy(activePlan = plan, isPlanning = false, planError = null) }
        }.onFailure { err ->
          _liveState.update {
            it.copy(
              isPlanning = false,
              planError = err.localizedMessage ?: "Planner unavailable",
            )
          }
        }
      }

      val planContext = activePlan?.let { p ->
        buildString {
          appendLine("Goal: ${p.goal}")
          p.steps.forEach { s ->
            val hint = if (s.toolHint.isNotBlank()) " [tool: ${s.toolHint}]" else ""
            appendLine("${s.index}. ${s.title}$hint")
          }
        }.trim()
      }.orEmpty()

      val systemPrompt = ToolCallParser.buildSystemPrompt(
        basePrompt = settings.systemPrompt,
        enabledTools = enabledTools,
        memoryContext = memoryContext,
        planContext = planContext,
      )

      for (step in 1..settings.maxToolSteps) {
        _liveState.update {
          it.copy(
            streamingText = "",
            statusHint = if (step == 1) {
              "${if (isFallback) "Fallback → " else ""}Gemini • $usedModelName"
            } else {
              "Step $step/${settings.maxToolSteps} • Reasoning with tool output..."
            },
          )
        }

        val turn = geminiClient.generateChatTurnStream(
          requestedModel = settings.cloudModelId,
          systemPrompt = systemPrompt,
          history = geminiHistory,
          userMessage = nextUserInput,
          temperature = settings.temperature,
          topP = settings.topP,
          attachedImages = if (step == 1) attachedImages else emptyList(),
          onAttemptStart = { modelName, isModelFallback ->
            usedModelName = modelName
            if (isModelFallback) usedAnyFallbackModel = true
            _liveState.update { state ->
              state.copy(
                streamingText = "",
                statusHint = if (isModelFallback) {
                  "Primary busy — switching to $modelName..."
                } else if (step == 1) {
                  "${if (isFallback) "Fallback → " else ""}Gemini • $modelName"
                } else {
                  "Step $step/${settings.maxToolSteps} • Gemini ($modelName)..."
                },
              )
            }
          },
          onChunk = { delta ->
            _liveState.update { state -> state.copy(streamingText = state.streamingText + delta) }
          },
        )

        usedModelName = turn.modelUsed
        if (turn.usedFallback) usedAnyFallbackModel = true
        totalCharsGenerated += turn.text.length

        val xmlCalls = ToolCallParser.parseAllToolCalls(turn.text, allowedNames)
        if (xmlCalls.isEmpty()) {
          finalAnswer = ToolCallParser.stripThinkingAndToolTags(turn.text).ifBlank { turn.text.trim() }
          activePlan = activePlan?.let { p ->
            p.copy(steps = p.steps.map { s ->
              if (s.status == PlanStepStatus.ERROR) s else s.copy(status = PlanStepStatus.DONE)
            })
          }
          _liveState.update { it.copy(activePlan = activePlan) }
          break
        }

        val resultBlocks = StringBuilder()
        var anyError = false
        for (tc in xmlCalls) {
          activePlan = updatePlanStep(activePlan, tc.name, PlanStepStatus.RUNNING)
          _liveState.update { it.copy(activePlan = activePlan) }

          val (out, ok) = executeAndTrackTool(traces, sessionId, tc.name, tc.argumentsJson)
          if (!ok) anyError = true
          activePlan = updatePlanStep(
            activePlan,
            tc.name,
            if (ok) PlanStepStatus.DONE else PlanStepStatus.ERROR,
          )
          _liveState.update { it.copy(activePlan = activePlan) }
          resultBlocks.appendLine("<tool_result name=\"${tc.name}\">$out</tool_result>")
        }

        if (step == settings.maxToolSteps) {
          val cleaned = ToolCallParser.stripThinkingAndToolTags(turn.text)
          finalAnswer = if (cleaned.isNotBlank()) {
            "$cleaned\n\n(Reached max tool steps: ${settings.maxToolSteps})"
          } else {
            "Executed ${traces.size} tool call(s) and reached step limit (${settings.maxToolSteps})."
          }
        } else {
          geminiHistory.add(GeminiChatTurn(role = "user", text = nextUserInput))
          geminiHistory.add(GeminiChatTurn(role = "model", text = turn.text))
          val retryNote = if (anyError) " One or more tools returned an error—inspect required_parameters and retry or explain." else ""
          nextUserInput = "${resultBlocks.toString().trim()}\nNow use these tool results to invoke additional tools if required or give a clear final answer.$retryNote"
        }
      }

      val finalBadge = if (usedAnyFallbackModel) "$baseBadge ($usedModelName)" else baseBadge
      val durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
      val tokPerSec = ((totalCharsGenerated / 4.0).coerceAtLeast(1.0)) / (durationMs / 1000.0)
      saveMessageAndSync(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "assistant",
          content = finalAnswer.ifBlank { "Done." },
          traceJson = ToolJsonCodec.encodeTraces(traces),
          tokensPerSec = tokPerSec,
          durationMs = durationMs,
          modelName = usedModelName,
          backend = finalBadge,
        )
      )
      chatDao.touchSession(sessionId)
      _liveState.value = AgentLiveState()
    } catch (e: TimeoutCancellationException) {
      Log.e("AgentViewModel", "Gemini generation timed out", e)
      val msg = "Gemini generation timed out. Please try again."
      saveMessageAndSync(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "assistant",
          content = msg,
          traceJson = ToolJsonCodec.encodeTraces(traces),
          durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
          modelName = usedModelName,
          backend = baseBadge,
          isError = true,
        )
      )
      _liveState.value = AgentLiveState(errorMessage = msg)
    } catch (_: CancellationException) {
      saveStoppedMessage(sessionId, traces, startedAt, usedModelName, baseBadge)
    } catch (e: Exception) {
      Log.e("AgentViewModel", "Gemini agent turn failed", e)
      val msg = e.localizedMessage ?: "Gemini API request failed."
      saveMessageAndSync(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "assistant",
          content = msg,
          traceJson = ToolJsonCodec.encodeTraces(traces),
          durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
          modelName = usedModelName,
          backend = baseBadge,
          isError = true,
        )
      )
      _liveState.value = AgentLiveState(errorMessage = msg)
    } finally {
      runJob = null
    }
  }

  private fun updatePlanStep(
    plan: AgentPlan?,
    toolName: String,
    newStatus: PlanStepStatus,
  ): AgentPlan? {
    if (plan == null) return null
    val matchIdx = plan.steps.indexOfFirst {
      it.toolHint.equals(toolName, ignoreCase = true) && it.status != PlanStepStatus.DONE
    }.takeIf { it >= 0 }
      ?: plan.steps.indexOfFirst {
        it.status == PlanStepStatus.RUNNING || it.status == PlanStepStatus.PENDING
      }
    if (matchIdx < 0) return plan
    return plan.copy(
      steps = plan.steps.mapIndexed { idx, step ->
        if (idx == matchIdx) step.copy(status = newStatus) else step
      }
    )
  }

  private suspend fun executeAndTrackTool(
    traces: MutableList<ToolTraceStep>,
    sessionId: String,
    toolName: String,
    argsJson: String,
  ): Pair<String, Boolean> {
    val runningStep = ToolTraceStep(
      stepIndex = traces.size + 1,
      toolName = toolName,
      argumentsJson = ToolJsonCodec.prettyJson(argsJson),
      resultJson = "",
      isSuccess = true,
      durationMs = 0L,
      status = "RUNNING",
    )
    traces.add(runningStep)
    _liveState.update {
      it.copy(
        activeTraces = traces.toList(),
        statusHint = "Executing local tool: $toolName()...",
      )
    }

    val execResult = toolExecutor.execute(
      toolName = toolName,
      argumentsJson = argsJson,
      sessionId = sessionId,
      source = "AGENT",
    )
    traces[traces.lastIndex] = runningStep.copy(
      resultJson = execResult.outputJson,
      isSuccess = execResult.isSuccess,
      durationMs = execResult.durationMs,
      status = if (execResult.isSuccess) "OK" else "ERROR",
    )
    _liveState.update { it.copy(activeTraces = traces.toList()) }
    return execResult.outputJson to execResult.isSuccess
  }

  private suspend fun saveStoppedMessage(
    sessionId: String,
    traces: List<ToolTraceStep>,
    startedAt: Long,
    modelName: String?,
    backend: String,
  ) {
    val partial = _liveState.value.streamingText.trim()
    if (partial.isNotBlank() || traces.isNotEmpty()) {
      chatDao.upsertMessage(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "assistant",
          content = if (partial.isNotBlank()) "$partial\n\n[Stopped]" else "[Stopped after ${traces.size} tool call(s)]",
          traceJson = ToolJsonCodec.encodeTraces(traces),
          durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
          modelName = modelName,
          backend = backend,
        )
      )
    }
    _liveState.value = AgentLiveState()
  }

  private suspend fun saveMessageAndSync(message: ChatMessageEntity) {
    chatDao.upsertMessage(message)
    cloudSync.pushMessage(message)
  }

  private suspend fun ensureActiveSession(firstPrompt: String, modelId: String?): String {
    val existing = _currentSessionId.value
    val title = firstPrompt.replace('\n', ' ').take(40).let {
      if (firstPrompt.length > 40) "$it…" else it
    }
    if (existing != null) {
      val s = chatDao.getSession(existing)
      if (s != null && s.title == "New Agent Run") {
        chatDao.updateSessionTitle(existing, title)
        cloudSync.pushSession(s.copy(title = title))
      }
      return existing
    }
    val id = UUID.randomUUID().toString()
    val created = AgentSessionEntity(id = id, title = title, modelId = modelId)
    chatDao.upsertSession(created)
    cloudSync.pushSession(created)
    _currentSessionId.value = id
    return id
  }
}
