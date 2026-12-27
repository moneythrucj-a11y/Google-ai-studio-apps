package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.hf.DownloadProgress
import com.example.data.hf.DownloadStatus
import com.example.data.hf.Formatters
import com.example.data.hf.HfModelSummary
import com.example.data.hf.HfRepoFile
import com.example.data.local.DownloadedModelEntity
import com.example.engine.RuntimePhase
import com.example.ui.components.BundledArtwork
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoFontFamily
import com.example.ui.viewmodel.HubFilter
import com.example.ui.viewmodel.ModelsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(
  viewModel: ModelsViewModel,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val downloadedModels by viewModel.downloadedModels.collectAsStateWithLifecycle()
  val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
  val runtimeStatus by viewModel.runtimeStatus.collectAsStateWithLifecycle()

  val fileImportLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri: Uri? ->
    if (uri != null) {
      viewModel.importLocalModel(uri)
    }
  }

  // Repository Files Bottom Sheet
  if (uiState.inspectingRepoId != null) {
    BackHandler { viewModel.closeRepoSheet() }
    ModalBottomSheet(
      onDismissRequest = { viewModel.closeRepoSheet() },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      ) {
        Text(
          text = uiState.inspectingRepoId.orEmpty(),
          style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Live file tree from huggingface.co/api/models",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))

        when {
          uiState.isLoadingFiles -> {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
              Spacer(modifier = Modifier.width(10.dp))
              Text("Fetching repository files...", style = MaterialTheme.typography.bodyMedium)
            }
          }
          uiState.repoFilesError != null -> {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.errorContainer,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(
                text = uiState.repoFilesError.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(14.dp),
              )
            }
          }
          uiState.repoFiles.isEmpty() -> {
            Text(
              text = "No .litertlm, .task, or .gguf weight files found on main branch.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(vertical = 12.dp),
            )
          }
          else -> {
            LazyColumn(
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.height(340.dp),
            ) {
              items(uiState.repoFiles, key = { it.path }) { file ->
                val modelId = "${file.repoId}::${file.path}"
                val progress = activeDownloads[modelId]
                val isDownloaded = downloadedModels.any { it.id == modelId && it.status != "MISSING" }
                RepoFileRow(
                  file = file,
                  progress = progress,
                  isDownloaded = isDownloaded,
                  onDownload = { viewModel.startDownload(file) },
                  onCancel = { viewModel.cancelDownload(modelId) },
                )
              }
            }
          }
        }
      }
    }
  }

  Box(
    modifier = modifier.fillMaxSize(),
    contentAlignment = Alignment.TopCenter,
  ) {
    LazyColumn(
      modifier = Modifier
        .widthIn(max = 760.dp)
        .fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Hero Banner
      item {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(18.dp)),
        ) {
          BundledArtwork(
            resId = R.drawable.img_hub_hero_1798367791036,
            contentDescription = stringResource(R.string.cd_hub_hero),
            modifier = Modifier.fillMaxSize(),
          )
          Box(
            modifier = Modifier
              .fillMaxSize()
              .background(
                Brush.horizontalGradient(
                  colors = listOf(
                    Color(0xEE090E1A),
                    Color(0xBB090E1A),
                    Color(0x33090E1A),
                  )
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
              text = "HUGGING FACE HUB • OPEN WEIGHTS",
              containerColor = Color(0xCC111827),
              contentColor = MaterialTheme.colorScheme.secondary,
              showDot = true,
            )
            Column {
              Text(
                text = "Local Model Hub",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
              )
              Text(
                text = "Used ${Formatters.formatBytes(uiState.usedModelBytes)} • Free ${Formatters.formatBytes(uiState.freeStorageBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFCBD5E1),
              )
            }
          }
        }
      }

      // Segmented Hub / Device Toggle
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
            SegmentedButton(
              selected = uiState.selectedTab == 0,
              onClick = { viewModel.selectTab(0) },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
              modifier = Modifier.testTag("models_tab_hub"),
            ) {
              Text("Discover Hub")
            }
            SegmentedButton(
              selected = uiState.selectedTab == 1,
              onClick = { viewModel.selectTab(1) },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
              modifier = Modifier.testTag("models_tab_device"),
            ) {
              Text("On Device (${downloadedModels.size})")
            }
          }
          OutlinedButton(
            onClick = { fileImportLauncher.launch(arrayOf("*/*")) },
            enabled = !uiState.isImporting,
            modifier = Modifier.testTag("models_import_button"),
          ) {
            Icon(Icons.Default.FileOpen, contentDescription = stringResource(R.string.cd_import_model), modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Import")
          }
        }
      }

      // Banner Message
      item {
        AnimatedVisibility(visible = uiState.bannerMessage != null) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = uiState.bannerMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
              )
              IconButton(onClick = { viewModel.clearBanner() }) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_close), modifier = Modifier.size(18.dp))
              }
            }
          }
        }
      }

      // Active Downloads Section
      if (activeDownloads.isNotEmpty()) {
        items(activeDownloads.values.toList(), key = { "dl_${it.modelId}" }) { dl ->
          ActiveDownloadCard(
            progress = dl,
            onCancel = { viewModel.cancelDownload(dl.modelId) },
            onDismiss = { viewModel.dismissDownloadNotice(dl.modelId) },
          )
        }
      }

      if (uiState.selectedTab == 0) {
        // Search Bar
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = uiState.searchQuery,
              onValueChange = { viewModel.updateSearchQuery(it) },
              placeholder = { Text("Search Hugging Face or owner/repo...") },
              singleLine = true,
              leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
              trailingIcon = {
                if (uiState.searchQuery.isNotBlank()) {
                  IconButton(onClick = {
                    viewModel.updateSearchQuery("")
                    viewModel.loadHubModels()
                  }) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_clear_search))
                  }
                }
              },
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
              keyboardActions = KeyboardActions(onSearch = { viewModel.loadHubModels() }),
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier
                .weight(1f)
                .testTag("hf_search_input"),
            )
            IconButton(
              onClick = { viewModel.loadHubModels() },
              modifier = Modifier.testTag("hf_refresh_button"),
            ) {
              Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.cd_refresh_hub))
            }
          }
        }

        // Filter Chips
        item {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(HubFilter.entries) { filter ->
              FilterChip(
                selected = uiState.activeFilter == filter,
                onClick = { viewModel.selectFilter(filter) },
                label = { Text(filter.label) },
                modifier = Modifier.testTag("hf_filter_${filter.name}"),
              )
            }
          }
        }

        // Direct Repo Shortcut when user enters owner/repo
        if (uiState.searchQuery.contains("/") && uiState.searchQuery.trim().matches(Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+"))) {
          item {
            val repo = uiState.searchQuery.trim()
            Surface(
              onClick = { viewModel.inspectRepo(repo) },
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.primaryContainer,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text("Inspect Repository Directly", style = MaterialTheme.typography.titleSmall)
                  Text(repo, style = MaterialTheme.typography.labelMedium)
                }
                Icon(Icons.Default.FolderOpen, contentDescription = null)
              }
            }
          }
        }

        // Hub Content
        when {
          uiState.isLoadingHub -> {
            item {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(10.dp))
                Text("Querying huggingface.co/api/models...", style = MaterialTheme.typography.bodySmall)
              }
            }
          }
          uiState.hubError != null -> {
            item {
              Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(16.dp)) {
                  Text("Hugging Face Connection Error", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                  Spacer(modifier = Modifier.height(4.dp))
                  Text(uiState.hubError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                  Spacer(modifier = Modifier.height(10.dp))
                  OutlinedButton(onClick = { viewModel.loadHubModels() }) {
                    Text("Retry")
                  }
                }
              }
            }
          }
          uiState.hubModels.isEmpty() -> {
            item {
              Text(
                "No models matched your search. Try 'Qwen', 'gemma', or enter an exact owner/repo ID.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
              )
            }
          }
          else -> {
            items(uiState.hubModels, key = { it.id }) { model ->
              HubModelCard(
                model = model,
                onInspect = { viewModel.inspectRepo(model.id) },
              )
            }
          }
        }
      } else {
        // On Device Local Models
        if (downloadedModels.isEmpty()) {
          item {
            Card(
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Icon(
                  Icons.Default.Storage,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.secondary,
                  modifier = Modifier.size(36.dp),
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text("No models downloaded yet", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  "Download a .litertlm model from Discover Hub or tap Import to pick a file stored on your device.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(onClick = { viewModel.selectTab(0) }) {
                  Text("Browse Hugging Face")
                }
              }
            }
          }
        } else {
          items(downloadedModels, key = { it.id }) { model ->
            LocalModelCard(
              model = model,
              isLoaded = runtimeStatus.modelId == model.id && runtimeStatus.phase == RuntimePhase.READY,
              loadedBackend = runtimeStatus.backend,
              isLoadingThis = runtimeStatus.modelId == model.id && runtimeStatus.phase == RuntimePhase.LOADING,
              onLoadCpu = { viewModel.loadModel(model, "CPU") },
              onLoadGpu = { viewModel.loadModel(model, "GPU") },
              onUnload = { viewModel.unloadModel() },
              onDelete = { viewModel.deleteModel(model) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun HubModelCard(
  model: HfModelSummary,
  onInspect: () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    border = BorderStroke(
      1.dp,
      if (model.recommendedNote != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
      else MaterialTheme.colorScheme.outlineVariant,
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = model.author,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.secondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          if (model.isGated) {
            StatusPill(
              text = "TOKEN",
              containerColor = MaterialTheme.colorScheme.primaryContainer,
              contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Formatters.formatCount(model.downloads), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(Icons.Default.Favorite, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Formatters.formatCount(model.likes.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = model.name,
        style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (model.recommendedNote != null) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = model.recommendedNote,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      Spacer(modifier = Modifier.height(10.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
          if (model.pipelineTag != null) {
            StatusPill(
              text = model.pipelineTag,
              containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (model.isGated) {
            Icon(Icons.Default.Lock, contentDescription = "Gated model", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
          }
        }
        Button(
          onClick = onInspect,
          modifier = Modifier.testTag("inspect_repo_${model.name}"),
        ) {
          Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Files")
        }
      }
    }
  }
}

@Composable
private fun RepoFileRow(
  file: HfRepoFile,
  progress: DownloadProgress?,
  isDownloaded: Boolean,
  onDownload: () -> Unit,
  onCancel: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(
      1.dp,
      if (file.isNativeSupported) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)
      else MaterialTheme.colorScheme.outlineVariant,
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = file.path,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(modifier = Modifier.height(3.dp))
          Text(
            text = "${Formatters.formatBytes(file.sizeBytes)} • ${file.quantization} • .${file.format}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        when {
          isDownloaded -> StatusPill(
            text = "SAVED",
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
          )
          progress != null && progress.status in setOf(DownloadStatus.CONNECTING, DownloadStatus.DOWNLOADING, DownloadStatus.VERIFYING) -> {
            IconButton(onClick = onCancel) {
              Icon(Icons.Default.Cancel, contentDescription = stringResource(R.string.cd_cancel_download), tint = MaterialTheme.colorScheme.error)
            }
          }
          else -> {
            Button(
              onClick = onDownload,
              enabled = file.isNativeSupported || file.format == "litertlm",
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
              Icon(Icons.Default.Download, contentDescription = stringResource(R.string.cd_download_model), modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("Get")
            }
          }
        }
      }
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = file.compatibilityNote,
        style = MaterialTheme.typography.bodySmall,
        color = if (file.isNativeSupported) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (progress != null && progress.status == DownloadStatus.DOWNLOADING && progress.totalBytes > 0L) {
        Spacer(modifier = Modifier.height(8.dp))
        LinearProgressIndicator(
          progress = { (progress.bytesDownloaded.toFloat() / progress.totalBytes.toFloat()).coerceIn(0f, 1f) },
          modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
        )
      }
    }
  }
}

@Composable
private fun ActiveDownloadCard(
  progress: DownloadProgress,
  onCancel: () -> Unit,
  onDismiss: () -> Unit,
) {
  val fraction = if (progress.totalBytes > 0L) {
    (progress.bytesDownloaded.toFloat() / progress.totalBytes.toFloat()).coerceIn(0f, 1f)
  } else 0f

  Card(
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (progress.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.errorContainer
      else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          when (progress.status) {
            DownloadStatus.COMPLETED -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
            DownloadStatus.FAILED -> Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
            else -> CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          }
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = progress.fileName,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (progress.status in setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED, DownloadStatus.CANCELLED)) {
          TextButton(onClick = onDismiss) { Text("Dismiss") }
        } else {
          TextButton(onClick = onCancel) { Text("Cancel") }
        }
      }
      if (progress.status == DownloadStatus.DOWNLOADING) {
        Spacer(modifier = Modifier.height(8.dp))
        LinearProgressIndicator(
          progress = { fraction },
          modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "${Formatters.formatBytes(progress.bytesDownloaded)} / ${Formatters.formatBytes(progress.totalBytes)} • ${Formatters.formatBytes(progress.speedBytesPerSec)}/s",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else if (progress.status == DownloadStatus.VERIFYING) {
        Spacer(modifier = Modifier.height(4.dp))
        Text("Verifying file size against Hugging Face manifest...", style = MaterialTheme.typography.labelSmall)
      } else if (progress.status == DownloadStatus.FAILED) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(progress.errorMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
      } else if (progress.status == DownloadStatus.COMPLETED) {
        Spacer(modifier = Modifier.height(4.dp))
        Text("Verified & ready in On Device tab.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
      }
    }
  }
}

@Composable
private fun LocalModelCard(
  model: DownloadedModelEntity,
  isLoaded: Boolean,
  loadedBackend: String,
  isLoadingThis: Boolean,
  onLoadCpu: () -> Unit,
  onLoadGpu: () -> Unit,
  onUnload: () -> Unit,
  onDelete: () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    border = BorderStroke(
      1.dp,
      if (isLoaded) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(model.displayName, style = MaterialTheme.typography.titleMedium)
          Text(
            text = "${model.repoId} • ${Formatters.formatBytes(model.actualBytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        StatusPill(
          text = if (isLoaded) "ACTIVE $loadedBackend" else model.status,
          containerColor = if (isLoaded) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
          contentColor = if (isLoaded) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
          showDot = isLoaded,
        )
      }
      Spacer(modifier = Modifier.height(10.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        when {
          isLoadingThis -> {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Initializing LiteRT-LM engine...", style = MaterialTheme.typography.bodySmall)
          }
          isLoaded -> {
            OutlinedButton(onClick = onUnload) {
              Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.cd_unload_model), modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Unload")
            }
          }
          model.format == "litertlm" && model.status != "MISSING" -> {
            Button(onClick = onLoadCpu) {
              Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.cd_load_model), modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("Load CPU")
            }
            OutlinedButton(onClick = onLoadGpu) {
              Text("GPU")
            }
          }
        }
        Spacer(modifier = Modifier.weight(1f))
        IconButton(onClick = onDelete) {
          Icon(
            Icons.Default.Delete,
            contentDescription = stringResource(R.string.cd_delete_model),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
