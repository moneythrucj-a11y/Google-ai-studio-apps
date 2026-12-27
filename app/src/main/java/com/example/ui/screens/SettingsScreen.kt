package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.hf.Formatters
import com.example.data.local.HarnessSettings
import com.example.engine.CloudProvider
import com.example.engine.ExecutionMode
import com.example.firebase.signOutGoogle
import com.example.ui.components.CodeBlockCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.SettingsViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  viewModel: SettingsViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }
  val currentUser = remember { Firebase.auth.currentUser }
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val logs by viewModel.logs.collectAsStateWithLifecycle()

  var tokenDraft by remember(settings.hfToken) { mutableStateOf(settings.hfToken) }
  var showToken by remember { mutableStateOf(false) }
  var cloudKeyDraft by remember(settings.cloudProvider, settings.openRouterApiKey, settings.groqApiKey, settings.hfToken, settings.customCloudApiKey) {
    mutableStateOf(settings.activeCloudApiKey())
  }
  var showCloudKey by remember { mutableStateOf(false) }
  var cloudModelDraft by remember(settings.cloudModelId) { mutableStateOf(settings.cloudModelId) }
  var customUrlDraft by remember(settings.customCloudBaseUrl) { mutableStateOf(settings.customCloudBaseUrl) }
  var promptDraft by remember(settings.systemPrompt) { mutableStateOf(settings.systemPrompt) }
  var tempSlider by remember(settings.temperature) { mutableDoubleStateOf(settings.temperature) }
  var topKSlider by remember(settings.topK) { mutableIntStateOf(settings.topK) }
  var topPSlider by remember(settings.topP) { mutableDoubleStateOf(settings.topP) }

  LaunchedEffect(Unit) {
    viewModel.refreshStorage()
  }

  // Execution Logs Bottom Sheet
  if (uiState.showLogsDialog) {
    BackHandler { viewModel.closeLogs() }
    ModalBottomSheet(
      onDismissRequest = { viewModel.closeLogs() },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Trace Logs (${logs.size})", style = MaterialTheme.typography.titleLarge)
          Row {
            IconButton(
              onClick = {
                val share = Intent(Intent.ACTION_SEND).apply {
                  type = "application/json"
                  putExtra(Intent.EXTRA_SUBJECT, "LocalForge Tool Execution Logs")
                  putExtra(Intent.EXTRA_TEXT, viewModel.buildLogsExportJson())
                }
                context.startActivity(Intent.createChooser(share, "Share Tool Logs"))
              },
              enabled = logs.isNotEmpty(),
            ) {
              Icon(Icons.Default.Share, contentDescription = stringResource(R.string.cd_share_logs))
            }
            IconButton(onClick = { viewModel.clearLogs() }, enabled = logs.isNotEmpty()) {
              Icon(Icons.Default.Delete, contentDescription = "Clear logs")
            }
          }
        }
        if (logs.isEmpty()) {
          Text(
            "No tool calls logged yet. Run a tool from the Tools sandbox or the Agent console.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          LazyColumn(
            modifier = Modifier.height(380.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(logs, key = { it.id }) { log ->
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      "${log.toolName}() • ${log.source}",
                      style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                    )
                    StatusPill(
                      text = "${if (log.isSuccess) "OK" else "ERR"} ${log.durationMs}ms",
                      containerColor = if (log.isSuccess) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
                      contentColor = if (log.isSuccess) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                    )
                  }
                  CodeBlockCard("Args", log.argumentsJson, accentColor = MaterialTheme.colorScheme.primary)
                  CodeBlockCard(
                    "Result",
                    log.resultJson.take(400),
                    accentColor = if (log.isSuccess) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(
      modifier = Modifier
        .widthIn(max = 760.dp)
        .fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item {
        Text("Settings & Runtime", style = MaterialTheme.typography.headlineMedium)
        Text(
          "Configure LiteRT-LM inference, tool-calling loop limits, and Hugging Face access.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      item {
        AnimatedVisibility(visible = uiState.feedback != null) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                uiState.feedback.orEmpty(),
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

      // Account & Cloud Sync Card
      item {
        SettingsCard(title = "Account & Cloud Sync", icon = Icons.Default.AccountCircle) {
          Text(
            text = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "Google Account",
            style = MaterialTheme.typography.titleSmall,
          )
          if (!currentUser?.email.isNullOrBlank()) {
            Text(
              text = currentUser?.email.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = uiState.syncSummary?.let { s ->
              "Last sync: ${s.sessionsSynced} sessions • ${s.messagesSynced} messages • ${s.notesSynced} notes • ${s.toolsSynced} custom tools"
            } ?: "Sync agent sessions, Story Bible notes, and custom tools across devices in Cloud Firestore.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          uiState.syncError?.let { err ->
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(
                Icons.Default.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
              )
              Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
          }
          Spacer(modifier = Modifier.height(10.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { viewModel.syncWithCloud() },
              enabled = !uiState.isSyncing,
              modifier = Modifier.testTag("settings_sync_now_button"),
            ) {
              if (uiState.isSyncing) {
                CircularProgressIndicator(
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onPrimary,
                )
              } else {
                Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
              }
              Spacer(modifier = Modifier.width(6.dp))
              Text(if (uiState.isSyncing) "Syncing..." else "Sync Now")
            }
            OutlinedButton(
              onClick = { signOutGoogle(credentialManager, scope) },
              modifier = Modifier.testTag("settings_sign_out_button"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Sign Out")
            }
          }
        }
      }

      // Hybrid & Free Cloud API Card
      item {
        SettingsCard(title = "Hybrid & Free Cloud APIs", icon = Icons.Default.Cloud) {
          Text("Execution Mode", style = MaterialTheme.typography.labelLarge)
          Spacer(modifier = Modifier.height(6.dp))
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            ExecutionMode.entries.forEachIndexed { idx, mode ->
              SegmentedButton(
                selected = settings.executionMode == mode,
                onClick = { viewModel.setExecutionMode(mode) },
                shape = SegmentedButtonDefaults.itemShape(idx, ExecutionMode.entries.size),
                modifier = Modifier.testTag("settings_mode_${mode.name}"),
              ) {
                Text(mode.shortLabel)
              }
            }
          }
          Spacer(modifier = Modifier.height(6.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              "Auto-fallback to cloud on local error",
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.weight(1f),
            )
            Switch(
              checked = settings.fallbackToCloudOnError,
              onCheckedChange = { viewModel.setFallbackToCloud(it) },
              modifier = Modifier.testTag("settings_hybrid_fallback_switch"),
            )
          }

          Spacer(modifier = Modifier.height(10.dp))
          Text("Cloud Provider", style = MaterialTheme.typography.labelLarge)
          Spacer(modifier = Modifier.height(6.dp))
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(CloudProvider.entries) { provider ->
              FilterChip(
                selected = settings.cloudProvider == provider,
                onClick = { viewModel.setCloudProvider(provider) },
                label = { Text(provider.displayName) },
                modifier = Modifier.testTag("settings_provider_${provider.name}"),
              )
            }
          }
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            settings.cloudProvider.pricingNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
          )

          if (settings.cloudProvider == CloudProvider.CUSTOM_OPENAI) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
              value = customUrlDraft,
              onValueChange = { customUrlDraft = it },
              label = { Text("HTTPS Base URL (e.g. https://api.cerebras.ai/v1)") },
              singleLine = true,
              textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
              modifier = Modifier.fillMaxWidth().testTag("settings_custom_url_input"),
            )
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(onClick = { viewModel.setCustomCloudBaseUrl(customUrlDraft) }) {
              Text("Save Endpoint")
            }
          }

          if (settings.cloudProvider == CloudProvider.GEMINI_FIREBASE) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  Icons.Default.CheckCircle,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.tertiary,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  "No API key required — secured by Firebase App Check. Auto-failover: gemini-4-hydrogen → gemini-3.5-flash-lite.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                )
              }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
              onClick = {
                viewModel.testCloudConnection(settings.cloudProvider, "", "")
              },
              enabled = !uiState.isTestingCloud,
              modifier = Modifier.testTag("settings_cloud_test_button"),
            ) {
              if (uiState.isTestingCloud) {
                CircularProgressIndicator(
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(modifier = Modifier.width(6.dp))
              }
              Text("Test Gemini")
            }
          } else {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
              value = cloudKeyDraft,
              onValueChange = { cloudKeyDraft = it },
              label = {
                Text(
                  if (settings.cloudProvider == CloudProvider.HUGGINGFACE_ROUTER) {
                    "HF Token (shared with Hub auth)"
                  } else {
                    "${settings.cloudProvider.displayName} API Key"
                  }
                )
              },
              singleLine = true,
              visualTransformation = if (showCloudKey) VisualTransformation.None else PasswordVisualTransformation(),
              trailingIcon = {
                IconButton(onClick = { showCloudKey = !showCloudKey }) {
                  Icon(
                    if (showCloudKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = "Toggle API key visibility",
                  )
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("settings_cloud_key_input"),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = { viewModel.saveCloudApiKey(settings.cloudProvider, cloudKeyDraft) },
                modifier = Modifier.testTag("settings_cloud_save_key_button"),
              ) { Text("Save Key") }
              OutlinedButton(
                onClick = {
                  viewModel.saveCloudApiKey(settings.cloudProvider, cloudKeyDraft)
                  viewModel.testCloudConnection(settings.cloudProvider, customUrlDraft, cloudKeyDraft)
                },
                enabled = !uiState.isTestingCloud,
                modifier = Modifier.testTag("settings_cloud_test_button"),
              ) {
                if (uiState.isTestingCloud) {
                  CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                  Spacer(modifier = Modifier.width(6.dp))
                }
                Text("Test & Fetch Models")
              }
            }
          }

          uiState.cloudCheckResult?.let { res ->
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(
                if (res.ok) Icons.Default.CheckCircle else Icons.Default.Error,
                contentDescription = null,
                tint = if (res.ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
              )
              Text(res.message, style = MaterialTheme.typography.bodySmall)
            }
          }

          Spacer(modifier = Modifier.height(10.dp))
          OutlinedTextField(
            value = cloudModelDraft,
            onValueChange = { cloudModelDraft = it },
            label = { Text("Cloud Model ID") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
            trailingIcon = {
              TextButton(onClick = { viewModel.setCloudModelId(cloudModelDraft) }) {
                Text("Use")
              }
            },
            modifier = Modifier.fillMaxWidth().testTag("settings_cloud_model_input"),
          )
          val modelChips = uiState.cloudCheckResult?.discoveredModels?.takeIf { it.isNotEmpty() }
            ?: settings.cloudProvider.suggestedModels
          Spacer(modifier = Modifier.height(6.dp))
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(modelChips) { modelId ->
              FilterChip(
                selected = settings.cloudModelId == modelId,
                onClick = {
                  cloudModelDraft = modelId
                  viewModel.setCloudModelId(modelId)
                },
                label = { Text(modelId, style = MaterialTheme.typography.labelSmall) },
              )
            }
          }
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            if (settings.cloudProvider == CloudProvider.GEMINI_FIREBASE) {
              "Gemini requests are authenticated via Firebase App Check and require no client-side API key."
            } else {
              "Keys are stored strictly on-device in DataStore and sent only via HTTPS to the selected provider."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      // Inference Runtime Card
      item {
        SettingsCard(title = "Local Inference Runtime", icon = Icons.Default.Memory) {
          Text("Default Acceleration Backend", style = MaterialTheme.typography.labelLarge)
          Spacer(modifier = Modifier.height(6.dp))
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = settings.defaultBackend == "CPU",
              onClick = { viewModel.setBackend("CPU") },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
              modifier = Modifier.testTag("settings_backend_cpu"),
            ) { Text("CPU (Universal)") }
            SegmentedButton(
              selected = settings.defaultBackend == "GPU",
              onClick = { viewModel.setBackend("GPU") },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
              modifier = Modifier.testTag("settings_backend_gpu"),
            ) { Text("GPU (OpenCL)") }
          }

          Spacer(modifier = Modifier.height(14.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Max Agent Tool Steps", style = MaterialTheme.typography.labelLarge)
            Text("${settings.maxToolSteps} steps", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
          }
          Slider(
            value = settings.maxToolSteps.toFloat(),
            onValueChange = { viewModel.setMaxToolSteps(it.toInt()) },
            valueRange = 1f..10f,
            steps = 8,
          )

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Temperature", style = MaterialTheme.typography.labelLarge)
            Text(String.format("%.2f", tempSlider), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
          }
          Slider(
            value = tempSlider.toFloat(),
            onValueChange = { tempSlider = it.toDouble() },
            onValueChangeFinished = { viewModel.setSampling(tempSlider, topKSlider, topPSlider) },
            valueRange = 0f..1.5f,
          )

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Top-K", style = MaterialTheme.typography.labelLarge)
            Text("$topKSlider", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
          }
          Slider(
            value = topKSlider.toFloat(),
            onValueChange = { topKSlider = it.toInt() },
            onValueChangeFinished = { viewModel.setSampling(tempSlider, topKSlider, topPSlider) },
            valueRange = 1f..80f,
          )

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Top-P", style = MaterialTheme.typography.labelLarge)
            Text(String.format("%.2f", topPSlider), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
          }
          Slider(
            value = topPSlider.toFloat(),
            onValueChange = { topPSlider = it.toDouble() },
            onValueChangeFinished = { viewModel.setSampling(tempSlider, topKSlider, topPSlider) },
            valueRange = 0.1f..1.0f,
          )
        }
      }

      // System Prompt Card
      item {
        SettingsCard(title = "Harness System Prompt", icon = Icons.Default.ReceiptLong) {
          OutlinedTextField(
            value = promptDraft,
            onValueChange = { promptDraft = it },
            minLines = 4,
            maxLines = 8,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(modifier = Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.setSystemPrompt(promptDraft) }) { Text("Save Prompt") }
            TextButton(onClick = {
              promptDraft = HarnessSettings.DEFAULT_SYSTEM_PROMPT
              viewModel.setSystemPrompt(HarnessSettings.DEFAULT_SYSTEM_PROMPT)
            }) { Text("Reset Default") }
          }
        }
      }

      // Hugging Face Token Card
      item {
        SettingsCard(title = "Hugging Face Hub Auth (Optional)", icon = Icons.Default.Key) {
          Text(
            "Public open-source models download without a token. Only add a read token for gated repositories (stored strictly on-device in DataStore).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(10.dp))
          OutlinedTextField(
            value = tokenDraft,
            onValueChange = { tokenDraft = it },
            label = { Text("hf_... Read Token") },
            singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = { showToken = !showToken }) {
                Icon(
                  if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                  contentDescription = "Toggle token visibility",
                )
              }
            },
            modifier = Modifier.fillMaxWidth().testTag("settings_hf_token_input"),
          )
          Spacer(modifier = Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.saveHfToken(tokenDraft) }) { Text("Save") }
            OutlinedButton(
              onClick = { viewModel.verifyHfToken(tokenDraft) },
              enabled = !uiState.isCheckingToken,
            ) {
              if (uiState.isCheckingToken) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(6.dp))
              }
              Text("Test")
            }
            if (settings.hfToken.isNotBlank()) {
              TextButton(onClick = {
                tokenDraft = ""
                viewModel.saveHfToken("")
              }) { Text("Clear") }
            }
          }
          uiState.tokenCheckResult?.let { res ->
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(
                if (res.valid) Icons.Default.CheckCircle else Icons.Default.Error,
                contentDescription = null,
                tint = if (res.valid) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
              )
              Text(res.message, style = MaterialTheme.typography.bodySmall)
            }
          }
        }
      }

      // Appearance Card
      item {
        SettingsCard(title = "Appearance", icon = Icons.Default.Palette) {
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { idx, mode ->
              SegmentedButton(
                selected = settings.themeMode == mode,
                onClick = { viewModel.setThemeMode(mode) },
                shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size),
                modifier = Modifier.testTag("theme_mode_${mode.name}"),
              ) {
                Text(mode.name.lowercase().replaceFirstChar { it.uppercase() })
              }
            }
          }
        }
      }

      // Storage & Trace Logs Card
      item {
        SettingsCard(title = "Storage, Logs & Open Source", icon = Icons.Default.CleaningServices) {
          Text(
            "Models Directory: ${uiState.modelsDirPath}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            "Used: ${Formatters.formatBytes(uiState.usedModelBytes)} • Available: ${Formatters.formatBytes(uiState.freeStorageBytes)}",
            style = MaterialTheme.typography.bodySmall,
          )
          Spacer(modifier = Modifier.height(10.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { viewModel.openLogs() },
              modifier = Modifier.testTag("settings_open_logs_button"),
            ) {
              Text("Trace Logs (${logs.size})")
            }
            OutlinedButton(onClick = { viewModel.clearEngineCache() }) {
              Text("Clear Cache")
            }
          }
          Spacer(modifier = Modifier.height(12.dp))
          Text(
            "Runtime: Google AI Edge LiteRT-LM 0.18.0 (Apache 2.0) • Hub API: Hugging Face • Convert custom Hugging Face checkpoints with litert-torch, ai-edge-quantizer, and litert_lm_builder on a workstation.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun SettingsCard(
  title: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  content: @Composable () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
      }
      Spacer(modifier = Modifier.height(12.dp))
      content()
    }
  }
}
