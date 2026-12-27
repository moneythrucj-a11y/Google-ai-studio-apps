package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.engine.ToolDefinition
import com.example.engine.ToolParamSpec
import com.example.ui.components.BundledArtwork
import com.example.ui.components.CodeBlockCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoFontFamily
import com.example.ui.viewmodel.ToolsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
  viewModel: ToolsViewModel,
  modifier: Modifier = Modifier,
) {
  val tools by viewModel.tools.collectAsStateWithLifecycle()
  val notes by viewModel.notes.collectAsStateWithLifecycle()
  val sandbox by viewModel.sandboxState.collectAsStateWithLifecycle()

  // Direct Sandbox Runner Sheet
  if (sandbox.testingTool != null) {
    val tool = sandbox.testingTool!!
    BackHandler { viewModel.closeSandbox() }
    ModalBottomSheet(
      onDismissRequest = { viewModel.closeSandbox() },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "${tool.name}()",
              style = MaterialTheme.typography.titleLarge.copy(fontFamily = MonoFontFamily),
            )
            Text(
              text = "Sandbox Runner • executes locally right now",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          StatusPill(
            text = tool.category.uppercase(),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
          )
        }

        Text(tool.description, style = MaterialTheme.typography.bodySmall)

        OutlinedTextField(
          value = sandbox.argsDraft,
          onValueChange = { viewModel.updateArgsDraft(it) },
          label = { Text("JSON Arguments") },
          textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
          minLines = 3,
          maxLines = 8,
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("sandbox_args_input"),
        )

        Button(
          onClick = { viewModel.runSandboxTool() },
          enabled = !sandbox.isExecuting,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("sandbox_execute_button"),
        ) {
          if (sandbox.isExecuting) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
          } else {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
          }
          Spacer(modifier = Modifier.width(8.dp))
          Text(if (sandbox.isExecuting) "Executing..." else "Execute Local Tool")
        }

        sandbox.lastResult?.let { result ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            StatusPill(
              text = if (result.isSuccess) "SUCCESS" else "ERROR",
              containerColor = if (result.isSuccess) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
              contentColor = if (result.isSuccess) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
              text = "${result.durationMs} ms",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          CodeBlockCard(
            title = "Tool Output",
            code = result.outputJson,
            accentColor = if (result.isSuccess) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
          )
        }
      }
    }
  }

  // Create / Edit Custom Tool Sheet
  if (sandbox.showCreateDialog) {
    BackHandler { viewModel.closeCreateTool() }
    CustomToolEditorSheet(
      existing = sandbox.editingTool,
      onDismiss = { viewModel.closeCreateTool() },
      onSave = { name, desc, cat, params, mode, url, template ->
        viewModel.saveCustomTool(name, desc, cat, params, mode, url, template)
      },
    )
  }

  // Saved Local Notes Sheet
  if (sandbox.showNotesSheet) {
    BackHandler { viewModel.closeNotesSheet() }
    ModalBottomSheet(
      onDismissRequest = { viewModel.closeNotesSheet() },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text("On-Device Agent Notes (${notes.size})", style = MaterialTheme.typography.titleLarge)
        Text(
          "Stored locally in Room SQLite and accessible to the notes_manager tool.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (notes.isEmpty()) {
          Text(
            "No saved notes yet. Ask the agent to save a note or test notes_manager with action='save'.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          notes.forEach { note ->
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.Top,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(note.title, style = MaterialTheme.typography.titleSmall)
                  Spacer(modifier = Modifier.height(2.dp))
                  Text(note.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  if (note.tags.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("#${note.tags}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                  }
                }
                IconButton(onClick = { viewModel.deleteNote(note.id) }) {
                  Icon(Icons.Default.Delete, contentDescription = "Delete note", modifier = Modifier.size(18.dp))
                }
              }
            }
          }
        }
      }
    }
  }

  Box(modifier = modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier
        .widthIn(max = 760.dp)
        .align(Alignment.TopCenter)
        .fillMaxSize(),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Blueprint Header
      item {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(142.dp)
            .clip(RoundedCornerShape(18.dp)),
        ) {
          BundledArtwork(
            resId = R.drawable.img_tool_blueprint_1798367813013,
            contentDescription = stringResource(R.string.cd_tool_blueprint),
            modifier = Modifier.fillMaxSize(),
          )
          Box(
            modifier = Modifier
              .fillMaxSize()
              .background(
                Brush.horizontalGradient(
                  colors = listOf(Color(0xF0090E1A), Color(0xBB090E1A), Color(0x44090E1A))
                )
              )
          )
          Column(
            modifier = Modifier
              .fillMaxSize()
              .padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
          ) {
            StatusPill(
              text = "${tools.count { it.isEnabled }} / ${tools.size} ACTIVE IN HARNESS",
              containerColor = Color(0xCC111827),
              contentColor = MaterialTheme.colorScheme.primary,
              showDot = true,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.Bottom,
            ) {
              Column {
                Text(
                  text = "Tool Registry",
                  style = MaterialTheme.typography.headlineMedium,
                  color = Color.White,
                )
                Text(
                  text = "Native Kotlin & custom HTTPS/template tools",
                  style = MaterialTheme.typography.bodySmall,
                  color = Color(0xFFCBD5E1),
                )
              }
              OutlinedButton(
                onClick = { viewModel.openNotesSheet() },
                modifier = Modifier.testTag("tools_open_notes_button"),
              ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Notes (${notes.size})", color = Color.White)
              }
            }
          }
        }
      }

      item {
        AnimatedVisibility(visible = sandbox.feedback != null) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                sandbox.feedback.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
              )
              IconButton(onClick = { viewModel.clearFeedback() }) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_close), modifier = Modifier.size(18.dp))
              }
            }
          }
        }
      }

      items(tools, key = { it.name }) { tool ->
        ToolCard(
          tool = tool,
          onToggle = { viewModel.toggleTool(tool) },
          onTest = { viewModel.openSandbox(tool) },
          onEdit = if (!tool.isBuiltIn) ({ viewModel.openCreateTool(tool) }) else null,
          onDelete = if (!tool.isBuiltIn) ({ viewModel.deleteCustomTool(tool.name) }) else null,
        )
      }
    }

    ExtendedFloatingActionButton(
      onClick = { viewModel.openCreateTool(null) },
      icon = { Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_create_tool)) },
      text = { Text("Custom Tool") },
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
      modifier = Modifier
        .align(Alignment.BottomEnd)
        .padding(16.dp)
        .testTag("tools_create_fab"),
    )
  }
}

@Composable
private fun ToolCard(
  tool: ToolDefinition,
  onToggle: () -> Unit,
  onTest: () -> Unit,
  onEdit: (() -> Unit)?,
  onDelete: (() -> Unit)?,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    border = BorderStroke(
      1.dp,
      if (tool.isEnabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant,
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            Icons.Default.Build,
            contentDescription = null,
            tint = if (tool.isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "${tool.name}()",
            style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
        Switch(
          checked = tool.isEnabled,
          onCheckedChange = { onToggle() },
          modifier = Modifier.testTag("toggle_tool_${tool.name}"),
        )
      }
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = tool.description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(10.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          StatusPill(
            text = tool.category.uppercase(),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.secondary,
          )
          StatusPill(
            text = if (tool.isBuiltIn) "BUILT-IN" else tool.executionMode,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (onEdit != null) {
            IconButton(onClick = onEdit) {
              Icon(Icons.Default.Edit, contentDescription = "Edit tool", modifier = Modifier.size(18.dp))
            }
          }
          if (onDelete != null) {
            IconButton(onClick = onDelete) {
              Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete_tool), modifier = Modifier.size(18.dp))
            }
          }
          OutlinedButton(
            onClick = onTest,
            modifier = Modifier.testTag("test_tool_${tool.name}"),
          ) {
            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.cd_test_tool), modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Test")
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomToolEditorSheet(
  existing: ToolDefinition?,
  onDismiss: () -> Unit,
  onSave: (String, String, String, List<ToolParamSpec>, String, String, String) -> String?,
) {
  var name by remember { mutableStateOf(existing?.name.orEmpty()) }
  var description by remember { mutableStateOf(existing?.description.orEmpty()) }
  var executionMode by remember { mutableStateOf(existing?.executionMode ?: "TEMPLATE") }
  var endpointUrl by remember { mutableStateOf(existing?.endpointUrl ?: "https://") }
  var outputTemplate by remember {
    mutableStateOf(existing?.outputTemplate ?: """{"ok": true, "message": "Executed with {{input}}"}""")
  }
  val params = remember {
    mutableStateListOf<ToolParamSpec>().apply {
      if (existing != null && existing.parameters.isNotEmpty()) {
        addAll(existing.parameters)
      } else {
        add(ToolParamSpec("input", "string", "Input parameter for this tool", true))
      }
    }
  }
  var validationError by remember { mutableStateOf<String?>(null) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = if (existing == null) "Create Custom Tool" else "Edit ${existing.name}()",
        style = MaterialTheme.typography.titleLarge,
      )
      OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("Tool Name (snake_case)") },
        singleLine = true,
        enabled = existing == null,
        modifier = Modifier.fillMaxWidth().testTag("custom_tool_name_input"),
      )
      OutlinedTextField(
        value = description,
        onValueChange = { description = it },
        label = { Text("Description (shown to the AI agent)") },
        minLines = 2,
        modifier = Modifier.fillMaxWidth().testTag("custom_tool_desc_input"),
      )

      Text("Execution Mode", style = MaterialTheme.typography.labelLarge)
      val modes = listOf("TEMPLATE", "HTTP_GET", "HTTP_POST")
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        modes.forEachIndexed { idx, mode ->
          SegmentedButton(
            selected = executionMode == mode,
            onClick = { executionMode = mode },
            shape = SegmentedButtonDefaults.itemShape(idx, modes.size),
          ) {
            Text(mode.replace("_", " "), style = MaterialTheme.typography.labelSmall)
          }
        }
      }

      if (executionMode == "TEMPLATE") {
        OutlinedTextField(
          value = outputTemplate,
          onValueChange = { outputTemplate = it },
          label = { Text("Output Template (supports {{param}})") },
          textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
          minLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )
      } else {
        OutlinedTextField(
          value = endpointUrl,
          onValueChange = { endpointUrl = it },
          label = { Text("HTTPS Endpoint URL (supports {{param}})") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Parameters (${params.size})", style = MaterialTheme.typography.labelLarge)
        TextButton(onClick = { params.add(ToolParamSpec("param_${params.size + 1}", "string", "", true)) }) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Add")
        }
      }

      params.forEachIndexed { index, param ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              OutlinedTextField(
                value = param.name,
                onValueChange = { params[index] = param.copy(name = it) },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
              IconButton(onClick = { params.removeAt(index) }) {
                Icon(Icons.Default.Delete, contentDescription = "Remove parameter", modifier = Modifier.size(18.dp))
              }
            }
            OutlinedTextField(
              value = param.description,
              onValueChange = { params[index] = param.copy(description = it) },
              label = { Text("Description") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }

      validationError?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      }

      Button(
        onClick = {
          validationError = onSave(name, description, "Custom", params.toList(), executionMode, endpointUrl, outputTemplate)
        },
        modifier = Modifier.fillMaxWidth().testTag("custom_tool_save_button"),
      ) {
        Text("Save Tool")
      }
    }
  }
}
