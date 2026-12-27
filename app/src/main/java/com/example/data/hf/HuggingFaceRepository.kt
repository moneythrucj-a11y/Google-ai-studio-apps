package com.example.data.hf

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class HuggingFaceRepository(
  private val httpClient: OkHttpClient = defaultClient()
) {
  companion object {
    private const val API_BASE = "https://huggingface.co/api"

    val RECOMMENDED_REPO_NOTES = mapOf(
      "litert-community/Qwen3-0.6B" to "Compact 0.6B CPU/GPU model — fast local tool calling",
      "litert-community/gemma-4-E2B-it-litert-lm" to "Official LiteRT-LM multimodal-capable edge model",
      "litert-community/functiongemma-270m-ft-mobile-actions" to "Tiny 270M function-calling fine-tune",
      "litert-community/Gemma3-1B-IT" to "Lightweight Gemma 3 1B instruct model",
      "litert-community/SmolLM3-3B" to "Compact open-source SmolLM3 reasoning model",
    )

    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  suspend fun searchModels(
    query: String,
    authorFilter: String? = "litert-community",
    hfToken: String = "",
    limit: Int = 30,
  ): Result<List<HfModelSummary>> = withContext(Dispatchers.IO) {
    runCatching {
      val params = mutableListOf<String>()
      if (query.isNotBlank()) {
        params.add("search=${encode(query.trim())}")
      }
      if (!authorFilter.isNullOrBlank()) {
        params.add("author=${encode(authorFilter.trim())}")
      }
      params.add("sort=downloads")
      params.add("direction=-1")
      params.add("limit=${limit.coerceIn(5, 50)}")

      val url = "$API_BASE/models?${params.joinToString("&")}"
      val body = executeGet(url, hfToken)
      val array = JSONArray(body)
      buildList {
        for (i in 0 until array.length()) {
          val obj = array.getJSONObject(i)
          val id = obj.optString("id").ifBlank { obj.optString("modelId") }
          if (id.isBlank()) continue
          val parts = id.split("/")
          val author = parts.firstOrNull().orEmpty()
          val name = if (parts.size > 1) parts.drop(1).joinToString("/") else id
          val tagsArray = obj.optJSONArray("tags") ?: JSONArray()
          val tags = buildList {
            for (t in 0 until minOf(tagsArray.length(), 10)) {
              add(tagsArray.optString(t))
            }
          }
          val gatedRaw = obj.opt("gated")
          val isGated = when (gatedRaw) {
            is Boolean -> gatedRaw
            is String -> gatedRaw.isNotBlank() && gatedRaw != "false"
            else -> false
          }
          add(
            HfModelSummary(
              id = id,
              author = author,
              name = name,
              downloads = obj.optLong("downloads", 0L),
              likes = obj.optInt("likes", 0),
              tags = tags,
              pipelineTag = obj.optString("pipeline_tag").takeIf { it.isNotBlank() },
              isGated = isGated,
              lastModified = obj.optString("lastModified").takeIf { it.isNotBlank() },
              recommendedNote = RECOMMENDED_REPO_NOTES[id],
            )
          )
        }
      }
    }
  }

  suspend fun fetchRepoFiles(
    repoId: String,
    hfToken: String = "",
  ): Result<List<HfRepoFile>> = withContext(Dispatchers.IO) {
    runCatching {
      val cleanRepo = repoId.trim().trim('/')
      require(cleanRepo.matches(Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+"))) {
        "Invalid repository ID format. Expected owner/repo."
      }
      val treeUrl = "$API_BASE/models/$cleanRepo/tree/main"
      val files = try {
        val body = executeGet(treeUrl, hfToken)
        parseTreeFiles(cleanRepo, JSONArray(body))
      } catch (_: Exception) {
        val infoUrl = "$API_BASE/models/$cleanRepo"
        val body = executeGet(infoUrl, hfToken)
        parseSiblingFiles(cleanRepo, JSONObject(body))
      }

      files
        .filter { it.format in setOf("litertlm", "task", "gguf") }
        .sortedWith(
          compareByDescending<HfRepoFile> { it.isNativeSupported }
            .thenByDescending { it.format == "litertlm" }
            .thenBy { it.sizeBytes }
        )
    }
  }

  suspend fun verifyToken(hfToken: String): HfTokenCheckResult = withContext(Dispatchers.IO) {
    val trimmed = hfToken.trim()
    if (trimmed.isBlank()) {
      return@withContext HfTokenCheckResult(
        valid = false,
        message = "No token set — public Hugging Face models work without authentication.",
      )
    }
    try {
      val request = Request.Builder()
        .url("$API_BASE/whoami-v2")
        .header("Authorization", "Bearer $trimmed")
        .header("User-Agent", "LocalForge-Android/1.0")
        .build()
      httpClient.newCall(request).execute().use { response ->
        if (response.isSuccessful) {
          val json = JSONObject(response.body?.string().orEmpty())
          val name = json.optString("name").ifBlank { json.optString("fullname") }
          HfTokenCheckResult(
            valid = true,
            accountName = name.ifBlank { "authenticated" },
            message = "Connected to Hugging Face as @${name.ifBlank { "user" }}.",
          )
        } else {
          HfTokenCheckResult(
            valid = false,
            message = "Token rejected (HTTP ${response.code}). Check read access permissions.",
          )
        }
      }
    } catch (e: Exception) {
      HfTokenCheckResult(
        valid = false,
        message = "Connection error: ${e.message ?: "Unable to reach huggingface.co"}",
      )
    }
  }

  private fun parseTreeFiles(repoId: String, array: JSONArray): List<HfRepoFile> {
    return buildList {
      for (i in 0 until array.length()) {
        val obj = array.getJSONObject(i)
        if (obj.optString("type") == "directory") continue
        val path = obj.optString("path")
        if (path.isBlank()) continue
        val lfsObj = obj.optJSONObject("lfs")
        val size = lfsObj?.optLong("size", -1L)?.takeIf { it > 0L }
          ?: obj.optLong("size", 0L)
        add(buildRepoFile(repoId, path, size))
      }
    }
  }

  private fun parseSiblingFiles(repoId: String, modelJson: JSONObject): List<HfRepoFile> {
    val siblings = modelJson.optJSONArray("siblings") ?: JSONArray()
    return buildList {
      for (i in 0 until siblings.length()) {
        val obj = siblings.getJSONObject(i)
        val path = obj.optString("rfilename")
        if (path.isBlank()) continue
        val size = obj.optLong("size", 0L)
        add(buildRepoFile(repoId, path, size))
      }
    }
  }

  private fun buildRepoFile(repoId: String, path: String, sizeBytes: Long): HfRepoFile {
    val lower = path.lowercase()
    val format = when {
      lower.endsWith(".litertlm") -> "litertlm"
      lower.endsWith(".task") -> "task"
      lower.endsWith(".gguf") -> "gguf"
      else -> "other"
    }
    val isWeb = lower.contains("-web")
    val isNpu = lower.contains("google_tensor") ||
      lower.contains("mediatek") ||
      lower.contains("qualcomm") ||
      lower.contains("npu") ||
      lower.contains("mt699")
    val needsNewer = lower.contains("dynamic_wi4b32_afp32")
    val isNativeSupported = format == "litertlm" && !isWeb && !isNpu && !needsNewer

    val note = when {
      isNativeSupported -> "Ready for on-device CPU / GPU (LiteRT-LM)"
      isWeb -> "Web build — not compatible with Android runtime"
      isNpu -> "Vendor-specific NPU build"
      needsNewer -> "Requires LiteRT-LM 0.19.0+ for GPU"
      format == "task" -> "MediaPipe Task bundle (convert to .litertlm for LiteRT-LM)"
      format == "gguf" -> "GGUF format (for llama.cpp runtimes)"
      else -> "Auxiliary repository file"
    }

    val safePathSegments = path.split("/").joinToString("/") { encode(it) }
    return HfRepoFile(
      repoId = repoId,
      path = path,
      sizeBytes = sizeBytes,
      format = format,
      isNativeSupported = isNativeSupported,
      compatibilityNote = note,
      quantization = Formatters.inferQuantization(path),
      downloadUrl = "https://huggingface.co/$repoId/resolve/main/$safePathSegments",
    )
  }

  private fun executeGet(url: String, hfToken: String): String {
    require(url.startsWith("https://huggingface.co/")) { "Only HTTPS Hugging Face URLs allowed." }
    val requestBuilder = Request.Builder()
      .url(url)
      .header("User-Agent", "LocalForge-Android/1.0")
    if (hfToken.isNotBlank()) {
      requestBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
    }
    httpClient.newCall(requestBuilder.build()).execute().use { response ->
      if (!response.isSuccessful) {
        val hint = if (response.code == 401 || response.code == 403) {
          " (model may be gated — add a Hugging Face token in Settings)"
        } else {
          ""
        }
        error("Hugging Face HTTP ${response.code}$hint")
      }
      return response.body?.string() ?: error("Empty response from Hugging Face")
    }
  }

  private fun encode(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}
