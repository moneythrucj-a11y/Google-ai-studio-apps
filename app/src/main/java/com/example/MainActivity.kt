package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.firebase.configureAppCheck
import com.example.ui.screens.AgentScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ToolsScreen
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.example.ui.theme.LocalForgeTheme
import com.example.ui.viewmodel.AgentViewModel
import com.example.ui.viewmodel.ModelsViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.ToolsViewModel

enum class AppDestination(
  val route: String,
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
) {
  AGENT("agent", R.string.nav_agent, Icons.Filled.Terminal, Icons.Outlined.Terminal),
  MODELS("models", R.string.nav_models, Icons.Filled.Hub, Icons.Outlined.Hub),
  TOOLS("tools", R.string.nav_tools, Icons.Filled.Build, Icons.Outlined.Build),
  SETTINGS("settings", R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings),
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    configureAppCheck(this, intent)
    enableEdgeToEdge()
    setContent {
      var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
      DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
          currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
      }

      if (currentUser == null) {
        LocalForgeTheme {
          AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
        }
      } else {
        val uid = currentUser!!.uid
        key(uid) {
          val settingsViewModel: SettingsViewModel = viewModel(key = "settings_$uid")
          val agentViewModel: AgentViewModel = viewModel(key = "agent_$uid")
          val modelsViewModel: ModelsViewModel = viewModel(key = "models_$uid")
          val toolsViewModel: ToolsViewModel = viewModel(key = "tools_$uid")
          val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

          LocalForgeTheme(themeMode = settings.themeMode) {
            LocalForgeApp(
              settingsViewModel = settingsViewModel,
              agentViewModel = agentViewModel,
              modelsViewModel = modelsViewModel,
              toolsViewModel = toolsViewModel,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun LocalForgeApp(
  settingsViewModel: SettingsViewModel,
  agentViewModel: AgentViewModel,
  modelsViewModel: ModelsViewModel,
  toolsViewModel: ToolsViewModel,
) {
  var currentDest by rememberSaveable { mutableStateOf(AppDestination.AGENT) }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    if (useRail) {
      Row(
        modifier = Modifier
          .fillMaxSize()
          .windowInsetsPadding(WindowInsets.safeDrawing),
      ) {
        NavigationRail(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
          AppDestination.entries.forEach { dest ->
            val selected = currentDest == dest
            val label = stringResource(dest.labelRes)
            NavigationRailItem(
              selected = selected,
              onClick = { currentDest = dest },
              icon = {
                Icon(
                  imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                  contentDescription = label,
                )
              },
              label = { Text(label) },
              modifier = Modifier.testTag("nav_${dest.route}"),
            )
          }
        }
        DestinationHost(
          currentDest = currentDest,
          agentViewModel = agentViewModel,
          modelsViewModel = modelsViewModel,
          toolsViewModel = toolsViewModel,
          settingsViewModel = settingsViewModel,
          onNavigate = { currentDest = it },
          modifier = Modifier.weight(1f),
        )
      }
    } else {
      Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
          NavigationBar(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            windowInsets = WindowInsets.navigationBars,
          ) {
            AppDestination.entries.forEach { dest ->
              val selected = currentDest == dest
              val label = stringResource(dest.labelRes)
              NavigationBarItem(
                selected = selected,
                onClick = { currentDest = dest },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = label,
                  )
                },
                label = { Text(label) },
                modifier = Modifier.testTag("nav_${dest.route}"),
              )
            }
          }
        },
      ) { innerPadding ->
        DestinationHost(
          currentDest = currentDest,
          agentViewModel = agentViewModel,
          modelsViewModel = modelsViewModel,
          toolsViewModel = toolsViewModel,
          settingsViewModel = settingsViewModel,
          onNavigate = { currentDest = it },
          modifier = Modifier.padding(innerPadding),
        )
      }
    }
  }
}

@Composable
private fun DestinationHost(
  currentDest: AppDestination,
  agentViewModel: AgentViewModel,
  modelsViewModel: ModelsViewModel,
  toolsViewModel: ToolsViewModel,
  settingsViewModel: SettingsViewModel,
  onNavigate: (AppDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (currentDest != AppDestination.AGENT) {
    androidx.activity.compose.BackHandler {
      onNavigate(AppDestination.AGENT)
    }
  }
  when (currentDest) {
    AppDestination.AGENT -> AgentScreen(
      viewModel = agentViewModel,
      onNavigateToModels = { onNavigate(AppDestination.MODELS) },
      onNavigateToTools = { onNavigate(AppDestination.TOOLS) },
      onNavigateToSettings = { onNavigate(AppDestination.SETTINGS) },
      modifier = modifier,
    )
    AppDestination.MODELS -> ModelsScreen(
      viewModel = modelsViewModel,
      modifier = modifier,
    )
    AppDestination.TOOLS -> ToolsScreen(
      viewModel = toolsViewModel,
      modifier = modifier,
    )
    AppDestination.SETTINGS -> SettingsScreen(
      viewModel = settingsViewModel,
      modifier = modifier,
    )
  }
}
