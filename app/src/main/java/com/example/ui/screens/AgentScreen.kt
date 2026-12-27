package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.hf.Formatters
import com.example.data.local.ChatMessageEntity
import com.example.engine.ExecutionMode
import com.example.engine.RuntimePhase
import com.example.engine.ToolJsonCodec
import com.example.engine.ToolTraceStep
import com.example.ui.components.BundledArtwork
import com.example.ui.components.CodeBlockCard
import com.example.ui.components.RuntimeStatusBadge
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoFontFamily
import com.example.ui.viewmodel.AgentViewModel

private val STARTER_PROMPTS = listOf(
  "Research 1920s deep sea diving bells on Wikipedia, then generate a Save the Cat beat sheet for a thriller set aboard one.",
  "Find evocative sensory words for rain and neon via datamuse, then format a dramatic INT. ALLEYWAY screenplay opening.",
  "Search Open Library for classic dystopian sci-fi novels and save a Story Bible research dossier comparing their themes.",
  "Inspect my device RAM, storage, battery, and current UTC timestamp as a concise summary.",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentScreen(
  viewModel: AgentViewModel,
  onNavigateToModels: () -> Unit,
  onNavigateToTools: () -> Unit,
  onNavigateToSettings: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val messages by viewModel.messages.collectAsStateWithLifecycle()
  val sessions by viewModel.sessions.collectAsStateWithLifecycle()
  val downloadedModels by viewModel.downloadedModels.collectAsStateWithLifecycle()
  val tools by viewModel.tools.collectAsStateWithLifecycle()
  val runtimeStatus by viewModel.runtimeStatus.collectAsStateWithLifecycle()
  val liveState by viewModel.liveState.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val clipboard = LocalClipboardManager.current

  var inputText by remember { mutableStateOf("") }
  var showHistorySheet by remember { mutableStateOf(false) }
  var showModelPicker by remember { mutableStateOf(false) }

  val listState = rememberLazyListState()
  LaunchedEffect(messages.size, liveState.isRunning, liveState.activeTraces.size) {
    val total = messages.size + if (liveState.isRunning) 1 else 0
    if (total > 0) {
      listState.animateScrollToItem(total - 1)
    }
  }

  if (showHistorySheet) {
    BackHandler { showHistorySheet = false }
    ModalBottomSheet(
      onDismissRequest = { showHistorySheet = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Agent Sessions", style = MaterialTheme.typography.titleLarge)
          TextButton(
            onClick = {
              viewModel.startNewSession()
              showHistorySheet = false
            },
            modifier = Modifier.testTag("sheet_new_session_button"),
          ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("New")
          }
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (sessions.isEmpty()) {
          Text(
            "No saved sessions yet. Send a prompt to start an on-device agent run.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          sessions.forEach { session ->
            Surface(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .clickable {
                  viewModel.selectSession(session.id)
                  showHistorySheet = false
                },
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  Icons.Default.Terminal,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                  text = session.title,
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                IconButton(
                  onClick = { viewModel.deleteSession(session.id) },
                ) {
                  Icon(
                    Icons.Default.Delete,
                    contentDescription = "Delete session",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  if (showModelPicker) {
    BackHandler { showModelPicker = false }
    ModalBottomSheet(
      onDismissRequest = { showModelPicker = false },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      ) {
        Text("Local Model Runtime", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          "LiteRT-LM executes .litertlm models directly on-device with zero cloud API calls.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))
        val compatible = downloadedModels.filter { it.format == "litertlm" && it.status != "MISSING" }
        if (compatible.isEmpty()) {
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(16.dp)) {
              Text("No .litertlm models on device", style = MaterialTheme.typography.titleSmall)
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                "Open the Models tab to download an open-source model from Hugging Face (e.g. litert-community/Qwen3-0.6B) or import a local file.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(modifier = Modifier.height(12.dp))
              Button(
                onClick = {
                  showModelPicker = false
                  onNavigateToModels()
                },
                modifier = Modifier.testTag("picker_go_models_button"),
              ) {
                Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Browse Hugging Face")
              }
            }
          }
        } else {
          compatible.forEach { model ->
            val isLoaded = runtimeStatus.modelId == model.id && runtimeStatus.phase == RuntimePhase.READY
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = if (isLoaded) MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
              else MaterialTheme.colorScheme.surfaceContainerHigh,
              border = if (isLoaded) BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary) else null,
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            ) {
              Column(modifier = Modifier.padding(14.dp)) {
                Text(model.displayName, style = MaterialTheme.typography.titleSmall)
                Text(
                  "${Formatters.formatBytes(model.actualBytes)} • ${model.quantization}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  if (isLoaded) {
                    OutlinedButton(onClick = {
                      viewModel.unloadModel()
                      showModelPicker = false
                    }) {
                      Text("Unload")
                    }
                  } else {
                    Button(
                      onClick = {
                        viewModel.loadModel(model, "CPU")
                        showModelPicker = false
                      },
                    ) {
                      Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(modifier = Modifier.width(4.dp))
                      Text("Load CPU")
                    }
                    OutlinedButton(
                      onClick = {
                        viewModel.loadModel(model, "GPU")
                        showModelPicker = false
                      },
                    ) {
                      Text("Load GPU")
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .imePadding(),
  ) {
    // Top Developer Console Bar
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "LocalForge",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          val activeRouteSubtitle = when (settings.executionMode) {
            ExecutionMode.LOCAL_ONLY -> runtimeStatus.modelName ?: "Local only • no model loaded"
            ExecutionMode.CLOUD_ONLY -> if (settings.isCloudConfigured()) {
              "${settings.cloudProvider.displayName} • ${settings.cloudModelId}"
            } else {
              "Cloud API • add free key in Settings"
            }
            ExecutionMode.HYBRID -> when {
              runtimeStatus.phase == RuntimePhase.READY -> "Hybrid • Local (${runtimeStatus.backend}) → Cloud"
              settings.isCloudConfigured() -> "Hybrid • Cloud (${settings.cloudProvider.displayName})"
              else -> "Hybrid • add local model or cloud key"
            }
          }
          Text(
            text = activeRouteSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(
            onClick = { showHistorySheet = true },
            modifier = Modifier.testTag("agent_history_button"),
          ) {
            Icon(
              Icons.Default.History,
              contentDescription = stringResource(R.string.cd_session_history),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(
            onClick = { viewModel.startNewSession() },
            modifier = Modifier.testTag("agent_new_session_button"),
          ) {
            Icon(
              Icons.Default.Add,
              contentDescription = stringResource(R.string.cd_new_session),
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(8.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Surface(
          onClick = { showModelPicker = true },
          shape = RoundedCornerShape(999.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.testTag("agent_runtime_picker_chip"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              Icons.Default.Memory,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = MaterialTheme.colorScheme.secondary,
            )
            RuntimeStatusBadge(status = runtimeStatus)
          }
        }
        val enabledCount = tools.count { it.isEnabled }
        Surface(
          onClick = onNavigateToTools,
          shape = RoundedCornerShape(999.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.testTag("agent_tools_count_chip"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              Icons.Default.Build,
              contentDescription = null,
              modifier = Modifier.size(14.dp),
              tint = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = "$enabledCount/${tools.size} TOOLS",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
        Spacer(modifier = Modifier.weight(1f))
        Text(
          text = "MAX ${settings.maxToolSteps} STEPS",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Spacer(modifier = Modifier.height(6.dp))

      // Hybrid Execution Mode Switcher
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        ExecutionMode.entries.forEach { mode ->
          val selected = settings.executionMode == mode
          FilterChip(
            selected = selected,
            onClick = { viewModel.setExecutionMode(mode) },
            label = {
              Text(
                mode.shortLabel,
                style = MaterialTheme.typography.labelSmall,
              )
            },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = if (mode == ExecutionMode.CLOUD_ONLY) {
                MaterialTheme.colorScheme.secondaryContainer
              } else {
                MaterialTheme.colorScheme.primaryContainer
              },
              selectedLabelColor = if (mode == ExecutionMode.CLOUD_ONLY) {
                MaterialTheme.colorScheme.onSecondaryContainer
              } else {
                MaterialTheme.colorScheme.onPrimaryContainer
              },
            ),
            modifier = Modifier.testTag("agent_mode_${mode.name}"),
          )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (settings.executionMode != ExecutionMode.LOCAL_ONLY && !settings.isCloudConfigured()) {
          TextButton(
            onClick = onNavigateToSettings,
            modifier = Modifier.testTag("agent_setup_cloud_button"),
          ) {
            Text("Add Key", style = MaterialTheme.typography.labelSmall)
          }
        }
      }

      Spacer(modifier = Modifier.height(4.dp))

      // Quick Tool Dock
      LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
      ) {
        items(tools, key = { it.name }) { tool ->
          FilterChip(
            selected = tool.isEnabled,
            onClick = { viewModel.toggleTool(tool) },
            label = {
              Text(
                tool.name,
                style = MaterialTheme.typography.labelSmall,
              )
            },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
              selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            modifier = Modifier.testTag("dock_tool_${tool.name}"),
          )
        }
      }
    }

    // Error Banner
    AnimatedVisibility(visible = liveState.errorMessage != null || runtimeStatus.phase == RuntimePhase.ERROR) {
      val msg = liveState.errorMessage ?: runtimeStatus.errorMessage.orEmpty()
      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            Icons.Default.Error,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f),
          )
          IconButton(onClick = { viewModel.dismissError() }) {
            Icon(
              Icons.Default.Close,
              contentDescription = stringResource(R.string.cd_close),
              tint = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    // GPU → CPU Fallback Notice Banner
    AnimatedVisibility(visible = runtimeStatus.fallbackNotice != null) {
      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            Icons.Default.Memory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = runtimeStatus.fallbackNotice.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f),
          )
          IconButton(onClick = { viewModel.dismissFallbackNotice() }) {
            Icon(
              Icons.Default.Close,
              contentDescription = stringResource(R.string.cd_close),
              tint = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    // Main Stream Area
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
      contentAlignment = Alignment.TopCenter,
    ) {
      if (messages.isEmpty() && !liveState.isRunning) {
        EmptyAgentState(
          hasLoadedModel = runtimeStatus.phase == RuntimePhase.READY,
          hasCloudConfigured = settings.isCloudConfigured(),
          executionMode = settings.executionMode,
          cloudSummary = "${settings.cloudProvider.displayName} • ${settings.cloudModelId}",
          onBrowseModels = onNavigateToModels,
          onConfigureCloud = onNavigateToSettings,
          onPickPrompt = { inputText = it },
          modifier = Modifier
            .widthIn(max = 600.dp)
            .fillMaxSize(),
        )
      } else {
        LazyColumn(
          state = listState,
          modifier = Modifier
            .widthIn(max = 720.dp)
            .fillMaxSize(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          items(messages, key = { it.id }) { msg ->
            ChatMessageBubble(
              message = msg,
              onCopy = { clipboard.setText(AnnotatedString(msg.content)) },
            )
          }
          if (liveState.isRunning) {
            item(key = "live_streaming") {
              LiveAgentBubble(
                statusHint = liveState.statusHint,
                streamingText = liveState.streamingText,
                traces = liveState.activeTraces,
              )
            }
          }
        }
      }
    }

    // Prompt Composer
    Surface(
      modifier = Modifier.fillMaxWidth(),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      tonalElevation = 2.dp,
    ) {
      Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
      ) {
        Row(
          modifier = Modifier
            .widthIn(max = 720.dp)
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
          verticalAlignment = Alignment.Bottom,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedTextField(
            value = inputText,
            onValueChange = { inputText = it },
            placeholder = {
              Text(
                when {
                  runtimeStatus.phase == RuntimePhase.READY && settings.executionMode != ExecutionMode.CLOUD_ONLY ->
                    "Ask the local agent to reason & call tools..."
                  settings.isCloudConfigured() && settings.executionMode != ExecutionMode.LOCAL_ONLY ->
                    "Ask ${settings.cloudProvider.displayName} to call local tools..."
                  else -> "Load a local model or add a free cloud API key..."
                },
                style = MaterialTheme.typography.bodyMedium,
              )
            },
            maxLines = 4,
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
              focusedContainerColor = MaterialTheme.colorScheme.surface,
              unfocusedContainerColor = MaterialTheme.colorScheme.surface,
              focusedBorderColor = MaterialTheme.colorScheme.primary,
              unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
            modifier = Modifier
              .weight(1f)
              .testTag("agent_prompt_input"),
          )
          if (liveState.isRunning) {
            Button(
              onClick = { viewModel.stopGeneration() },
              shape = CircleShape,
              contentPadding = PaddingValues(0.dp),
              colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
              modifier = Modifier
                .size(52.dp)
                .testTag("agent_stop_button"),
            ) {
              Icon(
                Icons.Default.Stop,
                contentDescription = stringResource(R.string.cd_stop_generation),
              )
            }
          } else {
            Button(
              onClick = {
                val prompt = inputText
                inputText = ""
                viewModel.sendPrompt(prompt)
              },
              enabled = inputText.isNotBlank(),
              shape = CircleShape,
              contentPadding = PaddingValues(0.dp),
              modifier = Modifier
                .size(52.dp)
                .testTag("agent_send_button"),
            ) {
              Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.cd_send_prompt),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun EmptyAgentState(
  hasLoadedModel: Boolean,
  hasCloudConfigured: Boolean,
  executionMode: ExecutionMode,
  cloudSummary: String,
  onBrowseModels: () -> Unit,
  onConfigureCloud: () -> Unit,
  onPickPrompt: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val ready = when (executionMode) {
    ExecutionMode.LOCAL_ONLY -> hasLoadedModel
    ExecutionMode.CLOUD_ONLY -> hasCloudConfigured
    ExecutionMode.HYBRID -> hasLoadedModel || hasCloudConfigured
  }
  LazyColumn(
    modifier = modifier,
    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      BundledArtwork(
        resId = R.drawable.img_empty_agent_1798367789561,
        contentDescription = stringResource(R.string.cd_empty_agent),
        modifier = Modifier
          .fillMaxWidth()
          .height(175.dp)
          .clip(RoundedCornerShape(18.dp)),
      )
    }
    item {
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
          text = when {
            ready && hasLoadedModel && executionMode != ExecutionMode.CLOUD_ONLY -> "On-Device Agent Ready"
            ready -> "Hybrid Cloud Agent Ready"
            else -> "Local, Hybrid, or Free Cloud"
          },
          style = MaterialTheme.typography.headlineSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = when {
            ready && hasLoadedModel && executionMode != ExecutionMode.CLOUD_ONLY ->
              "Your local LiteRT-LM model executes real Kotlin tools completely on-device."
            ready ->
              "Connected to $cloudSummary. All tool calls still execute securely on your device."
            else ->
              "Download an open-source .litertlm model from Hugging Face OR plug in a free OpenRouter / Groq API key to start immediately."
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!ready) {
          Spacer(modifier = Modifier.height(12.dp))
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Button(
              onClick = onBrowseModels,
              modifier = Modifier.testTag("empty_browse_models_button"),
            ) {
              Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Local Models")
            }
            OutlinedButton(
              onClick = onConfigureCloud,
              modifier = Modifier.testTag("empty_configure_cloud_button"),
            ) {
              Text("Free Cloud API")
            }
          }
        }
      }
    }
    item {
      Text(
        text = "STARTER TOOL-CALLING PROMPTS",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 6.dp),
      )
    }
    items(STARTER_PROMPTS) { prompt ->
      Surface(
        onClick = { onPickPrompt(prompt) },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            Icons.Default.Terminal,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(10.dp))
          Text(
            text = prompt,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }
  }
}

@Composable
private fun ChatMessageBubble(
  message: ChatMessageEntity,
  onCopy: () -> Unit,
) {
  val isUser = message.role == "user"
  val traces = remember(message.traceJson) { ToolJsonCodec.decodeTraces(message.traceJson) }

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
  ) {
    Card(
      shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = if (isUser) 16.dp else 4.dp,
        bottomEnd = if (isUser) 4.dp else 16.dp,
      ),
      colors = CardDefaults.cardColors(
        containerColor = when {
          message.isError -> MaterialTheme.colorScheme.errorContainer
          isUser -> MaterialTheme.colorScheme.primaryContainer
          else -> MaterialTheme.colorScheme.surfaceContainer
        },
      ),
      border = if (!isUser && !message.isError) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
      } else null,
      modifier = Modifier
        .fillMaxWidth(if (isUser) 0.88f else 0.96f)
        .animateContentSize(spring()),
    ) {
      Column(modifier = Modifier.padding(14.dp)) {
        if (!isUser && traces.isNotEmpty()) {
          traces.forEach { trace ->
            ToolTraceAccordion(trace = trace)
            Spacer(modifier = Modifier.height(8.dp))
          }
        }
        Text(
          text = message.content,
          style = MaterialTheme.typography.bodyMedium,
          color = when {
            message.isError -> MaterialTheme.colorScheme.onErrorContainer
            isUser -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
          },
        )
        if (!isUser) {
          Spacer(modifier = Modifier.height(8.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            val meta = buildString {
              if (!message.backend.isNullOrBlank()) append(message.backend)
              if (message.durationMs > 0L) {
                if (isNotEmpty()) append(" • ")
                append(Formatters.formatDuration(message.durationMs))
              }
              if (message.tokensPerSec > 0.0) {
                if (isNotEmpty()) append(" • ")
                append(String.format("%.1f tok/s", message.tokensPerSec))
              }
              if (traces.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append("${traces.size} tool call${if (traces.size > 1) "s" else ""}")
              }
            }
            Text(
              text = meta,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(onClick = onCopy) {
              Icon(
                Icons.Default.ContentCopy,
                contentDescription = stringResource(R.string.cd_copy_text),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LiveAgentBubble(
  statusHint: String,
  streamingText: String,
  traces: List<ToolTraceStep>,
) {
  Card(
    shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
    modifier = Modifier
      .fillMaxWidth(0.96f)
      .animateContentSize(spring()),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CircularProgressIndicator(
          modifier = Modifier.size(14.dp),
          strokeWidth = 2.dp,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = statusHint.ifBlank { "Running..." },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      if (traces.isNotEmpty()) {
        Spacer(modifier = Modifier.height(10.dp))
        traces.forEach { trace ->
          ToolTraceAccordion(trace = trace)
          Spacer(modifier = Modifier.height(6.dp))
        }
      }
      if (streamingText.isNotBlank()) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = streamingText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    }
  }
}

@Composable
fun ToolTraceAccordion(trace: ToolTraceStep) {
  var expanded by remember { mutableStateOf(false) }
  val isRunning = trace.status == "RUNNING"

  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(
      1.dp,
      when {
        isRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
        trace.isSuccess -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
      },
    ),
    modifier = Modifier
      .fillMaxWidth()
      .animateContentSize(spring()),
  ) {
    Column {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { expanded = !expanded }
          .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (isRunning) {
          CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
          )
        } else {
          Icon(
            imageVector = if (trace.isSuccess) Icons.Default.CheckCircle else Icons.Default.Error,
            contentDescription = null,
            tint = if (trace.isSuccess) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "#${trace.stepIndex} ${trace.toolName}()",
          style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
          color = MaterialTheme.colorScheme.onSurface,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        if (!isRunning && trace.durationMs > 0L) {
          StatusPill(
            text = "${trace.durationMs}ms",
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
          imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
          contentDescription = if (expanded) "Collapse trace" else "Expand trace",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
      if (expanded) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .padding(bottom = 10.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          CodeBlockCard(
            title = "Arguments",
            code = trace.argumentsJson,
            accentColor = MaterialTheme.colorScheme.primary,
          )
          if (trace.resultJson.isNotBlank()) {
            CodeBlockCard(
              title = "Result",
              code = trace.resultJson,
              accentColor = if (trace.isSuccess) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
            )
          }
        }
      }
    }
  }
}
