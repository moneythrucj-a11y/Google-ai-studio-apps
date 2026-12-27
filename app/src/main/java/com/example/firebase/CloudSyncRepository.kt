package com.example.firebase

import android.content.Context
import com.example.R
import com.example.data.local.AgentSessionEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.CustomToolEntity
import com.example.data.local.LocalForgeDatabase
import com.example.data.local.LocalNoteEntity
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
private val VALID_TOOL_NAME_REGEX = Regex("^[a-z0-9_]+$")

class CloudSyncRepository(private val db: FirebaseFirestore) {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private val auth = Firebase.auth

  private fun requireUserId(): String {
    return auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Cloud Firestore.")
  }

  private fun sanitizeDocId(raw: String, fallbackPrefix: String): String {
    val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").trim('_').take(120)
    return if (cleaned.isNotBlank() && VALID_ID_REGEX.matches(cleaned)) {
      cleaned
    } else {
      "${fallbackPrefix}_${kotlin.math.abs(raw.hashCode())}"
    }
  }

  private fun userDoc(uid: String) = db.collection("users").document(uid)

  suspend fun upsertUserProfile(user: FirebaseUser): Result<Unit> {
    val docPath = "users/${user.uid}"
    return try {
      val uid = requireUserId()
      require(uid == user.uid) { "Authenticated user mismatch." }
      val ref = userDoc(uid)
      val snap = ref.get().await()
      val base = mapOf(
        "displayName" to user.displayName?.take(120),
        "email" to user.email?.take(254),
        "photoUrl" to user.photoUrl?.toString()?.take(500),
        "updatedAt" to FieldValue.serverTimestamp(),
      ).filterValues { it != null }

      if (snap.exists()) {
        ref.update(base).await()
      } else {
        ref.set(base + ("createdAt" to FieldValue.serverTimestamp())).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docPath)
      Result.failure(e)
    }
  }

  fun observeSessions(): Flow<List<CloudAgentSession>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/sessions"
    emitAll(
      userDoc(uid).collection("sessions")
        .snapshots()
        .map { snap ->
          snap.toObjects(CloudAgentSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }
        .catch { error ->
          val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          val toLog = firestoreError ?: (error as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw error
        }
    )
  }

  fun observeNotes(): Flow<List<CloudNote>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/notes"
    emitAll(
      userDoc(uid).collection("notes")
        .snapshots()
        .map { snap ->
          snap.toObjects(CloudNote::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }
        .catch { error ->
          val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          val toLog = firestoreError ?: (error as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw error
        }
    )
  }

  fun observeCustomTools(): Flow<List<CloudCustomTool>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/custom_tools"
    emitAll(
      userDoc(uid).collection("custom_tools")
        .snapshots()
        .map { snap ->
          snap.toObjects(CloudCustomTool::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }
        .catch { error ->
          val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          val toLog = firestoreError ?: (error as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw error
        }
    )
  }

  suspend fun pushSession(session: AgentSessionEntity): Result<Unit> {
    val sid = sanitizeDocId(session.id, "sess")
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sid"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("sessions").document(sid)
      docPath = ref.path
      val title = session.title.trim().ifBlank { "New Agent Run" }.take(120)
      val payload = mapOf(
        "title" to title,
        "modelId" to session.modelId?.take(160),
        "updatedAt" to FieldValue.serverTimestamp(),
      ).filterValues { it != null }

      val snap = ref.get().await()
      if (snap.exists()) {
        ref.update(payload).await()
      } else {
        ref.set(payload + ("createdAt" to FieldValue.serverTimestamp())).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docPath)
      Result.failure(e)
    }
  }

  suspend fun deleteSession(sessionId: String): Result<Unit> {
    val sid = sanitizeDocId(sessionId, "sess")
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sid"
    return try {
      val uid = requireUserId()
      val sessionRef = userDoc(uid).collection("sessions").document(sid)
      docPath = sessionRef.path
      val messagesSnap = sessionRef.collection("messages").get().await()
      for (doc in messagesSnap.documents) {
        doc.reference.delete().await()
      }
      sessionRef.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, docPath)
      Result.failure(e)
    }
  }

  suspend fun pushMessage(message: ChatMessageEntity): Result<Unit> {
    val sid = sanitizeDocId(message.sessionId, "sess")
    val mid = sanitizeDocId(message.id, "msg")
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sid/messages/$mid"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("sessions").document(sid).collection("messages").document(mid)
      docPath = ref.path
      val role = message.role.lowercase().let { if (it in setOf("user", "assistant", "system")) it else "assistant" }
      val common = mapOf(
        "content" to message.content.take(50000),
        "traceJson" to message.traceJson.take(50000),
        "tokensPerSec" to message.tokensPerSec.coerceAtLeast(0.0),
        "durationMs" to message.durationMs.coerceAtLeast(0L),
        "modelName" to message.modelName?.take(160),
        "backend" to message.backend?.take(120),
        "hasError" to message.isError,
      ).filterValues { it != null }

      val snap = ref.get().await()
      if (snap.exists()) {
        ref.update(common).await()
      } else {
        ref.set(
          common + mapOf(
            "sessionId" to sid,
            "role" to role,
            "createdAt" to FieldValue.serverTimestamp(),
          )
        ).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docPath)
      Result.failure(e)
    }
  }

  suspend fun pushNote(note: LocalNoteEntity): Result<Unit> {
    val nid = "note_${note.id}"
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/notes/$nid"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("notes").document(nid)
      docPath = ref.path
      val payload = mapOf(
        "title" to note.title.trim().ifBlank { "Untitled Note" }.take(200),
        "content" to note.content.take(60000),
        "tags" to note.tags.take(500),
        "updatedAt" to FieldValue.serverTimestamp(),
      )
      val snap = ref.get().await()
      if (snap.exists()) {
        ref.update(payload).await()
      } else {
        ref.set(payload + ("createdAt" to FieldValue.serverTimestamp())).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docPath)
      Result.failure(e)
    }
  }

  suspend fun deleteNote(noteId: Long): Result<Unit> {
    val nid = "note_$noteId"
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/notes/$nid"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("notes").document(nid)
      docPath = ref.path
      ref.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, docPath)
      Result.failure(e)
    }
  }

  suspend fun pushCustomTool(tool: CustomToolEntity): Result<Unit> {
    val cleanName = tool.name.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(64)
    val tid = sanitizeDocId(cleanName, "tool")
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/custom_tools/$tid"
    return try {
      val uid = requireUserId()
      require(cleanName.isNotBlank() && VALID_TOOL_NAME_REGEX.matches(cleanName)) {
        "Tool name must be lowercase snake_case."
      }
      val mode = tool.executionMode.let { if (it in setOf("HTTP_GET", "HTTP_POST", "TEMPLATE")) it else "TEMPLATE" }
      val ref = userDoc(uid).collection("custom_tools").document(tid)
      docPath = ref.path
      val mutablePayload = mapOf(
        "description" to tool.description.trim().ifBlank { "Custom tool" }.take(500),
        "category" to tool.category.trim().ifBlank { "Custom" }.take(64),
        "parametersJson" to tool.parametersJson.take(16000),
        "executionMode" to mode,
        "endpointUrl" to tool.endpointUrl.takeIf { it.isNotBlank() }?.take(1000),
        "outputTemplate" to tool.outputTemplate.takeIf { it.isNotBlank() }?.take(8000),
        "enabled" to tool.isEnabled,
        "updatedAt" to FieldValue.serverTimestamp(),
      ).filterValues { it != null }

      val snap = ref.get().await()
      if (snap.exists()) {
        ref.update(mutablePayload).await()
      } else {
        ref.set(
          mutablePayload + mapOf(
            "name" to cleanName,
            "createdAt" to FieldValue.serverTimestamp(),
          )
        ).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docPath)
      Result.failure(e)
    }
  }

  suspend fun deleteCustomTool(toolName: String): Result<Unit> {
    val cleanName = toolName.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(64)
    val tid = sanitizeDocId(cleanName, "tool")
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/custom_tools/$tid"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("custom_tools").document(tid)
      docPath = ref.path
      ref.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, docPath)
      Result.failure(e)
    }
  }

  suspend fun syncAllWithLocal(localDb: LocalForgeDatabase): Result<CloudSyncSummary> {
    val user = auth.currentUser
      ?: return Result.failure(IllegalStateException("Sign in with Google to sync with Cloud Firestore."))
    val uid = user.uid
    var currentPath = "users/$uid"
    return try {
      upsertUserProfile(user).getOrThrow()

      val chatDao = localDb.agentChatDao()
      val noteDao = localDb.localNoteDao()
      val toolDao = localDb.toolRegistryDao()

      var sessionsCount = 0
      var messagesCount = 0
      var notesCount = 0
      var toolsCount = 0

      // 1. Push local sessions & messages
      val localSessions = chatDao.getAllSessions()
      for (s in localSessions) {
        pushSession(s).getOrThrow()
        sessionsCount++
        val msgs = chatDao.getMessages(s.id)
        for (m in msgs) {
          pushMessage(m).getOrThrow()
          messagesCount++
        }
      }

      // 2. Pull cloud sessions & messages into local Room
      currentPath = "users/$uid/sessions"
      val cloudSessions = userDoc(uid).collection("sessions").get().await()
        .toObjects(CloudAgentSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      for (cs in cloudSessions) {
        if (cs.id.isBlank()) continue
        val cloudUpdated = cs.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
        val cloudCreated = cs.createdAt?.toDate()?.time ?: cloudUpdated
        val existing = chatDao.getSession(cs.id)
        if (existing == null || cloudUpdated > existing.updatedAt) {
          chatDao.upsertSession(
            AgentSessionEntity(
              id = cs.id,
              title = cs.title.ifBlank { "Agent Session" },
              modelId = cs.modelId,
              createdAt = cloudCreated,
              updatedAt = cloudUpdated,
            )
          )
        }
        val msgsSnap = userDoc(uid).collection("sessions").document(cs.id).collection("messages").get().await()
        val cloudMsgs = msgsSnap.toObjects(CloudChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        for (cm in cloudMsgs) {
          if (cm.id.isBlank()) continue
          chatDao.upsertMessage(
            ChatMessageEntity(
              id = cm.id,
              sessionId = cs.id,
              role = cm.role,
              content = cm.content,
              traceJson = cm.traceJson ?: "[]",
              tokensPerSec = cm.tokensPerSec ?: 0.0,
              durationMs = cm.durationMs ?: 0L,
              modelName = cm.modelName,
              backend = cm.backend,
              isError = cm.hasError,
              createdAt = cm.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
            )
          )
        }
      }
      sessionsCount = maxOf(sessionsCount, cloudSessions.size)

      // 3. Push local notes & pull cloud notes
      val localNotes = noteDao.getAll()
      for (note in localNotes) {
        pushNote(note).getOrThrow()
        notesCount++
      }
      currentPath = "users/$uid/notes"
      val cloudNotes = userDoc(uid).collection("notes").get().await()
        .toObjects(CloudNote::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      val localNoteTitles = localNotes.map { it.title }.toSet()
      for (cn in cloudNotes) {
        val numericId = cn.id.removePrefix("note_").toLongOrNull()
        val existsLocally = localNotes.any { it.id == numericId } || cn.title in localNoteTitles
        if (!existsLocally && cn.title.isNotBlank()) {
          noteDao.insert(
            LocalNoteEntity(
              id = numericId ?: 0L,
              title = cn.title,
              content = cn.content,
              tags = cn.tags.orEmpty(),
              updatedAt = cn.updatedAt?.toDate()?.time ?: System.currentTimeMillis(),
            )
          )
        }
      }
      notesCount = maxOf(notesCount, cloudNotes.size)

      // 4. Push local custom tools & pull cloud custom tools
      val localTools = toolDao.getCustomTools()
      for (t in localTools) {
        pushCustomTool(t).getOrThrow()
        toolsCount++
      }
      currentPath = "users/$uid/custom_tools"
      val cloudTools = userDoc(uid).collection("custom_tools").get().await()
        .toObjects(CloudCustomTool::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      for (ct in cloudTools) {
        if (ct.name.isBlank()) continue
        val cloudUpdated = ct.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
        val existingTool = localTools.find { it.name == ct.name }
        if (existingTool == null || cloudUpdated > existingTool.createdAt) {
          toolDao.upsertCustomTool(
            CustomToolEntity(
              name = ct.name,
              description = ct.description,
              category = ct.category,
              parametersJson = ct.parametersJson,
              executionMode = ct.executionMode,
              endpointUrl = ct.endpointUrl.orEmpty(),
              outputTemplate = ct.outputTemplate.orEmpty(),
              isEnabled = ct.enabled,
              createdAt = ct.createdAt?.toDate()?.time ?: cloudUpdated,
            )
          )
        }
      }
      toolsCount = maxOf(toolsCount, cloudTools.size)

      Result.success(
        CloudSyncSummary(
          sessionsSynced = sessionsCount,
          messagesSynced = messagesCount,
          notesSynced = notesCount,
          toolsSynced = toolsCount,
          lastSyncedAtMs = System.currentTimeMillis(),
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, currentPath)
      Result.failure(e)
    }
  }
}
