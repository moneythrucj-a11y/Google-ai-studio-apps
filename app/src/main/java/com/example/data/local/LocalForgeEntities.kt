package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "downloaded_models")
data class DownloadedModelEntity(
  @PrimaryKey val id: String, // "$repoId::$fileName"
  val repoId: String,
  val fileName: String,
  val displayName: String,
  val localPath: String,
  val expectedBytes: Long,
  val actualBytes: Long,
  val quantization: String,
  val format: String, // "litertlm", "task", "gguf"
  val status: String, // "READY", "IMPORTED", "MISSING", "CORRUPT"
  val preferredBackend: String, // "CPU" or "GPU"
  val addedAt: Long = System.currentTimeMillis(),
  val lastLoadedAt: Long = 0L,
)

@Entity(tableName = "agent_sessions")
data class AgentSessionEntity(
  @PrimaryKey val id: String,
  val title: String,
  val modelId: String?,
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "chat_messages",
  foreignKeys = [
    ForeignKey(
      entity = AgentSessionEntity::class,
      parentColumns = ["id"],
      childColumns = ["sessionId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [Index("sessionId")],
)
data class ChatMessageEntity(
  @PrimaryKey val id: String,
  val sessionId: String,
  val role: String, // "user", "assistant", "system"
  val content: String,
  val traceJson: String = "[]", // Serialized list of ToolTraceStep
  val tokensPerSec: Double = 0.0,
  val durationMs: Long = 0L,
  val modelName: String? = null,
  val backend: String? = null,
  val isError: Boolean = false,
  val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "custom_tools")
data class CustomToolEntity(
  @PrimaryKey val name: String, // snake_case unique name
  val description: String,
  val category: String,
  val parametersJson: String, // JSON array of ToolParamSpec
  val executionMode: String, // "HTTP_GET", "HTTP_POST", "TEMPLATE"
  val endpointUrl: String = "",
  val outputTemplate: String = "",
  val isEnabled: Boolean = true,
  val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "tool_settings")
data class ToolToggleEntity(
  @PrimaryKey val toolName: String,
  val isEnabled: Boolean,
)

@Entity(tableName = "tool_execution_logs")
data class ToolExecutionLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val sessionId: String?,
  val toolName: String,
  val argumentsJson: String,
  val resultJson: String,
  val isSuccess: Boolean,
  val durationMs: Long,
  val source: String, // "AGENT" or "SANDBOX"
  val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "local_notes")
data class LocalNoteEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val title: String,
  val content: String,
  val tags: String = "",
  val updatedAt: Long = System.currentTimeMillis(),
)
