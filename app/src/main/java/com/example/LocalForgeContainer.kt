package com.example

import android.content.Context
import com.example.data.hf.HuggingFaceRepository
import com.example.data.hf.ModelDownloadManager
import com.example.data.local.AppPreferencesRepository
import com.example.data.local.LocalForgeDatabase
import com.example.engine.CloudInferenceClient
import com.example.engine.GeminiAiClient
import com.example.engine.LiteRtLmEngineManager
import com.example.engine.ToolExecutor
import com.example.firebase.CloudSyncRepository

class LocalForgeContainer(context: Context) {
  private val appContext = context.applicationContext

  val database: LocalForgeDatabase by lazy { LocalForgeDatabase.getInstance(appContext) }
  val preferences: AppPreferencesRepository by lazy { AppPreferencesRepository(appContext) }
  val hfRepository: HuggingFaceRepository by lazy { HuggingFaceRepository() }
  val downloadManager: ModelDownloadManager by lazy {
    ModelDownloadManager(appContext, database.downloadedModelDao())
  }
  val toolExecutor: ToolExecutor by lazy {
    ToolExecutor(
      context = appContext,
      toolRegistryDao = database.toolRegistryDao(),
      toolLogDao = database.toolLogDao(),
      noteDao = database.localNoteDao(),
      agentChatDao = database.agentChatDao(),
    )
  }
  val engineManager: LiteRtLmEngineManager by lazy { LiteRtLmEngineManager(appContext) }
  val cloudClient: CloudInferenceClient by lazy { CloudInferenceClient() }
  val geminiClient: GeminiAiClient by lazy { GeminiAiClient() }
  val cloudSync: CloudSyncRepository by lazy { CloudSyncRepository(appContext) }
}
