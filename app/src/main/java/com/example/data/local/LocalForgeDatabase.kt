package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    DownloadedModelEntity::class,
    AgentSessionEntity::class,
    ChatMessageEntity::class,
    CustomToolEntity::class,
    ToolToggleEntity::class,
    ToolExecutionLogEntity::class,
    LocalNoteEntity::class,
  ],
  version = 1,
  exportSchema = false,
)
abstract class LocalForgeDatabase : RoomDatabase() {
  abstract fun downloadedModelDao(): DownloadedModelDao
  abstract fun agentChatDao(): AgentChatDao
  abstract fun toolRegistryDao(): ToolRegistryDao
  abstract fun toolLogDao(): ToolLogDao
  abstract fun localNoteDao(): LocalNoteDao

  companion object {
    @Volatile
    private var instance: LocalForgeDatabase? = null

    fun getInstance(context: Context): LocalForgeDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          LocalForgeDatabase::class.java,
          "localforge_harness.db",
        )
          .fallbackToDestructiveMigration(dropAllTables = true)
          .build()
          .also { instance = it }
      }
    }
  }
}
