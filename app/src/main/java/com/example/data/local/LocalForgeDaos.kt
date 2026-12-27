package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadedModelDao {
  @Query("SELECT * FROM downloaded_models ORDER BY lastLoadedAt DESC, addedAt DESC")
  fun observeAll(): Flow<List<DownloadedModelEntity>>

  @Query("SELECT * FROM downloaded_models")
  suspend fun getAll(): List<DownloadedModelEntity>

  @Query("SELECT * FROM downloaded_models WHERE id = :id LIMIT 1")
  suspend fun getById(id: String): DownloadedModelEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(model: DownloadedModelEntity)

  @Query("UPDATE downloaded_models SET lastLoadedAt = :ts, preferredBackend = :backend WHERE id = :id")
  suspend fun markLoaded(id: String, backend: String, ts: Long = System.currentTimeMillis())

  @Query("UPDATE downloaded_models SET status = :status WHERE id = :id")
  suspend fun updateStatus(id: String, status: String)

  @Query("DELETE FROM downloaded_models WHERE id = :id")
  suspend fun deleteById(id: String)
}

@Dao
interface AgentChatDao {
  @Query("SELECT * FROM agent_sessions ORDER BY updatedAt DESC")
  fun observeSessions(): Flow<List<AgentSessionEntity>>

  @Query("SELECT * FROM agent_sessions ORDER BY updatedAt DESC")
  suspend fun getAllSessions(): List<AgentSessionEntity>

  @Query("SELECT * FROM agent_sessions WHERE id = :id LIMIT 1")
  suspend fun getSession(id: String): AgentSessionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertSession(session: AgentSessionEntity)

  @Query("UPDATE agent_sessions SET title = :title, updatedAt = :ts WHERE id = :id")
  suspend fun updateSessionTitle(id: String, title: String, ts: Long = System.currentTimeMillis())

  @Query("UPDATE agent_sessions SET updatedAt = :ts WHERE id = :id")
  suspend fun touchSession(id: String, ts: Long = System.currentTimeMillis())

  @Query("DELETE FROM agent_sessions WHERE id = :id")
  suspend fun deleteSession(id: String)

  @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
  fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

  @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
  suspend fun getMessages(sessionId: String): List<ChatMessageEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMessage(message: ChatMessageEntity)

  @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
  suspend fun clearSessionMessages(sessionId: String)
}

@Dao
interface ToolRegistryDao {
  @Query("SELECT * FROM custom_tools ORDER BY createdAt DESC")
  fun observeCustomTools(): Flow<List<CustomToolEntity>>

  @Query("SELECT * FROM custom_tools")
  suspend fun getCustomTools(): List<CustomToolEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertCustomTool(tool: CustomToolEntity)

  @Update
  suspend fun updateCustomTool(tool: CustomToolEntity)

  @Query("DELETE FROM custom_tools WHERE name = :name")
  suspend fun deleteCustomTool(name: String)

  @Query("SELECT * FROM tool_settings")
  fun observeToolToggles(): Flow<List<ToolToggleEntity>>

  @Query("SELECT * FROM tool_settings")
  suspend fun getToolToggles(): List<ToolToggleEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun setToolToggle(toggle: ToolToggleEntity)
}

@Dao
interface ToolLogDao {
  @Query("SELECT * FROM tool_execution_logs ORDER BY createdAt DESC LIMIT 200")
  fun observeRecentLogs(): Flow<List<ToolExecutionLogEntity>>

  @Insert
  suspend fun insert(log: ToolExecutionLogEntity)

  @Query("DELETE FROM tool_execution_logs")
  suspend fun clearAll()
}

@Dao
interface LocalNoteDao {
  @Query("SELECT * FROM local_notes ORDER BY updatedAt DESC")
  fun observeNotes(): Flow<List<LocalNoteEntity>>

  @Query("SELECT * FROM local_notes ORDER BY updatedAt DESC")
  suspend fun getAll(): List<LocalNoteEntity>

  @Query("SELECT * FROM local_notes WHERE title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
  suspend fun search(query: String): List<LocalNoteEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(note: LocalNoteEntity): Long

  @Query("DELETE FROM local_notes WHERE id = :id")
  suspend fun deleteById(id: Long)
}
