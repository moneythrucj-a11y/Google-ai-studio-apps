package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.LocalForgeApplication
import com.example.data.hf.Formatters
import com.example.data.hf.HfTokenCheckResult
import com.example.data.local.HarnessSettings
import com.example.data.local.ToolExecutionLogEntity
import com.example.engine.CloudConnectionResult
import com.example.engine.CloudProvider
import com.example.engine.ExecutionMode
import com.example.firebase.CloudSyncSummary
import com.example.ui.theme.ThemeMode
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class SettingsUiState(
  val isCheckingToken: Boolean = false,
  val tokenCheckResult: HfTokenCheckResult? = null,
  val isTestingCloud: Boolean = false,
  val cloudCheckResult: CloudConnectionResult? = null,
  val isSyncing: Boolean = false,
  val syncSummary: CloudSyncSummary? = null,
  val syncError: String? = null,
  val modelsDirPath: String = "",
  val usedModelBytes: Long = 0L,
  val freeStorageBytes: Long = 0L,
  val showLogsDialog: Boolean = false,
  val feedback: String? = null,
)

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
  private val container = (app as LocalForgeApplication).container
  private val preferences = container.preferences
  private val hfRepo = container.hfRepository
  private val cloudClient = container.cloudClient
  private val geminiClient = container.geminiClient
  private val cloudSync = container.cloudSync
  private val database = container.database
  private val toolLogDao = container.database.toolLogDao()
  private val downloadManager = container.downloadManager
  private val engineManager = container.engineManager

  val settings: StateFlow<HarnessSettings> = preferences.settingsFlow
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HarnessSettings())

  val logs: StateFlow<List<ToolExecutionLogEntity>> = toolLogDao.observeRecentLogs()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  private val _uiState = MutableStateFlow(
    SettingsUiState(
      modelsDirPath = downloadManager.modelsDir.absolutePath,
      usedModelBytes = downloadManager.getUsedModelBytes(),
      freeStorageBytes = downloadManager.getFreeStorageBytes(),
    )
  )
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      Firebase.auth.currentUser?.let { user ->
        cloudSync.upsertUserProfile(user)
      }
    }
  }

  fun syncWithCloud() {
    if (_uiState.value.isSyncing) return
    viewModelScope.launch {
      _uiState.update { it.copy(isSyncing = true, syncError = null) }
      cloudSync.syncAllWithLocal(database)
        .onSuccess { summary ->
          _uiState.update {
            it.copy(
              isSyncing = false,
              syncSummary = summary,
              feedback = "Synced ${summary.sessionsSynced} sessions, ${summary.notesSynced} notes, and ${summary.toolsSynced} custom tools.",
            )
          }
        }
        .onFailure { err ->
          _uiState.update {
            it.copy(
              isSyncing = false,
              syncError = err.localizedMessage ?: "Cloud sync failed.",
            )
          }
        }
    }
  }

  fun refreshStorage() {
    _uiState.update {
      it.copy(
        modelsDirPath = downloadManager.modelsDir.absolutePath,
        usedModelBytes = downloadManager.getUsedModelBytes(),
        freeStorageBytes = downloadManager.getFreeStorageBytes(),
      )
    }
  }

  fun setExecutionMode(mode: ExecutionMode) {
    viewModelScope.launch { preferences.updateExecutionMode(mode) }
  }

  fun setCloudProvider(provider: CloudProvider) {
    viewModelScope.launch {
      preferences.updateCloudProvider(provider, resetModelToDefault = true)
      _uiState.update { it.copy(cloudCheckResult = null) }
    }
  }

  fun setCloudModelId(modelId: String) {
    viewModelScope.launch {
      preferences.updateCloudModelId(modelId)
      _uiState.update { it.copy(feedback = "Cloud model set to '${modelId.trim()}'.") }
    }
  }

  fun setCustomCloudBaseUrl(baseUrl: String) {
    viewModelScope.launch {
      preferences.updateCustomCloudBaseUrl(baseUrl)
      _uiState.update { it.copy(cloudCheckResult = null, feedback = "Custom endpoint saved.") }
    }
  }

  fun saveCloudApiKey(provider: CloudProvider, key: String) {
    viewModelScope.launch {
      preferences.updateCloudApiKey(provider, key)
      _uiState.update {
        it.copy(
          cloudCheckResult = null,
          feedback = if (key.isBlank()) "${provider.displayName} key cleared." else "${provider.displayName} key saved locally.",
        )
      }
    }
  }

  fun setFallbackToCloud(enabled: Boolean) {
    viewModelScope.launch { preferences.updateFallbackToCloud(enabled) }
  }

  fun testCloudConnection(provider: CloudProvider, baseUrl: String, apiKey: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isTestingCloud = true, cloudCheckResult = null) }
      val result = if (provider == CloudProvider.GEMINI_FIREBASE) {
        geminiClient.testConnection(settings.value.cloudModelId)
      } else {
        cloudClient.testConnectionAndListModels(provider, baseUrl, apiKey)
      }
      _uiState.update { it.copy(isTestingCloud = false, cloudCheckResult = result) }
    }
  }

  fun setBackend(backend: String) {
    viewModelScope.launch { preferences.updateBackend(backend) }
  }

  fun setSampling(temperature: Double, topK: Int, topP: Double) {
    viewModelScope.launch { preferences.updateSampling(temperature, topK, topP) }
  }

  fun setMaxToolSteps(steps: Int) {
    viewModelScope.launch { preferences.updateMaxToolSteps(steps) }
  }

  fun setSystemPrompt(prompt: String) {
    viewModelScope.launch {
      preferences.updateSystemPrompt(prompt)
      _uiState.update { it.copy(feedback = "System prompt updated.") }
    }
  }

  fun setThemeMode(mode: ThemeMode) {
    viewModelScope.launch { preferences.updateThemeMode(mode) }
  }

  fun saveHfToken(token: String) {
    viewModelScope.launch {
      preferences.updateHfToken(token)
      _uiState.update {
        it.copy(
          tokenCheckResult = null,
          feedback = if (token.isBlank()) "Hugging Face token cleared." else "Token saved locally.",
        )
      }
    }
  }

  fun verifyHfToken(token: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isCheckingToken = true, tokenCheckResult = null) }
      val result = hfRepo.verifyToken(token)
      _uiState.update { it.copy(isCheckingToken = false, tokenCheckResult = result) }
    }
  }

  fun openLogs() {
    _uiState.update { it.copy(showLogsDialog = true) }
  }

  fun closeLogs() {
    _uiState.update { it.copy(showLogsDialog = false) }
  }

  fun clearLogs() {
    viewModelScope.launch {
      toolLogDao.clearAll()
      _uiState.update { it.copy(feedback = "Cleared tool execution logs.") }
    }
  }

  fun clearEngineCache() {
    viewModelScope.launch {
      val freed = engineManager.clearEngineCache()
      refreshStorage()
      _uiState.update { it.copy(feedback = "Cleared ${Formatters.formatBytes(freed)} of runtime cache.") }
    }
  }

  fun buildLogsExportJson(): String {
    val arr = JSONArray()
    logs.value.forEach { log ->
      arr.put(
        JSONObject()
          .put("id", log.id)
          .put("tool", log.toolName)
          .put("source", log.source)
          .put("success", log.isSuccess)
          .put("durationMs", log.durationMs)
          .put("arguments", log.argumentsJson)
          .put("result", log.resultJson)
          .put("timestamp", log.createdAt)
      )
    }
    return arr.toString(2)
  }

  fun clearFeedback() {
    _uiState.update { it.copy(feedback = null) }
  }
}
