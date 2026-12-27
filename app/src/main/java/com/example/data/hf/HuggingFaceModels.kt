package com.example.data.hf

data class HfModelSummary(
  val id: String, // e.g. "litert-community/Qwen3-0.6B"
  val author: String,
  val name: String,
  val downloads: Long,
  val likes: Int,
  val tags: List<String>,
  val pipelineTag: String?,
  val isGated: Boolean,
  val lastModified: String?,
  val recommendedNote: String? = null,
)

data class HfRepoFile(
  val repoId: String,
  val path: String, // e.g. "Qwen3-0.6B.litertlm"
  val sizeBytes: Long,
  val format: String, // "litertlm", "task", "gguf", "other"
  val isNativeSupported: Boolean, // true for standard CPU/GPU .litertlm
  val compatibilityNote: String,
  val quantization: String,
  val downloadUrl: String,
)

data class DownloadProgress(
  val modelId: String,
  val repoId: String,
  val fileName: String,
  val bytesDownloaded: Long,
  val totalBytes: Long,
  val speedBytesPerSec: Long,
  val status: DownloadStatus,
  val errorMessage: String? = null,
)

enum class DownloadStatus {
  CONNECTING,
  DOWNLOADING,
  VERIFYING,
  COMPLETED,
  CANCELLED,
  FAILED,
}

data class HfTokenCheckResult(
  val valid: Boolean,
  val accountName: String? = null,
  val message: String,
)

object Formatters {
  fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIdx = 0
    while (value >= 1024.0 && unitIdx < units.lastIndex) {
      value /= 1024.0
      unitIdx++
    }
    return if (unitIdx == 0) {
      "${value.toLong()} B"
    } else if (value >= 100) {
      String.format("%.0f %s", value, units[unitIdx])
    } else {
      String.format("%.1f %s", value, units[unitIdx])
    }
  }

  fun formatCount(count: Long): String {
    return when {
      count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
      count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
      else -> count.toString()
    }
  }

  fun formatDuration(ms: Long): String {
    return when {
      ms < 1000L -> "${ms}ms"
      ms < 60_000L -> String.format("%.1fs", ms / 1000.0)
      else -> {
        val mins = ms / 60_000L
        val secs = (ms % 60_000L) / 1000L
        "${mins}m ${secs}s"
      }
    }
  }

  fun inferQuantization(fileName: String): String {
    val lower = fileName.lowercase()
    return when {
      lower.contains("q4_k_m") -> "Q4_K_M"
      lower.contains("q4_k_s") -> "Q4_K_S"
      lower.contains("q8_0") -> "Q8_0"
      lower.contains("int4") || lower.contains("wi4") || lower.contains("_q4") -> "INT4"
      lower.contains("int8") || lower.contains("wi8") || lower.contains("_q8") -> "INT8"
      lower.contains("fp16") || lower.contains("f16") -> "FP16"
      lower.contains("dynamic") -> "DYNAMIC"
      lower.endsWith(".litertlm") -> "LITERT-LM"
      lower.endsWith(".task") -> "TASK"
      else -> "AUTO"
    }
  }

  fun sanitizeFileName(raw: String): String {
    val base = raw.substringAfterLast('/').substringAfterLast('\\')
    return base.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "model.litertlm" }
  }
}
