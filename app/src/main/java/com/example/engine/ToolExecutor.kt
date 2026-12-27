package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.util.Base64
import com.example.data.local.AgentChatDao
import com.example.data.local.CustomToolEntity
import com.example.data.local.LocalNoteDao
import com.example.data.local.LocalNoteEntity
import com.example.data.local.ToolExecutionLogEntity
import com.example.data.local.ToolLogDao
import com.example.data.local.ToolRegistryDao
import java.net.URLEncoder
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class BuiltInTools {
  companion object {
    val ALL: List<ToolDefinition> = listOf(
      ToolDefinition(
        name = "calculator",
        description = "Evaluate mathematical expressions safely (supports +, -, *, /, ^, sqrt, sin, cos, log, ln, round, min, max, pow, pi, e).",
        category = "Compute",
        parameters = listOf(
          ToolParamSpec("expression", "string", "Math expression to evaluate, e.g. '12500 * pow(1 + 0.065, 8)'"),
        ),
        sampleArgsJson = """{"expression":"12500 * pow(1 + 0.065, 8)"}""",
      ),
      ToolDefinition(
        name = "current_datetime",
        description = "Return the device's current local and UTC date, time, ISO-8601 timestamp, weekday, timezone, and epoch milliseconds.",
        category = "Device",
        parameters = listOf(
          ToolParamSpec("timezone", "string", "Optional IANA timezone ID, e.g. 'UTC' or 'America/Los_Angeles'", required = false),
        ),
        sampleArgsJson = """{"timezone":"UTC"}""",
      ),
      ToolDefinition(
        name = "device_info",
        description = "Inspect live Android device telemetry: model, OS level, CPU ABI, RAM free/total, internal storage free/total, and battery level.",
        category = "Device",
        parameters = emptyList(),
        sampleArgsJson = "{}",
      ),
      ToolDefinition(
        name = "notes_manager",
        description = "Create, list, search, or delete persistent local notes stored on-device in Room SQLite.",
        category = "Storage",
        parameters = listOf(
          ToolParamSpec("action", "string", "One of: save, list, search, delete"),
          ToolParamSpec("title", "string", "Note title (for save)", required = false),
          ToolParamSpec("content", "string", "Note body text (for save)", required = false),
          ToolParamSpec("tags", "string", "Comma-separated tags (optional)", required = false),
          ToolParamSpec("query", "string", "Search query (for search)", required = false),
          ToolParamSpec("id", "number", "Note ID (for delete)", required = false),
        ),
        sampleArgsJson = """{"action":"list"}""",
      ),
      ToolDefinition(
        name = "http_get",
        description = "Fetch live JSON or text data from a public HTTPS endpoint (e.g. Hugging Face API).",
        category = "Network",
        parameters = listOf(
          ToolParamSpec("url", "string", "Full HTTPS URL to request"),
        ),
        sampleArgsJson = """{"url":"https://huggingface.co/api/models/litert-community/Qwen3-0.6B"}""",
      ),
      ToolDefinition(
        name = "json_formatter",
        description = "Validate JSON, pretty-print it, count keys/elements, or extract a nested value using dot notation (e.g. 'siblings.0.rfilename').",
        category = "Data",
        parameters = listOf(
          ToolParamSpec("json", "string", "Raw JSON object or array string"),
          ToolParamSpec("path", "string", "Optional dot-separated extraction path", required = false),
        ),
        sampleArgsJson = """{"json":"{\"agent\":{\"name\":\"LocalForge\",\"tools\":8}}","path":"agent.name"}""",
      ),
      ToolDefinition(
        name = "text_crypto",
        description = "Compute SHA-256 / SHA-1 / MD5 digests, Base64 encode/decode, URL encode/decode, or text/token counts.",
        category = "Data",
        parameters = listOf(
          ToolParamSpec("operation", "string", "One of: sha256, sha1, md5, base64_encode, base64_decode, url_encode, url_decode, stats"),
          ToolParamSpec("text", "string", "Input text to transform or inspect"),
        ),
        sampleArgsJson = """{"operation":"sha256","text":"LocalForge open-source agent"}""",
      ),
      ToolDefinition(
        name = "unit_converter",
        description = "Convert numeric values across engineering units (c/f/k, km/mi/m/ft, kg/lb/g/oz, b/kb/mb/gb/mib/gib, s/min/h).",
        category = "Compute",
        parameters = listOf(
          ToolParamSpec("value", "number", "Numeric value to convert"),
          ToolParamSpec("from_unit", "string", "Source unit symbol, e.g. 'gb', 'c', 'km'"),
          ToolParamSpec("to_unit", "string", "Target unit symbol, e.g. 'mib', 'f', 'mi'"),
        ),
        sampleArgsJson = """{"value":2.6,"from_unit":"gb","to_unit":"mib"}""",
      ),
    ) + WritingResearchTools.DEFINITIONS + AgentCapabilitiesTools.DEFINITIONS
  }
}

class ToolExecutor(
  private val context: Context,
  private val toolRegistryDao: ToolRegistryDao,
  private val toolLogDao: ToolLogDao,
  private val noteDao: LocalNoteDao,
  private val agentChatDao: AgentChatDao,
) {
  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

  fun observeAllTools(): Flow<List<ToolDefinition>> {
    return combine(
      toolRegistryDao.observeCustomTools(),
      toolRegistryDao.observeToolToggles(),
    ) { customEntities, toggles ->
      val toggleMap = toggles.associate { it.toolName to it.isEnabled }
      val builtIns = BuiltInTools.ALL.map { def ->
        def.copy(isEnabled = toggleMap[def.name] ?: true)
      }
      val customs = customEntities.map { it.toDefinition() }
      builtIns + customs
    }
  }

  private fun CustomToolEntity.toDefinition(): ToolDefinition {
    val params = ToolJsonCodec.decodeParams(parametersJson)
    val sample = JSONObject().apply {
      params.forEach { p ->
        when (p.type) {
          "number" -> put(p.name, 1)
          "boolean" -> put(p.name, true)
          else -> put(p.name, "sample_${p.name}")
        }
      }
    }.toString()
    return ToolDefinition(
      name = name,
      description = description,
      category = category.ifBlank { "Custom" },
      parameters = params,
      sampleArgsJson = sample,
      isBuiltIn = false,
      isEnabled = isEnabled,
      executionMode = executionMode,
      endpointUrl = endpointUrl,
      outputTemplate = outputTemplate,
    )
  }

  suspend fun getEnabledTools(): List<ToolDefinition> = withContext(Dispatchers.IO) {
    val toggleMap = toolRegistryDao.getToolToggles().associate { it.toolName to it.isEnabled }
    val builtIns = BuiltInTools.ALL.map { it.copy(isEnabled = toggleMap[it.name] ?: true) }
    val customs = toolRegistryDao.getCustomTools().map { it.toDefinition() }
    (builtIns + customs).filter { it.isEnabled }
  }

  suspend fun execute(
    toolName: String,
    argumentsJson: String,
    sessionId: String? = null,
    source: String = "AGENT",
  ): ToolExecutionResult = withContext(Dispatchers.IO) {
    val startNs = System.nanoTime()
    val argsObj = runCatching {
      if (argumentsJson.isBlank()) JSONObject() else JSONObject(argumentsJson)
    }.getOrElse {
      val dur = (System.nanoTime() - startNs) / 1_000_000L
      val errJson = JSONObject().put("error", "Invalid JSON arguments: ${it.message}").toString(2)
      logExecution(sessionId, toolName, argumentsJson, errJson, false, dur, source)
      return@withContext ToolExecutionResult(toolName, false, errJson, dur)
    }

    val outcome = runCatching {
      when (toolName) {
        "calculator" -> runCalculator(argsObj)
        "current_datetime" -> runDateTime(argsObj)
        "device_info" -> runDeviceInfo()
        "notes_manager" -> runNotesManager(argsObj)
        "http_get" -> runHttpGet(argsObj)
        "json_formatter" -> runJsonFormatter(argsObj)
        "text_crypto" -> runTextCrypto(argsObj)
        "unit_converter" -> runUnitConverter(argsObj)
        "web_research" -> WritingResearchTools.runWebResearch(httpClient, argsObj)
        "story_writer_tool" -> WritingResearchTools.runStoryWriterTool(noteDao, argsObj)
        "memory_recall" -> AgentCapabilitiesTools.runMemoryRecall(noteDao, agentChatDao, argsObj)
        "document_analyzer" -> AgentCapabilitiesTools.runDocumentAnalyzer(noteDao, argsObj)
        "code_utility" -> AgentCapabilitiesTools.runCodeUtility(argsObj)
        "web_extract" -> AgentCapabilitiesTools.runWebExtract(httpClient, argsObj)
        "clipboard_tool" -> AgentCapabilitiesTools.runClipboardTool(context, argsObj)
        "device_action" -> AgentCapabilitiesTools.runDeviceAction(context, argsObj)
        else -> {
          val custom = toolRegistryDao.getCustomTools().find { it.name == toolName }
            ?: throw IllegalArgumentException("Unknown tool '$toolName'")
          runCustomTool(custom, argsObj)
        }
      }
    }

    val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
    val result = outcome.fold(
      onSuccess = { json ->
        ToolExecutionResult(toolName, true, json, durationMs)
      },
      onFailure = { error ->
        val errObj = JSONObject().put("error", error.message ?: "Tool execution failed")
        val def = BuiltInTools.ALL.find { it.name == toolName }
        if (def != null && def.parameters.isNotEmpty()) {
          val required = JSONArray()
          def.parameters.filter { it.required }.forEach { required.put("${it.name} (${it.type})") }
          if (required.length() > 0) errObj.put("required_parameters", required)
          errObj.put("sample_args", def.sampleArgsJson)
        }
        ToolExecutionResult(toolName, false, errObj.toString(2), durationMs)
      }
    )

    logExecution(
      sessionId = sessionId,
      toolName = toolName,
      argsJson = argsObj.toString(),
      resultJson = result.outputJson,
      isSuccess = result.isSuccess,
      durationMs = durationMs,
      source = source,
    )
    result
  }

  private suspend fun logExecution(
    sessionId: String?,
    toolName: String,
    argsJson: String,
    resultJson: String,
    isSuccess: Boolean,
    durationMs: Long,
    source: String,
  ) {
    runCatching {
      toolLogDao.insert(
        ToolExecutionLogEntity(
          sessionId = sessionId,
          toolName = toolName,
          argumentsJson = argsJson,
          resultJson = resultJson.take(4000),
          isSuccess = isSuccess,
          durationMs = durationMs,
          source = source,
        )
      )
    }
  }

  private fun runCalculator(args: JSONObject): String {
    val expr = args.optString("expression").trim()
    require(expr.isNotBlank()) { "Missing required parameter 'expression'" }
    val value = SafeMathEvaluator.evaluate(expr)
    val formatted = if (value.isFinite() && value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15) {
      value.toLong().toString()
    } else {
      String.format(Locale.US, "%.8f", value).trimEnd('0').trimEnd('.')
    }
    return JSONObject()
      .put("expression", expr)
      .put("result", value)
      .put("formatted", formatted)
      .toString(2)
  }

  private fun runDateTime(args: JSONObject): String {
    val tzId = args.optString("timezone").trim()
    val tz = if (tzId.isNotBlank()) TimeZone.getTimeZone(tzId) else TimeZone.getDefault()
    val now = Date()
    val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = tz }
    val readableFmt = SimpleDateFormat("EEEE, MMM d, yyyy • HH:mm:ss", Locale.US).apply { timeZone = tz }
    val utcFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
      timeZone = TimeZone.getTimeZone("UTC")
    }
    return JSONObject()
      .put("timezone", tz.id)
      .put("local_iso", isoFmt.format(now))
      .put("utc_iso", utcFmt.format(now))
      .put("readable", readableFmt.format(now))
      .put("epoch_ms", now.time)
      .toString(2)
  }

  private fun runDeviceInfo(): String {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am.getMemoryInfo(memInfo)

    val stat = StatFs(context.filesDir.path)
    val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
    val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
      status == BatteryManager.BATTERY_STATUS_FULL

    return JSONObject()
      .put("manufacturer", Build.MANUFACTURER)
      .put("model", Build.MODEL)
      .put("android_version", Build.VERSION.RELEASE)
      .put("sdk_int", Build.VERSION.SDK_INT)
      .put("primary_abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
      .put("ram_total_mb", memInfo.totalMem / (1024 * 1024))
      .put("ram_available_mb", memInfo.availMem / (1024 * 1024))
      .put("storage_total_gb", String.format(Locale.US, "%.2f", stat.totalBytes / 1_073_741_824.0))
      .put("storage_free_gb", String.format(Locale.US, "%.2f", stat.availableBytes / 1_073_741_824.0))
      .put("battery_percent", batteryPct)
      .put("is_charging", charging)
      .toString(2)
  }

  private suspend fun runNotesManager(args: JSONObject): String {
    val action = args.optString("action").lowercase().trim()
    return when (action) {
      "save" -> {
        val title = args.optString("title").trim().ifBlank { "Untitled Note" }
        val content = args.optString("content").trim()
        require(content.isNotBlank()) { "Parameter 'content' is required for action=save" }
        val tags = args.optString("tags").trim()
        val id = noteDao.insert(LocalNoteEntity(title = title, content = content, tags = tags))
        JSONObject()
          .put("status", "saved")
          .put("id", id)
          .put("title", title)
          .toString(2)
      }
      "list" -> {
        val notes = noteDao.getAll()
        val arr = JSONArray()
        notes.forEach { n ->
          arr.put(
            JSONObject()
              .put("id", n.id)
              .put("title", n.title)
              .put("content", n.content)
              .put("tags", n.tags)
          )
        }
        JSONObject().put("count", notes.size).put("notes", arr).toString(2)
      }
      "search" -> {
        val q = args.optString("query").trim()
        val notes = if (q.isBlank()) noteDao.getAll() else noteDao.search(q)
        val arr = JSONArray()
        notes.forEach { n ->
          arr.put(JSONObject().put("id", n.id).put("title", n.title).put("content", n.content))
        }
        JSONObject().put("query", q).put("count", notes.size).put("matches", arr).toString(2)
      }
      "delete" -> {
        val id = args.optLong("id", -1L)
        require(id > 0L) { "Valid positive 'id' is required for action=delete" }
        noteDao.deleteById(id)
        JSONObject().put("status", "deleted").put("id", id).toString(2)
      }
      else -> throw IllegalArgumentException("Invalid action '$action'. Use save, list, search, or delete.")
    }
  }

  private fun runHttpGet(args: JSONObject): String {
    val url = args.optString("url").trim()
    require(url.startsWith("https://")) { "Only secure https:// URLs are allowed." }
    val request = Request.Builder()
      .url(url)
      .header("User-Agent", "LocalForge-Android/1.0")
      .build()
    httpClient.newCall(request).execute().use { response ->
      val bodyText = response.body?.string().orEmpty()
      val truncated = bodyText.take(2500)
      val maybeJson = runCatching {
        val t = truncated.trim()
        when {
          t.startsWith("{") -> JSONObject(t)
          t.startsWith("[") -> JSONArray(t)
          else -> null
        }
      }.getOrNull()
      return JSONObject().apply {
        put("url", url)
        put("status_code", response.code)
        put("content_length", bodyText.length)
        put("truncated", bodyText.length > 2500)
        if (maybeJson != null) put("body", maybeJson) else put("body", truncated)
      }.toString(2)
    }
  }

  private fun runJsonFormatter(args: JSONObject): String {
    val raw = args.optString("json").trim()
    require(raw.isNotBlank()) { "Parameter 'json' is required." }
    val path = args.optString("path").trim()
    val root: Any = if (raw.startsWith("[")) JSONArray(raw) else JSONObject(raw)
    val result = JSONObject()
    result.put("valid", true)
    result.put("type", if (root is JSONArray) "array" else "object")
    result.put("size", if (root is JSONArray) root.length() else (root as JSONObject).length())
    if (path.isNotBlank()) {
      var current: Any? = root
      for (segment in path.split(".")) {
        current = when (current) {
          is JSONObject -> current.opt(segment)
          is JSONArray -> segment.toIntOrNull()?.let { idx -> if (idx in 0 until current.length()) current.opt(idx) else null }
          else -> null
        }
      }
      result.put("path", path)
      result.put("extracted", current ?: JSONObject.NULL)
    } else {
      result.put("formatted", if (root is JSONArray) root.toString(2) else (root as JSONObject).toString(2))
    }
    return result.toString(2)
  }

  private fun runTextCrypto(args: JSONObject): String {
    val op = args.optString("operation").lowercase().trim()
    val text = args.optString("text")
    val output: Any = when (op) {
      "sha256" -> hash("SHA-256", text)
      "sha1" -> hash("SHA-1", text)
      "md5" -> hash("MD5", text)
      "base64_encode" -> Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
      "base64_decode" -> String(Base64.decode(text, Base64.DEFAULT), StandardCharsets.UTF_8)
      "url_encode" -> URLEncoder.encode(text, StandardCharsets.UTF_8.name())
      "url_decode" -> URLDecoder.decode(text, StandardCharsets.UTF_8.name())
      "stats" -> JSONObject()
        .put("characters", text.length)
        .put("words", text.trim().split(Regex("\\s+")).count { it.isNotBlank() })
        .put("lines", text.lines().size)
        .put("approx_tokens", (text.length / 4.0).toInt().coerceAtLeast(if (text.isBlank()) 0 else 1))
      else -> throw IllegalArgumentException("Unsupported operation '$op'")
    }
    return JSONObject()
      .put("operation", op)
      .put("output", output)
      .toString(2)
  }

  private fun runUnitConverter(args: JSONObject): String {
    val value = args.optDouble("value", Double.NaN)
    require(!value.isNaN()) { "Numeric parameter 'value' is required." }
    val from = args.optString("from_unit").lowercase().trim()
    val to = args.optString("to_unit").lowercase().trim()

    val converted = convertUnit(value, from, to)
    return JSONObject()
      .put("input", value)
      .put("from_unit", from)
      .put("to_unit", to)
      .put("result", converted)
      .put("formatted", String.format(Locale.US, "%.4f %s", converted, to))
      .toString(2)
  }

  private fun convertUnit(v: Double, from: String, to: String): Double {
    if (from == to) return v
    // Temperature
    val tempUnits = setOf("c", "f", "k")
    if (from in tempUnits && to in tempUnits) {
      val celsius = when (from) {
        "c" -> v
        "f" -> (v - 32.0) * 5.0 / 9.0
        else -> v - 273.15
      }
      return when (to) {
        "c" -> celsius
        "f" -> celsius * 9.0 / 5.0 + 32.0
        else -> celsius + 273.15
      }
    }
    val lengthToMeters = mapOf("m" to 1.0, "km" to 1000.0, "cm" to 0.01, "mm" to 0.001, "mi" to 1609.344, "ft" to 0.3048, "in" to 0.0254)
    if (from in lengthToMeters && to in lengthToMeters) return v * lengthToMeters.getValue(from) / lengthToMeters.getValue(to)

    val massToKg = mapOf("kg" to 1.0, "g" to 0.001, "lb" to 0.45359237, "oz" to 0.028349523)
    if (from in massToKg && to in massToKg) return v * massToKg.getValue(from) / massToKg.getValue(to)

    val dataToBytes = mapOf(
      "b" to 1.0, "kb" to 1e3, "mb" to 1e6, "gb" to 1e9, "tb" to 1e12,
      "kib" to 1024.0, "mib" to 1048576.0, "gib" to 1073741824.0, "tib" to 1099511627776.0,
    )
    if (from in dataToBytes && to in dataToBytes) return v * dataToBytes.getValue(from) / dataToBytes.getValue(to)

    val timeToSec = mapOf("ms" to 0.001, "s" to 1.0, "min" to 60.0, "h" to 3600.0, "d" to 86400.0)
    if (from in timeToSec && to in timeToSec) return v * timeToSec.getValue(from) / timeToSec.getValue(to)

    throw IllegalArgumentException("Unsupported unit conversion: '$from' -> '$to'")
  }

  private fun runCustomTool(tool: CustomToolEntity, args: JSONObject): String {
    return when (tool.executionMode) {
      "TEMPLATE" -> {
        var out = tool.outputTemplate
        val keys = args.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          out = out.replace("{{$k}}", args.optString(k))
        }
        JSONObject()
          .put("tool", tool.name)
          .put("mode", "TEMPLATE")
          .put("output", out)
          .toString(2)
      }
      "HTTP_GET" -> {
        var url = tool.endpointUrl.trim()
        require(url.startsWith("https://")) { "Custom tool endpoint must use https://" }
        val keys = args.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          url = url.replace("{{$k}}", URLEncoder.encode(args.optString(k), StandardCharsets.UTF_8.name()))
        }
        runHttpGet(JSONObject().put("url", url))
      }
      "HTTP_POST" -> {
        val url = tool.endpointUrl.trim()
        require(url.startsWith("https://")) { "Custom tool endpoint must use https://" }
        val body = args.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
          .url(url)
          .header("User-Agent", "LocalForge-Android/1.0")
          .post(body)
          .build()
        httpClient.newCall(req).execute().use { resp ->
          val text = resp.body?.string().orEmpty().take(2500)
          JSONObject()
            .put("status_code", resp.code)
            .put("response", text)
            .toString(2)
        }
      }
      else -> error("Unsupported custom tool mode: ${tool.executionMode}")
    }
  }

  private fun hash(algo: String, input: String): String {
    val digest = MessageDigest.getInstance(algo).digest(input.toByteArray(StandardCharsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }
}
