package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.LocalForgeApplication
import com.example.data.hf.DownloadProgress
import com.example.data.hf.HfModelSummary
import com.example.data.hf.HfRepoFile
import com.example.data.local.DownloadedModelEntity
import com.example.engine.RuntimeStatus
import com.example.engine.ToolCallParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HubFilter(val label: String, val author: String?, val query: String) {
  LITERT("LiteRT Edge", "litert-community", ""),
  QWEN("Qwen", "litert-community", "Qwen"),
  GEMMA("Gemma", "litert-community", "gemma"),
  FUNCTION("Tool Calling", "litert-community", "function"),
  SMOLLM("SmolLM", "litert-community", "SmolLM"),
  ALL_HF("All HF", null, "litertlm"),
}

data class ModelsUiState(
  val selectedTab: Int = 0, // 0 = Discover Hub, 1 = On Device
  val searchQuery: String = "",
  val activeFilter: HubFilter = HubFilter.LITERT,
  val isLoadingHub: Boolean = false,
  val hubError: String? = null,
  val hubModels: List<HfModelSummary> = emptyList(),
  val inspectingRepoId: String? = null,
  val isLoadingFiles: Boolean = false,
  val repoFiles: List<HfRepoFile> = emptyList(),
  val repoFilesError: String? = null,
  val freeStorageBytes: Long = 0L,
  val usedModelBytes: Long = 0L,
  val bannerMessage: String? = null,
  val isImporting: Boolean = false,
)

class ModelsViewModel(app: Application) : AndroidViewModel(app) {
  private val container = (app as LocalForgeApplication).container
  private val hfRepo = container.hfRepository
  private val downloadManager = container.downloadManager
  private val modelDao = container.database.downloadedModelDao()
  private val engineManager = container.engineManager
  private val preferences = container.preferences
  private val toolExecutor = container.toolExecutor

  private val _uiState = MutableStateFlow(ModelsUiState())
  val uiState: StateFlow<ModelsUiState> = _uiState.asStateFlow()

  val downloadedModels: StateFlow<List<DownloadedModelEntity>> = modelDao.observeAll()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val activeDownloads: StateFlow<Map<String, DownloadProgress>> = downloadManager.activeDownloads
  val runtimeStatus: StateFlow<RuntimeStatus> = engineManager.status

  init {
    refreshStorageStats()
    loadHubModels()
    viewModelScope.launch {
      downloadManager.reconcileLocalFiles()
    }
  }

  fun selectTab(index: Int) {
    _uiState.update { it.copy(selectedTab = index) }
    refreshStorageStats()
  }

  fun updateSearchQuery(q: String) {
    _uiState.update { it.copy(searchQuery = q) }
  }

  fun selectFilter(filter: HubFilter) {
    _uiState.update { it.copy(activeFilter = filter) }
    loadHubModels()
  }

  fun refreshStorageStats() {
    _uiState.update {
      it.copy(
        freeStorageBytes = downloadManager.getFreeStorageBytes(),
        usedModelBytes = downloadManager.getUsedModelBytes(),
      )
    }
  }

  fun loadHubModels() {
    viewModelScope.launch {
      val state = _uiState.value
      val effectiveQuery = when {
        state.searchQuery.isNotBlank() -> state.searchQuery.trim()
        else -> state.activeFilter.query
      }
      val effectiveAuthor = if (state.searchQuery.contains("/")) null else state.activeFilter.author
      _uiState.update { it.copy(isLoadingHub = true, hubError = null) }
      val token = preferences.getCurrent().hfToken
      val result = hfRepo.searchModels(
        query = effectiveQuery,
        authorFilter = effectiveAuthor,
        hfToken = token,
      )
      result.fold(
        onSuccess = { list ->
          _uiState.update { it.copy(isLoadingHub = false, hubModels = list) }
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isLoadingHub = false,
              hubError = err.message ?: "Unable to connect to Hugging Face Hub.",
            )
          }
        },
      )
    }
  }

  fun inspectRepo(repoId: String) {
    _uiState.update {
      it.copy(
        inspectingRepoId = repoId,
        isLoadingFiles = true,
        repoFiles = emptyList(),
        repoFilesError = null,
      )
    }
    viewModelScope.launch {
      val token = preferences.getCurrent().hfToken
      val res = hfRepo.fetchRepoFiles(repoId, token)
      res.fold(
        onSuccess = { files ->
          _uiState.update { it.copy(isLoadingFiles = false, repoFiles = files) }
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isLoadingFiles = false,
              repoFilesError = err.message ?: "Failed to list repository files.",
            )
          }
        },
      )
    }
  }

  fun closeRepoSheet() {
    _uiState.update {
      it.copy(
        inspectingRepoId = null,
        repoFiles = emptyList(),
        repoFilesError = null,
      )
    }
  }

  fun startDownload(file: HfRepoFile) {
    viewModelScope.launch {
      val token = preferences.getCurrent().hfToken
      downloadManager.startDownload(file, token)
      _uiState.update { it.copy(bannerMessage = "Downloading ${file.path} from Hugging Face...") }
    }
  }

  fun cancelDownload(modelId: String) {
    downloadManager.cancelDownload(modelId)
  }

  fun dismissDownloadNotice(modelId: String) {
    downloadManager.dismissDownloadNotice(modelId)
    refreshStorageStats()
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }

  fun importLocalModel(uri: Uri) {
    viewModelScope.launch {
      _uiState.update { it.copy(isImporting = true) }
      val result = downloadManager.importLocalModel(uri)
      refreshStorageStats()
      result.fold(
        onSuccess = { model ->
          _uiState.update {
            it.copy(
              isImporting = false,
              selectedTab = 1,
              bannerMessage = "Imported ${model.fileName} to on-device storage.",
            )
          }
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isImporting = false,
              bannerMessage = err.message ?: "Failed to import model file.",
            )
          }
        },
      )
    }
  }

  fun loadModel(model: DownloadedModelEntity, backend: String) {
    viewModelScope.launch {
      val settings = preferences.getCurrent()
      val enabledTools = toolExecutor.getEnabledTools()
      val systemPrompt = ToolCallParser.buildSystemPrompt(settings.systemPrompt, enabledTools)
      val res = engineManager.loadModel(model, backend, systemPrompt, settings)
      res.fold(
        onSuccess = { resolvedBackend ->
          modelDao.markLoaded(model.id, resolvedBackend)
          preferences.updateActiveModelId(model.id)
          val notice = runtimeStatus.value.fallbackNotice
          val msg = notice ?: "Loaded ${model.displayName} on $resolvedBackend."
          _uiState.update { it.copy(bannerMessage = msg) }
        },
        onFailure = { err ->
          _uiState.update { it.copy(bannerMessage = err.message ?: "Failed to load model.") }
        },
      )
    }
  }

  fun unloadModel() {
    viewModelScope.launch {
      engineManager.unloadModel()
      _uiState.update { it.copy(bannerMessage = "Local model unloaded from memory.") }
    }
  }

  fun deleteModel(model: DownloadedModelEntity) {
    viewModelScope.launch {
      if (runtimeStatus.value.modelId == model.id) {
        engineManager.unloadModel()
      }
      downloadManager.deleteModel(model)
      refreshStorageStats()
      _uiState.update { it.copy(bannerMessage = "Deleted ${model.fileName}.") }
    }
  }
}
