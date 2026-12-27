package com.example.data.hf

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.data.local.DownloadedModelDao
import com.example.data.local.DownloadedModelEntity
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

class ModelDownloadManager(
  private val context: Context,
  private val modelDao: DownloadedModelDao,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

  val modelsDir: File
    get() = File(context.filesDir, "models").apply { mkdirs() }

  private val _activeDownloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
  val activeDownloads: StateFlow<Map<String, DownloadProgress>> = _activeDownloads.asStateFlow()

  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val activeCalls = ConcurrentHashMap<String, Call>()

  fun getFreeStorageBytes(): Long = runCatching {
    val stat = StatFs(context.filesDir.path)
    stat.availableBytes
  }.getOrDefault(0L)

  fun getUsedModelBytes(): Long = runCatching {
    modelsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
  }.getOrDefault(0L)

  fun startDownload(file: HfRepoFile, hfToken: String) {
    val modelId = "${file.repoId}::${file.path}"
    if (activeJobs[modelId]?.isActive == true) return

    val safeFileName = Formatters.sanitizeFileName(
      "${file.repoId.substringAfterLast('/')}__${file.path.substringAfterLast('/')}"
    )
    val targetFile = File(modelsDir, safeFileName)
    val partFile = File(modelsDir, "$safeFileName.part")

    _activeDownloads.update {
      it + (modelId to DownloadProgress(
        modelId = modelId,
        repoId = file.repoId,
        fileName = file.path,
        bytesDownloaded = 0L,
        totalBytes = file.sizeBytes,
        speedBytesPerSec = 0L,
        status = DownloadStatus.CONNECTING,
      ))
    }

    val job = scope.launch {
      try {
        require(file.downloadUrl.startsWith("https://huggingface.co/")) {
          "Refusing non-Hugging Face download URL"
        }
        val reqBuilder = Request.Builder()
          .url(file.downloadUrl)
          .header("User-Agent", "LocalForge-Android/1.0")
        if (hfToken.isNotBlank()) {
          reqBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
        }

        val call = httpClient.newCall(reqBuilder.build())
        activeCalls[modelId] = call

        call.execute().use { response ->
          if (!response.isSuccessful) {
            val hint = if (response.code == 401 || response.code == 403) {
              "Access denied. Add a Hugging Face token in Settings for gated models."
            } else {
              "Download failed (HTTP ${response.code})."
            }
            error(hint)
          }
          val body = response.body ?: error("Empty download stream")
          val totalBytes = if (file.sizeBytes > 0L) file.sizeBytes else body.contentLength()

          if (totalBytes > 0L) {
            val free = getFreeStorageBytes()
            if (free > 0L && totalBytes > free) {
              error("Not enough free space (${Formatters.formatBytes(totalBytes)} needed, ${Formatters.formatBytes(free)} free).")
            }
          }

          var downloaded = 0L
          var lastEmitTime = System.currentTimeMillis()
          var lastEmitBytes = 0L
          val buffer = ByteArray(64 * 1024)

          body.byteStream().use { input ->
            FileOutputStream(partFile).use { output ->
              while (true) {
                if (call.isCanceled()) throw CancellationException("Cancelled by user")
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                downloaded += read

                val now = System.currentTimeMillis()
                val elapsed = now - lastEmitTime
                if (elapsed >= 250L) {
                  val speed = ((downloaded - lastEmitBytes) * 1000L) / elapsed.coerceAtLeast(1L)
                  lastEmitTime = now
                  lastEmitBytes = downloaded
                  _activeDownloads.update {
                    it + (modelId to DownloadProgress(
                      modelId = modelId,
                      repoId = file.repoId,
                      fileName = file.path,
                      bytesDownloaded = downloaded,
                      totalBytes = totalBytes,
                      speedBytesPerSec = speed,
                      status = DownloadStatus.DOWNLOADING,
                    ))
                  }
                }
              }
              output.flush()
            }
          }

          _activeDownloads.update {
            it + (modelId to DownloadProgress(
              modelId = modelId,
              repoId = file.repoId,
              fileName = file.path,
              bytesDownloaded = downloaded,
              totalBytes = totalBytes,
              speedBytesPerSec = 0L,
              status = DownloadStatus.VERIFYING,
            ))
          }

          // Verify file size against model card / LFS size
          val actualBytes = partFile.length()
          if (file.sizeBytes > 0L && actualBytes != file.sizeBytes) {
            partFile.delete()
            error(
              "File size mismatch (got ${Formatters.formatBytes(actualBytes)}, expected ${Formatters.formatBytes(file.sizeBytes)}). Please retry."
            )
          }

          if (targetFile.exists()) targetFile.delete()
          if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
          }

          modelDao.upsert(
            DownloadedModelEntity(
              id = modelId,
              repoId = file.repoId,
              fileName = file.path.substringAfterLast('/'),
              displayName = "${file.repoId.substringAfterLast('/')} (${file.quantization})",
              localPath = targetFile.absolutePath,
              expectedBytes = file.sizeBytes.takeIf { it > 0L } ?: actualBytes,
              actualBytes = actualBytes,
              quantization = file.quantization,
              format = file.format,
              status = "READY",
              preferredBackend = "CPU",
            )
          )

          _activeDownloads.update {
            it + (modelId to DownloadProgress(
              modelId = modelId,
              repoId = file.repoId,
              fileName = file.path,
              bytesDownloaded = actualBytes,
              totalBytes = actualBytes,
              speedBytesPerSec = 0L,
              status = DownloadStatus.COMPLETED,
            ))
          }
        }
      } catch (_: CancellationException) {
        partFile.delete()
        _activeDownloads.update { it - modelId }
      } catch (e: Exception) {
        partFile.delete()
        _activeDownloads.update {
          it + (modelId to DownloadProgress(
            modelId = modelId,
            repoId = file.repoId,
            fileName = file.path,
            bytesDownloaded = 0L,
            totalBytes = file.sizeBytes,
            speedBytesPerSec = 0L,
            status = DownloadStatus.FAILED,
            errorMessage = e.message ?: "Download failed",
          ))
        }
      } finally {
        activeCalls.remove(modelId)
        activeJobs.remove(modelId)
      }
    }
    activeJobs[modelId] = job
  }

  fun cancelDownload(modelId: String) {
    activeCalls[modelId]?.cancel()
    activeJobs[modelId]?.cancel()
    _activeDownloads.update { it - modelId }
  }

  fun dismissDownloadNotice(modelId: String) {
    _activeDownloads.update { it - modelId }
  }

  suspend fun importLocalModel(uri: Uri): Result<DownloadedModelEntity> = withContext(Dispatchers.IO) {
    runCatching {
      val displayFileName = queryFileName(uri) ?: "imported_model.litertlm"
      val safeName = Formatters.sanitizeFileName(displayFileName)
      val lower = safeName.lowercase()
      require(lower.endsWith(".litertlm") || lower.endsWith(".task") || lower.endsWith(".gguf")) {
        "Select a .litertlm, .task, or .gguf model file."
      }
      val targetFile = File(modelsDir, "local__$safeName")
      val tempFile = File(modelsDir, "local__$safeName.part")

      context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(tempFile).use { output ->
          input.copyTo(output, bufferSize = 64 * 1024)
        }
      } ?: error("Unable to open selected file stream.")

      val bytes = tempFile.length()
      require(bytes > 0L) { "Selected model file is empty." }

      if (targetFile.exists()) targetFile.delete()
      if (!tempFile.renameTo(targetFile)) {
        tempFile.copyTo(targetFile, overwrite = true)
        tempFile.delete()
      }

      val format = when {
        lower.endsWith(".litertlm") -> "litertlm"
        lower.endsWith(".task") -> "task"
        else -> "gguf"
      }
      val entity = DownloadedModelEntity(
        id = "local::$safeName",
        repoId = "local/device",
        fileName = displayFileName,
        displayName = displayFileName.substringBeforeLast('.'),
        localPath = targetFile.absolutePath,
        expectedBytes = bytes,
        actualBytes = bytes,
        quantization = Formatters.inferQuantization(displayFileName),
        format = format,
        status = "IMPORTED",
        preferredBackend = "CPU",
      )
      modelDao.upsert(entity)
      entity
    }
  }

  suspend fun deleteModel(model: DownloadedModelEntity) = withContext(Dispatchers.IO) {
    val file = File(model.localPath)
    if (file.exists() && file.canonicalPath.startsWith(modelsDir.canonicalPath)) {
      file.delete()
    }
    modelDao.deleteById(model.id)
  }

  suspend fun reconcileLocalFiles() = withContext(Dispatchers.IO) {
    val all = modelDao.getAll()
    for (model in all) {
      val file = File(model.localPath)
      val exists = file.exists() && file.length() > 0L
      if (!exists && model.status != "MISSING") {
        modelDao.updateStatus(model.id, "MISSING")
      } else if (exists && model.status == "MISSING") {
        modelDao.updateStatus(model.id, if (model.repoId == "local/device") "IMPORTED" else "READY")
      }
    }
  }

  private fun queryFileName(uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
      }
  }.getOrNull()
}
