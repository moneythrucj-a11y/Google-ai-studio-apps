package com.example.engine

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.data.local.DownloadedModelEntity
import com.example.data.local.HarnessSettings
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class RuntimePhase {
  UNLOADED,
  LOADING,
  READY,
  GENERATING,
  ERROR,
}

data class RuntimeStatus(
  val phase: RuntimePhase = RuntimePhase.UNLOADED,
  val modelId: String? = null,
  val modelName: String? = null,
  val modelPath: String? = null,
  val backend: String = "CPU",
  val lastLoadDurationMs: Long = 0L,
  val fallbackNotice: String? = null,
  val errorMessage: String? = null,
)

/**
 * Single-owner background manager for Google AI Edge LiteRT-LM (0.18.0).
 * Strictly enforces:
 * - All Engine/Conversation calls run on one dedicated single-thread executor.
 * - Engine is stored only after initialize() returns successfully.
 * - cancelProcess() completes while busy before closing Conversation then Engine once.
 */
class LiteRtLmEngineManager(private val context: Context) {
  private val executor = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "litertlm-engine-thread").apply { isDaemon = true }
  }
  private val dispatcher = executor.asCoroutineDispatcher()
  private val scope = CoroutineScope(SupervisorJob() + dispatcher)
  private val mutex = Mutex()

  private var engine: Engine? = null
  private var conversation: Conversation? = null
  private var loadedModelId: String? = null
  private var loadedBackend: String = "CPU"
  @Volatile private var isStreaming = false
  @Volatile private var activeSystemPromptHash: Int = 0

  private val _status = MutableStateFlow(RuntimeStatus())
  val status: StateFlow<RuntimeStatus> = _status.asStateFlow()

  suspend fun loadModel(
    model: DownloadedModelEntity,
    backendName: String,
    systemPrompt: String,
    settings: HarnessSettings,
  ): Result<String> = withContext(dispatcher) {
    mutex.withLock {
      val requestedBackend = if (backendName == "GPU") "GPU" else "CPU"
      if (model.format != "litertlm") {
        val msg = "Model format '.${model.format}' is not directly supported by LiteRT-LM. Download or import a .litertlm file."
        _status.value = RuntimeStatus(phase = RuntimePhase.ERROR, errorMessage = msg)
        return@withLock Result.failure(IllegalArgumentException(msg))
      }

      val file = File(model.localPath)
      if (!file.exists() || file.length() == 0L) {
        val msg = "Model file missing on disk: ${model.fileName}"
        _status.value = RuntimeStatus(phase = RuntimePhase.ERROR, errorMessage = msg)
        return@withLock Result.failure(IllegalStateException(msg))
      }

      // Skip GPU delegate on emulators where WebGPU/Vulkan caps storage buffers at 128 MB
      // and /dev/dri/renderD* is absent, avoiding native validation errors and delegate stalls.
      var fallbackNotice: String? = null
      val candidateBackends: List<String> = if (requestedBackend == "GPU") {
        if (isLikelyEmulator()) {
          fallbackNotice = "Emulator GPU lacks large storage buffer support (128 MB cap) — loaded on CPU instead."
          Log.i(TAG, fallbackNotice)
          listOf("CPU")
        } else {
          listOf("GPU", "CPU")
        }
      } else {
        listOf("CPU")
      }

      // Skip reload if exact same model path & target backend are already initialized
      val primaryCandidate = candidateBackends.first()
      if (engine?.engineConfig?.modelPath == file.absolutePath && loadedBackend == primaryCandidate) {
        recreateConversationIfNeeded(systemPrompt, settings)
        return@withLock Result.success(loadedBackend)
      }

      // Pre-load liblitertlm_jni.so so LiteRT-LM's internal NativeLibraryLoader.isLoaded()
      // check finds nativeCheckLoaded() already registered without logging an E/ error.
      ensureNativeLibraryLoaded()

      releaseInternal()
      var lastError: Exception? = null

      for ((attemptIdx, backendToTry) in candidateBackends.withIndex()) {
        _status.value = RuntimeStatus(
          phase = RuntimePhase.LOADING,
          modelId = model.id,
          modelName = model.displayName,
          modelPath = file.absolutePath,
          backend = backendToTry,
        )
        val startMs = System.currentTimeMillis()
        try {
          val backendObj = if (backendToTry == "GPU") Backend.GPU() else Backend.CPU()
          val config = EngineConfig(
            modelPath = file.absolutePath,
            backend = backendObj,
            cacheDir = File(context.cacheDir, "litertlm_cache").apply { mkdirs() }.absolutePath,
          )
          val created = Engine(config)
          created.initialize()
          // Only assign after initialize() succeeds so close() is never called on failed init
          engine = created
          loadedModelId = model.id
          loadedBackend = backendToTry
          activeSystemPromptHash = systemPrompt.hashCode()
          conversation = created.createConversation(
            ConversationConfig(
              systemInstruction = Contents.of(systemPrompt),
              samplerConfig = SamplerConfig(
                topK = settings.topK,
                topP = settings.topP,
                temperature = settings.temperature,
              ),
            )
          )
          val elapsed = System.currentTimeMillis() - startMs
          if (attemptIdx > 0) {
            fallbackNotice = "GPU buffer limit or driver issue detected — automatically loaded on CPU."
          }
          _status.value = RuntimeStatus(
            phase = RuntimePhase.READY,
            modelId = model.id,
            modelName = model.displayName,
            modelPath = file.absolutePath,
            backend = backendToTry,
            lastLoadDurationMs = elapsed,
            fallbackNotice = fallbackNotice,
          )
          return@withLock Result.success(backendToTry)
        } catch (e: Exception) {
          lastError = e
          Log.w(TAG, "LiteRT-LM init failed on $backendToTry: ${e.message}")
          // Never call close() on an Engine whose initialize() threw; just clear state.
          engine = null
          conversation = null
          loadedModelId = null
          activeSystemPromptHash = 0
        }
      }

      val msg = lastError?.message ?: "Failed to initialize LiteRT-LM engine"
      _status.value = RuntimeStatus(
        phase = RuntimePhase.ERROR,
        modelName = model.displayName,
        backend = candidateBackends.last(),
        errorMessage = msg,
      )
      Result.failure(lastError ?: IllegalStateException(msg))
    }
  }

  private fun isLikelyEmulator(): Boolean {
    val fingerprint = Build.FINGERPRINT.lowercase()
    val model = Build.MODEL.lowercase()
    val product = Build.PRODUCT.lowercase()
    val hardware = Build.HARDWARE.lowercase()
    val manufacturer = Build.MANUFACTURER.lowercase()
    return fingerprint.startsWith("generic") ||
      fingerprint.contains("emulator") ||
      model.contains("emulator") ||
      model.contains("sdk_gphone") ||
      model.contains("android sdk built for") ||
      hardware.contains("goldfish") ||
      hardware.contains("ranchu") ||
      product.contains("sdk") ||
      product.contains("emulator") ||
      manufacturer.contains("genymotion")
  }

  companion object {
    private const val TAG = "LiteRtLmEngine"
    @Volatile private var nativeLibLoaded = false

    fun ensureNativeLibraryLoaded() {
      if (nativeLibLoaded) return
      synchronized(this) {
        if (nativeLibLoaded) return
        try {
          System.loadLibrary("litertlm_jni")
          nativeLibLoaded = true
        } catch (e: UnsatisfiedLinkError) {
          Log.w(TAG, "System.loadLibrary(litertlm_jni) deferred: ${e.message}")
        }
      }
    }
  }

  suspend fun resetConversation(systemPrompt: String, settings: HarnessSettings) = withContext(dispatcher) {
    mutex.withLock {
      val currentEngine = engine ?: return@withLock
      stopStreamingWait()
      conversation?.close()
      conversation = null
      activeSystemPromptHash = systemPrompt.hashCode()
      conversation = currentEngine.createConversation(
        ConversationConfig(
          systemInstruction = Contents.of(systemPrompt),
          samplerConfig = SamplerConfig(
            topK = settings.topK,
            topP = settings.topP,
            temperature = settings.temperature,
          ),
        )
      )
      _status.update { it.copy(phase = RuntimePhase.READY, errorMessage = null) }
    }
  }

  private fun recreateConversationIfNeeded(systemPrompt: String, settings: HarnessSettings) {
    val currentEngine = engine ?: return
    if (conversation != null && activeSystemPromptHash == systemPrompt.hashCode()) return
    conversation?.close()
    conversation = null
    activeSystemPromptHash = systemPrompt.hashCode()
    conversation = currentEngine.createConversation(
      ConversationConfig(
        systemInstruction = Contents.of(systemPrompt),
        samplerConfig = SamplerConfig(
          topK = settings.topK,
          topP = settings.topP,
          temperature = settings.temperature,
        ),
      )
    )
    _status.update { it.copy(phase = RuntimePhase.READY, errorMessage = null) }
  }

  /**
   * Streams one turn from the active LiteRT-LM conversation.
   * Must be invoked sequentially by the Agent Harness loop.
   */
  suspend fun generateTurn(
    prompt: String,
    systemPrompt: String,
    settings: HarnessSettings,
    onChunk: (String) -> Unit,
  ): String = withContext(dispatcher) {
    mutex.withLock {
      val eng = engine ?: error("No local model loaded. Load a .litertlm model first.")
      if (conversation == null || activeSystemPromptHash != systemPrompt.hashCode()) {
        recreateConversationIfNeeded(systemPrompt, settings)
      }
      val conv = conversation ?: eng.createConversation(
        ConversationConfig(
          systemInstruction = Contents.of(systemPrompt),
          samplerConfig = SamplerConfig(
            topK = settings.topK,
            topP = settings.topP,
            temperature = settings.temperature,
          ),
        )
      ).also { conversation = it }

      isStreaming = true
      _status.update { it.copy(phase = RuntimePhase.GENERATING, errorMessage = null) }
      val buffer = StringBuilder()
      try {
        conv.sendMessageAsync(prompt).collect { message ->
          val chunk = message.toString()
          buffer.append(chunk)
          onChunk(chunk)
        }
        buffer.toString()
      } catch (e: CancellationException) {
        runCatching { conv.cancelProcess() }
        throw e
      } finally {
        isStreaming = false
        if (engine != null) {
          _status.update { it.copy(phase = RuntimePhase.READY) }
        }
      }
    }
  }

  fun clearFallbackNotice() {
    _status.update { it.copy(fallbackNotice = null) }
  }

  fun cancelActiveGeneration() {
    if (isStreaming) {
      scope.runCatching {
        executor.execute {
          runCatching { conversation?.cancelProcess() }
        }
      }
    }
  }

  suspend fun unloadModel() = withContext(dispatcher) {
    mutex.withLock {
      releaseInternal()
    }
  }

  private suspend fun stopStreamingWait() {
    while (isStreaming) {
      runCatching { conversation?.cancelProcess() }
      delay(80)
    }
  }

  private suspend fun releaseInternal() {
    stopStreamingWait()
    runCatching { conversation?.close() }
    conversation = null
    runCatching { engine?.close() }
    engine = null
    loadedModelId = null
    activeSystemPromptHash = 0
    _status.value = RuntimeStatus(phase = RuntimePhase.UNLOADED)
  }

  fun clearEngineCache(): Long {
    val dir = File(context.cacheDir, "litertlm_cache")
    if (!dir.exists()) return 0L
    val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    dir.deleteRecursively()
    return bytes
  }
}
