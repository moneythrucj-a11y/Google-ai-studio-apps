package com.example.firebase

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudUserProfile(
  @DocumentId val id: String = "",
  val displayName: String? = null,
  val email: String? = null,
  val photoUrl: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class CloudAgentSession(
  @DocumentId val id: String = "",
  val title: String = "",
  val modelId: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class CloudChatMessage(
  @DocumentId val id: String = "",
  val sessionId: String = "",
  val role: String = "user",
  val content: String = "",
  val traceJson: String? = "[]",
  val tokensPerSec: Double? = 0.0,
  val durationMs: Long? = 0L,
  val modelName: String? = null,
  val backend: String? = null,
  val hasError: Boolean = false,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class CloudNote(
  @DocumentId val id: String = "",
  val title: String = "",
  val content: String = "",
  val tags: String? = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class CloudCustomTool(
  @DocumentId val id: String = "",
  val name: String = "",
  val description: String = "",
  val category: String = "Custom",
  val parametersJson: String = "[]",
  val executionMode: String = "TEMPLATE",
  val endpointUrl: String? = null,
  val outputTemplate: String? = null,
  val enabled: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

data class CloudSyncSummary(
  val sessionsSynced: Int = 0,
  val messagesSynced: Int = 0,
  val notesSynced: Int = 0,
  val toolsSynced: Int = 0,
  val lastSyncedAtMs: Long = 0L,
)
