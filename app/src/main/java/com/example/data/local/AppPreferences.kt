package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.engine.CloudProvider
import com.example.engine.ExecutionMode
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.localForgeDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "localforge_prefs"
)

data class HarnessSettings(
  val defaultBackend: String = "CPU",
  val temperature: Double = 0.25,
  val topK: Int = 20,
  val topP: Double = 0.9,
  val maxToolSteps: Int = 4,
  val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
  val hfToken: String = "",
  val themeMode: ThemeMode = ThemeMode.DARK,
  val autoLoadLastModel: Boolean = false,
  val activeModelId: String = "",
  // Hybrid & Free Cloud API options
  val executionMode: ExecutionMode = ExecutionMode.HYBRID,
  val cloudProvider: CloudProvider = CloudProvider.GEMINI_FIREBASE,
  val cloudModelId: String = CloudProvider.GEMINI_FIREBASE.defaultModel,
  val customCloudBaseUrl: String = CloudProvider.CUSTOM_OPENAI.baseUrl,
  val openRouterApiKey: String = "",
  val groqApiKey: String = "",
  val customCloudApiKey: String = "",
  val fallbackToCloudOnError: Boolean = true,
) {
  fun activeCloudApiKey(): String = when (cloudProvider) {
    CloudProvider.GEMINI_FIREBASE -> ""
    CloudProvider.OPENROUTER -> openRouterApiKey
    CloudProvider.GROQ -> groqApiKey
    CloudProvider.HUGGINGFACE_ROUTER -> hfToken
    CloudProvider.CUSTOM_OPENAI -> customCloudApiKey
  }

  fun isCloudConfigured(): Boolean {
    return when {
      cloudProvider == CloudProvider.GEMINI_FIREBASE -> true
      cloudProvider.requiresKey -> activeCloudApiKey().isNotBlank()
      else -> customCloudBaseUrl.startsWith("https://")
    }
  }

  companion object {
    const val DEFAULT_SYSTEM_PROMPT =
      "You are LocalForge, a concise, accurate AI agent with local device tools. " +
        "When you need real data, math, device info, notes, or transformations, invoke a tool. " +
        "If native tool calling is unavailable, use the XML format:\n" +
        "<tool_call>{\"name\":\"tool_name\",\"arguments\":{...}}</tool_call>\n" +
        "Wait for tool observations before answering. Never guess calculations or live data."
  }
}

class AppPreferencesRepository(private val context: Context) {
  private object Keys {
    val BACKEND = stringPreferencesKey("default_backend")
    val TEMPERATURE = doublePreferencesKey("temperature")
    val TOP_K = intPreferencesKey("top_k")
    val TOP_P = doublePreferencesKey("top_p")
    val MAX_TOOL_STEPS = intPreferencesKey("max_tool_steps")
    val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
    val HF_TOKEN = stringPreferencesKey("hf_token")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val AUTO_LOAD = booleanPreferencesKey("auto_load_last_model")
    val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
    val EXECUTION_MODE = stringPreferencesKey("execution_mode")
    val CLOUD_PROVIDER = stringPreferencesKey("cloud_provider")
    val CLOUD_MODEL_ID = stringPreferencesKey("cloud_model_id")
    val CUSTOM_CLOUD_BASE_URL = stringPreferencesKey("custom_cloud_base_url")
    val OPENROUTER_API_KEY = stringPreferencesKey("openrouter_api_key")
    val GROQ_API_KEY = stringPreferencesKey("groq_api_key")
    val CUSTOM_CLOUD_API_KEY = stringPreferencesKey("custom_cloud_api_key")
    val FALLBACK_TO_CLOUD = booleanPreferencesKey("fallback_to_cloud_on_error")
  }

  val settingsFlow: Flow<HarnessSettings> = context.localForgeDataStore.data.map { prefs ->
    val provider = runCatching {
      CloudProvider.valueOf(prefs[Keys.CLOUD_PROVIDER] ?: CloudProvider.GEMINI_FIREBASE.name)
    }.getOrDefault(CloudProvider.GEMINI_FIREBASE)

    HarnessSettings(
      defaultBackend = prefs[Keys.BACKEND] ?: "CPU",
      temperature = prefs[Keys.TEMPERATURE] ?: 0.25,
      topK = prefs[Keys.TOP_K] ?: 20,
      topP = prefs[Keys.TOP_P] ?: 0.9,
      maxToolSteps = prefs[Keys.MAX_TOOL_STEPS] ?: 4,
      systemPrompt = prefs[Keys.SYSTEM_PROMPT] ?: HarnessSettings.DEFAULT_SYSTEM_PROMPT,
      hfToken = prefs[Keys.HF_TOKEN] ?: "",
      themeMode = runCatching {
        ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
      }.getOrDefault(ThemeMode.DARK),
      autoLoadLastModel = prefs[Keys.AUTO_LOAD] ?: false,
      activeModelId = prefs[Keys.ACTIVE_MODEL_ID] ?: "",
      executionMode = runCatching {
        ExecutionMode.valueOf(prefs[Keys.EXECUTION_MODE] ?: ExecutionMode.HYBRID.name)
      }.getOrDefault(ExecutionMode.HYBRID),
      cloudProvider = provider,
      cloudModelId = prefs[Keys.CLOUD_MODEL_ID] ?: provider.defaultModel,
      customCloudBaseUrl = prefs[Keys.CUSTOM_CLOUD_BASE_URL] ?: CloudProvider.CUSTOM_OPENAI.baseUrl,
      openRouterApiKey = prefs[Keys.OPENROUTER_API_KEY] ?: "",
      groqApiKey = prefs[Keys.GROQ_API_KEY] ?: "",
      customCloudApiKey = prefs[Keys.CUSTOM_CLOUD_API_KEY] ?: "",
      fallbackToCloudOnError = prefs[Keys.FALLBACK_TO_CLOUD] ?: true,
    )
  }

  suspend fun getCurrent(): HarnessSettings = settingsFlow.first()

  suspend fun updateBackend(backend: String) {
    context.localForgeDataStore.edit { it[Keys.BACKEND] = if (backend == "GPU") "GPU" else "CPU" }
  }

  suspend fun updateSampling(temperature: Double, topK: Int, topP: Double) {
    context.localForgeDataStore.edit {
      it[Keys.TEMPERATURE] = temperature.coerceIn(0.0, 1.5)
      it[Keys.TOP_K] = topK.coerceIn(1, 100)
      it[Keys.TOP_P] = topP.coerceIn(0.1, 1.0)
    }
  }

  suspend fun updateMaxToolSteps(steps: Int) {
    context.localForgeDataStore.edit { it[Keys.MAX_TOOL_STEPS] = steps.coerceIn(1, 10) }
  }

  suspend fun updateSystemPrompt(prompt: String) {
    context.localForgeDataStore.edit {
      it[Keys.SYSTEM_PROMPT] = prompt.ifBlank { HarnessSettings.DEFAULT_SYSTEM_PROMPT }
    }
  }

  suspend fun updateHfToken(token: String) {
    context.localForgeDataStore.edit { it[Keys.HF_TOKEN] = token.trim() }
  }

  suspend fun updateThemeMode(mode: ThemeMode) {
    context.localForgeDataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun updateActiveModelId(id: String) {
    context.localForgeDataStore.edit { it[Keys.ACTIVE_MODEL_ID] = id }
  }

  suspend fun updateExecutionMode(mode: ExecutionMode) {
    context.localForgeDataStore.edit { it[Keys.EXECUTION_MODE] = mode.name }
  }

  suspend fun updateCloudProvider(provider: CloudProvider, resetModelToDefault: Boolean = true) {
    context.localForgeDataStore.edit {
      it[Keys.CLOUD_PROVIDER] = provider.name
      if (resetModelToDefault) {
        it[Keys.CLOUD_MODEL_ID] = provider.defaultModel
      }
    }
  }

  suspend fun updateCloudModelId(modelId: String) {
    context.localForgeDataStore.edit { it[Keys.CLOUD_MODEL_ID] = modelId.trim() }
  }

  suspend fun updateCustomCloudBaseUrl(baseUrl: String) {
    context.localForgeDataStore.edit { it[Keys.CUSTOM_CLOUD_BASE_URL] = baseUrl.trim() }
  }

  suspend fun updateCloudApiKey(provider: CloudProvider, key: String) {
    val trimmed = key.trim()
    context.localForgeDataStore.edit {
      when (provider) {
        CloudProvider.GEMINI_FIREBASE -> Unit
        CloudProvider.OPENROUTER -> it[Keys.OPENROUTER_API_KEY] = trimmed
        CloudProvider.GROQ -> it[Keys.GROQ_API_KEY] = trimmed
        CloudProvider.HUGGINGFACE_ROUTER -> it[Keys.HF_TOKEN] = trimmed
        CloudProvider.CUSTOM_OPENAI -> it[Keys.CUSTOM_CLOUD_API_KEY] = trimmed
      }
    }
  }

  suspend fun updateFallbackToCloud(enabled: Boolean) {
    context.localForgeDataStore.edit { it[Keys.FALLBACK_TO_CLOUD] = enabled }
  }
}
