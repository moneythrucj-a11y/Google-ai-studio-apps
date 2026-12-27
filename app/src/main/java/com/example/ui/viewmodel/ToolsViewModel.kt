package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.LocalForgeApplication
import com.example.data.local.CustomToolEntity
import com.example.data.local.LocalNoteEntity
import com.example.data.local.ToolToggleEntity
import com.example.engine.ToolDefinition
import com.example.engine.ToolExecutionResult
import com.example.engine.ToolJsonCodec
import com.example.engine.ToolParamSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ToolsSandboxState(
  val testingTool: ToolDefinition? = null,
  val argsDraft: String = "{}",
  val isExecuting: Boolean = false,
  val lastResult: ToolExecutionResult? = null,
  val editingTool: ToolDefinition? = null,
  val showCreateDialog: Boolean = false,
  val showNotesSheet: Boolean = false,
  val feedback: String? = null,
)

class ToolsViewModel(app: Application) : AndroidViewModel(app) {
  private val container = (app as LocalForgeApplication).container
  private val toolRegistryDao = container.database.toolRegistryDao()
  private val noteDao = container.database.localNoteDao()
  private val toolExecutor = container.toolExecutor
  private val cloudSync = container.cloudSync

  val tools: StateFlow<List<ToolDefinition>> = toolExecutor.observeAllTools()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val notes: StateFlow<List<LocalNoteEntity>> = noteDao.observeNotes()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  private val _sandboxState = MutableStateFlow(ToolsSandboxState())
  val sandboxState: StateFlow<ToolsSandboxState> = _sandboxState.asStateFlow()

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

  fun openSandbox(tool: ToolDefinition) {
    _sandboxState.update {
      it.copy(
        testingTool = tool,
        argsDraft = ToolJsonCodec.prettyJson(tool.sampleArgsJson),
        lastResult = null,
        isExecuting = false,
      )
    }
  }

  fun closeSandbox() {
    _sandboxState.update { it.copy(testingTool = null, lastResult = null, isExecuting = false) }
  }

  fun updateArgsDraft(text: String) {
    _sandboxState.update { it.copy(argsDraft = text) }
  }

  fun runSandboxTool() {
    val tool = _sandboxState.value.testingTool ?: return
    val args = _sandboxState.value.argsDraft
    viewModelScope.launch {
      _sandboxState.update { it.copy(isExecuting = true, lastResult = null) }
      val result = toolExecutor.execute(
        toolName = tool.name,
        argumentsJson = args,
        sessionId = null,
        source = "SANDBOX",
      )
      _sandboxState.update { it.copy(isExecuting = false, lastResult = result) }
    }
  }

  fun openCreateTool(existing: ToolDefinition? = null) {
    _sandboxState.update { it.copy(showCreateDialog = true, editingTool = existing) }
  }

  fun closeCreateTool() {
    _sandboxState.update { it.copy(showCreateDialog = false, editingTool = null) }
  }

  fun saveCustomTool(
    rawName: String,
    description: String,
    category: String,
    params: List<ToolParamSpec>,
    executionMode: String,
    endpointUrl: String,
    outputTemplate: String,
  ): String? {
    val cleanName = rawName.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_")
    if (cleanName.isBlank()) return "Tool name is required (snake_case)."
    if (description.isBlank()) return "Description is required so the agent knows when to call it."
    if (executionMode != "TEMPLATE" && !endpointUrl.trim().startsWith("https://")) {
      return "Webhook endpoint must start with https://"
    }
    if (executionMode == "TEMPLATE" && outputTemplate.isBlank()) {
      return "Output template text is required."
    }

    viewModelScope.launch {
      val entity = CustomToolEntity(
        name = cleanName,
        description = description.trim(),
        category = category.ifBlank { "Custom" },
        parametersJson = ToolJsonCodec.encodeParams(params.filter { it.name.isNotBlank() }),
        executionMode = executionMode,
        endpointUrl = endpointUrl.trim(),
        outputTemplate = outputTemplate.trim(),
        isEnabled = true,
      )
      toolRegistryDao.upsertCustomTool(entity)
      cloudSync.pushCustomTool(entity)
      _sandboxState.update {
        it.copy(
          showCreateDialog = false,
          editingTool = null,
          feedback = "Saved custom tool '$cleanName'.",
        )
      }
    }
    return null
  }

  fun deleteCustomTool(name: String) {
    viewModelScope.launch {
      toolRegistryDao.deleteCustomTool(name)
      cloudSync.deleteCustomTool(name)
      _sandboxState.update { it.copy(feedback = "Deleted tool '$name'.") }
    }
  }

  fun openNotesSheet() {
    _sandboxState.update { it.copy(showNotesSheet = true) }
  }

  fun closeNotesSheet() {
    _sandboxState.update { it.copy(showNotesSheet = false) }
  }

  fun deleteNote(id: Long) {
    viewModelScope.launch {
      noteDao.deleteById(id)
      cloudSync.deleteNote(id)
    }
  }

  fun clearFeedback() {
    _sandboxState.update { it.copy(feedback = null) }
  }
}
