package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.LocalForgeApplication
import com.example.data.local.AgentSessionEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.DownloadedModelEntity
import com.example.data.local.HarnessSettings
import com.example.data.local.ToolToggleEntity
import com.example.engine.CloudMessage
import com.example.engine.ExecutionMode
import com.example.engine.RuntimePhase
import com.example.engine.RuntimeStatus
import com.example.engine.ToolCallParser
import com.example.engine.ToolDefinition
import com.example.engine.ToolJsonCodec
import com.example.engine.ToolTraceStep
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AgentLiveState(
  val isRunning: Boolean = false,
  val streamingText: String = "",
  val activeTraces: List<ToolTraceStep> = emptyList(),
  val statusHint: String = "",
  val activeSourceLabel: String = "",
  val errorMessage: String? = null,
)

class AgentViewModel(app: Application) : AndroidViewModel(app) {
  private val container = (app as LocalForgeApplication).container
  private val chatDao = container.database.agentChatDao()
  private val modelDao = container.database.downloadedModelDao()
  private val toolRegistryDao = container.database.toolRegistryDao()
  private val toolExecutor = container.toolExecutor
  private val engineManager = container.engineManager
  private val cloudClient = container.cloudClient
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
      chatDao.upsertSession(
        AgentSessionEntity(
          id = id,
          title = "New Agent Run",
          modelId = runtimeStatus.value.modelId,
        )
      )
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
        toolRegistryDao.updateCustomTool(current.copy(isEnabled = !current.isEnabled))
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

  fun sendPrompt(rawPrompt: String) {
    val prompt = rawPrompt.trim()
    if (prompt.isBlank() || _liveState.value.isRunning) return

    runJob = viewModelScope.launch {
      val currentSettings = preferences.getCurrent()
      val status = runtimeStatus.value
      val localReady = status.phase == RuntimePhase.READY
      val cloudReady = currentSettings.isCloudConfigured()

      val useCloudInitially = when (currentSettings.executionMode) {
        ExecutionMode.LOCAL_ONLY -> {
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
            return@launch
          }
          true
        }
        ExecutionMode.HYBRID -> {
          when {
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

      chatDao.upsertMessage(
        ChatMessageEntity(
          id = UUID.randomUUID().toString(),
          sessionId = sessionId,
          role = "user",
          content = prompt,
          modelName = if (useCloudInitially) currentSettings.cloudModelId else status.modelName,
          backend = if (useCloudInitially) "CLOUD • ${currentSettings.cloudProvider.displayName}" else "LOCAL ${status.backend}",
        )
      )
      chatDao.touchSession(sessionId)

      if (useCloudInitially) {
        runCloudAgentLoop(
          sessionId = sessionId,
          prompt = prompt,
          history = historyBefore,
          settings = currentSettings,
          enabledTools = enabledTools,
          isFallback = false,
        )
      } else {
        runLocalAgentLoop(
          sessionId = sessionId,
          prompt = prompt,
          history = historyBefore,
          status = status,
          settings = currentSettings,
          enabledTools = enabledTools,
        )
      }
    }
  }

  private suspend fun runLocalAgentLoop(
    sessionId: String,
    prompt: String,
    history: List<ChatMessageEntity>,
    status: RuntimeStatus,
    settings: HarnessSettings,
    enabledTools: List<ToolDefinition>,
  ) {
    val allowedNames = enabledTools.map { it.name }.toSet()
    val systemPrompt = ToolCallParser.buildSystemPrompt(settings.systemPrompt, enabledTools)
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

        val toolCall = ToolCallParser.parseFirstToolCall(rawOutput, allowedNames)
        if (toolCall == null) {
          finalAnswer = ToolCallParser.stripThinkingAndToolTags(rawOutput).ifBlank { rawOutput.trim() }
          break
        }

        val stepResult = executeAndTrackTool(
          traces = traces,
          sessionId = sessionId,
          toolName = toolCall.name,
          argsJson = toolCall.argumentsJson,
        )

        if (step == settings.maxToolSteps) {
          val cleaned = ToolCallParser.stripThinkingAndToolTags(rawOutput)
          finalAnswer = if (cleaned.isNotBlank()) {
            "$cleaned\n\n(Reached max tool steps: ${settings.maxToolSteps})"
          } else {
            "Executed ${traces.size} tool call(s) and reached step limit (${settings.maxToolSteps})."
          }
        } else {
          nextInput = "<tool_result name=\"${toolCall.name}\">${stepResult}</tool_result>\nNow use this tool result to either invoke another tool if required or give a clear final answer."
        }
      }

      val durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
      val tokPerSec = ((totalCharsGenerated / 4.0).coerceAtLeast(1.0)) / (durationMs / 1000.0)
      chatDao.upsertMessage(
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
        )
      } else {
        chatDao.upsertMessage(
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
  ) {
    val provider = settings.cloudProvider
    val apiKey = settings.activeCloudApiKey()
    val allowedNames = enabledTools.map { it.name }.toSet()
    val systemPrompt = ToolCallParser.buildSystemPrompt(settings.systemPrompt, enabledTools)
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
            val out = executeAndTrackTool(traces, sessionId, tc.name, tc.argumentsJson)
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

        // XML <tool_call> fallback for open models that emit inline tool tags
        val xmlCall = ToolCallParser.parseFirstToolCall(turn.text, allowedNames)
        if (xmlCall != null && step < settings.maxToolSteps) {
          cloudMessages.add(CloudMessage(role = "assistant", content = turn.text))
          val out = executeAndTrackTool(traces, sessionId, xmlCall.name, xmlCall.argumentsJson)
          cloudMessages.add(
            CloudMessage(
              role = "user",
              content = "<tool_result name=\"${xmlCall.name}\">$out</tool_result>\nNow continue reasoning or provide the final concise answer.",
            )
          )
          continue
        }

        finalAnswer = ToolCallParser.stripThinkingAndToolTags(turn.text).ifBlank { turn.text.trim() }
        break
      }

      val durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
      val tokPerSec = totalCompletionTokens.coerceAtLeast(1) / (durationMs / 1000.0)
      chatDao.upsertMessage(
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
      chatDao.upsertMessage(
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

  private suspend fun executeAndTrackTool(
    traces: MutableList<ToolTraceStep>,
    sessionId: String,
    toolName: String,
    argsJson: String,
  ): String {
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
    return execResult.outputJson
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

  private suspend fun ensureActiveSession(firstPrompt: String, modelId: String?): String {
    val existing = _currentSessionId.value
    val title = firstPrompt.replace('\n', ' ').take(40).let {
      if (firstPrompt.length > 40) "$it…" else it
    }
    if (existing != null) {
      val s = chatDao.getSession(existing)
      if (s != null && s.title == "New Agent Run") {
        chatDao.updateSessionTitle(existing, title)
      }
      return existing
    }
    val id = UUID.randomUUID().toString()
    chatDao.upsertSession(AgentSessionEntity(id = id, title = title, modelId = modelId))
    _currentSessionId.value = id
    return id
  }
}
