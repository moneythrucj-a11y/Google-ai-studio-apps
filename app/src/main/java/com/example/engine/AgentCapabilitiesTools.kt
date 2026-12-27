package com.example.engine

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import com.example.data.local.AgentChatDao
import com.example.data.local.LocalNoteDao
import com.example.data.local.LocalNoteEntity
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

enum class PlanStepStatus {
  PENDING,
  RUNNING,
  DONE,
  ERROR,
}

data class AgentPlanStep(
  val index: Int,
  val title: String,
  val toolHint: String = "",
  val status: PlanStepStatus = PlanStepStatus.PENDING,
)

data class AgentPlan(
  val goal: String,
  val summary: String,
  val steps: List<AgentPlanStep>,
)

/**
 * Full-capability native Android agent tools:
 * - memory_recall (durable notes + cross-session chat history search)
 * - document_analyzer (outline, key phrases, action items, readability stats)
 * - code_utility (regex, CSV/JSON transforms, URL parsing, Markdown headings)
 * - web_extract (clean HTTPS webpage reader)
 * - clipboard_tool (device clipboard read/write)
 * - device_action (safe system intents: share, open URL, calendar event, email draft)
 */
object AgentCapabilitiesTools {

  private val STOPWORDS = setOf(
    "the", "and", "for", "that", "this", "with", "from", "are", "was", "were",
    "have", "has", "had", "not", "but", "what", "all", "can", "will", "just",
    "should", "now", "your", "their", "they", "them", "then", "than", "into",
    "also", "about", "which", "when", "where", "who", "how", "more", "some",
    "such", "only", "over", "after", "before", "been", "being", "would", "could",
    "our", "out", "use", "using", "you", "its", "may", "each", "other", "very",
  )

  private val ACTION_LINE_REGEX = Regex(
    """^(?:[-*•]\s*(?:\[\s?]\s*)?|\d+[.)]\s*)|(?:\b(?:todo|action|follow[- ]?up|next step|deadline|must|need to|should|assign|schedule|send|review|verify|fix|build|update|call|email)\b)""",
    RegexOption.IGNORE_CASE,
  )

  private val URL_REGEX = Regex("""https?://[^\s"'<>)\]]+""", RegexOption.IGNORE_CASE)

  val DEFINITIONS: List<ToolDefinition> = listOf(
    ToolDefinition(
      name = "memory_recall",
      description = "Save durable user memories/preferences or search across saved notes, Story Bible entries, and past agent chat sessions.",
      category = "Memory",
      parameters = listOf(
        ToolParamSpec("action", "string", "One of: save, search, recent_sessions, list"),
        ToolParamSpec("query", "string", "Search query (for search)", required = false),
        ToolParamSpec("title", "string", "Short memory title (for save)", required = false),
        ToolParamSpec("content", "string", "Memory fact or preference to persist (for save)", required = false),
        ToolParamSpec("tags", "string", "Optional comma-separated tags (defaults to 'memory')", required = false),
      ),
      sampleArgsJson = """{"action":"recent_sessions"}""",
    ),
    ToolDefinition(
      name = "document_analyzer",
      description = "Analyze text or a saved note: extract a structured outline, key phrases, action items, or readability statistics.",
      category = "Analysis",
      parameters = listOf(
        ToolParamSpec("action", "string", "One of: outline, key_phrases, extract_actions, stats"),
        ToolParamSpec("text", "string", "Text content to analyze (optional if note_id is provided)", required = false),
        ToolParamSpec("note_id", "number", "ID of a saved note to analyze (optional)", required = false),
      ),
      sampleArgsJson = """{"action":"stats","text":"Build an autonomous AI agent. TODO: verify tool retries and test memory search."}""",
    ),
    ToolDefinition(
      name = "code_utility",
      description = "Developer & data utilities: regex match/replace, CSV-to-JSON, JSON-to-CSV, URL extraction, URL query parsing, and Markdown heading extraction.",
      category = "Data",
      parameters = listOf(
        ToolParamSpec(
          "operation",
          "string",
          "One of: regex_match, regex_replace, csv_to_json, json_to_csv, extract_urls, markdown_headings, parse_url",
        ),
        ToolParamSpec("text", "string", "Primary input text, CSV, JSON, Markdown, or URL"),
        ToolParamSpec("pattern", "string", "Regex pattern (for regex_match / regex_replace)", required = false),
        ToolParamSpec("replacement", "string", "Replacement string (for regex_replace)", required = false),
      ),
      sampleArgsJson = """{"operation":"csv_to_json","text":"name,role\nAda,Engineer\nLinus,Maintainer"}""",
    ),
    ToolDefinition(
      name = "web_extract",
      description = "Fetch a public HTTPS webpage and extract its title and clean readable text (stripping scripts, styles, and HTML tags).",
      category = "Network",
      parameters = listOf(
        ToolParamSpec("url", "string", "Full public https:// URL to read"),
        ToolParamSpec("max_chars", "number", "Max characters to return (500..6000, default 3500)", required = false),
      ),
      sampleArgsJson = """{"url":"https://example.com","max_chars":1500}""",
    ),
    ToolDefinition(
      name = "clipboard_tool",
      description = "Read from or write text to the Android device clipboard.",
      category = "Device",
      parameters = listOf(
        ToolParamSpec("action", "string", "One of: read, write"),
        ToolParamSpec("text", "string", "Text to copy to clipboard (for action=write)", required = false),
      ),
      sampleArgsJson = """{"action":"read"}""",
    ),
    ToolDefinition(
      name = "device_action",
      description = "Launch safe user-confirmed Android system actions: share text sheet, open HTTPS URL, draft an email, or open a new calendar event form.",
      category = "Actions",
      parameters = listOf(
        ToolParamSpec("action", "string", "One of: share_text, open_url, calendar_event, email_draft"),
        ToolParamSpec("text", "string", "Text to share, event description, or email body", required = false),
        ToolParamSpec("title", "string", "Share subject, calendar event title, or email subject", required = false),
        ToolParamSpec("url", "string", "Public https:// URL (for open_url)", required = false),
        ToolParamSpec("email", "string", "Recipient email address (for email_draft)", required = false),
        ToolParamSpec("location", "string", "Event location (for calendar_event)", required = false),
        ToolParamSpec("start_ms", "number", "Optional event start epoch milliseconds (for calendar_event)", required = false),
        ToolParamSpec("duration_minutes", "number", "Optional event duration in minutes (default 60)", required = false),
      ),
      sampleArgsJson = """{"action":"share_text","title":"Agent Summary","text":"Hello from LocalForge!"}""",
    ),
  )

  suspend fun runMemoryRecall(
    noteDao: LocalNoteDao,
    chatDao: AgentChatDao,
    args: JSONObject,
  ): String {
    val action = args.optString("action").lowercase().trim()
    return when (action) {
      "save" -> {
        val content = args.optString("content").trim()
        require(content.isNotBlank()) { "Parameter 'content' is required for action=save." }
        val title = args.optString("title").trim().ifBlank { content.take(48) }
        val tags = args.optString("tags").trim().ifBlank { "memory" }
        val id = noteDao.insert(LocalNoteEntity(title = title, content = content, tags = tags))
        JSONObject()
          .put("status", "saved")
          .put("id", id)
          .put("title", title)
          .put("tags", tags)
          .toString(2)
      }
      "list" -> {
        val notes = noteDao.getAll().take(30)
        val arr = JSONArray()
        notes.forEach { n ->
          arr.put(
            JSONObject()
              .put("id", n.id)
              .put("title", n.title)
              .put("content", n.content.take(400))
              .put("tags", n.tags)
          )
        }
        JSONObject().put("count", notes.size).put("memories", arr).toString(2)
      }
      "recent_sessions" -> {
        val sessions = chatDao.getAllSessions().take(15)
        val arr = JSONArray()
        for (s in sessions) {
          val msgCount = chatDao.getMessages(s.id).size
          arr.put(
            JSONObject()
              .put("session_id", s.id)
              .put("title", s.title)
              .put("message_count", msgCount)
              .put("updated_at_ms", s.updatedAt)
          )
        }
        JSONObject().put("count", sessions.size).put("sessions", arr).toString(2)
      }
      "search" -> {
        val q = args.optString("query").trim()
        require(q.isNotBlank()) { "Parameter 'query' is required for action=search." }
        val lower = q.lowercase()
        val noteMatches = noteDao.search(q).take(10)
        val notesArr = JSONArray()
        noteMatches.forEach { n ->
          notesArr.put(
            JSONObject()
              .put("id", n.id)
              .put("title", n.title)
              .put("tags", n.tags)
              .put("excerpt", n.content.take(300))
          )
        }

        val chatMatches = JSONArray()
        val sessions = chatDao.getAllSessions().take(20)
        var hitCount = 0
        for (s in sessions) {
          if (hitCount >= 10) break
          val msgs = chatDao.getMessages(s.id)
          for (m in msgs) {
            if (hitCount >= 10) break
            if (m.content.lowercase().contains(lower) || s.title.lowercase().contains(lower)) {
              chatMatches.put(
                JSONObject()
                  .put("session_title", s.title)
                  .put("role", m.role)
                  .put("excerpt", m.content.take(260))
              )
              hitCount++
            }
          }
        }
        JSONObject()
          .put("query", q)
          .put("note_matches", notesArr)
          .put("chat_matches", chatMatches)
          .toString(2)
      }
      else -> throw IllegalArgumentException("Invalid action '$action'. Use save, search, recent_sessions, or list.")
    }
  }

  suspend fun runDocumentAnalyzer(
    noteDao: LocalNoteDao,
    args: JSONObject,
  ): String {
    val action = args.optString("action").lowercase().trim()
    val rawText = args.optString("text").trim()
    val noteId = args.optLong("note_id", -1L)
    val resolvedText = if (rawText.isNotBlank()) {
      rawText
    } else if (noteId > 0L) {
      val note = noteDao.getAll().find { it.id == noteId }
        ?: throw IllegalArgumentException("No saved note found with id=$noteId")
      "${note.title}\n\n${note.content}"
    } else {
      throw IllegalArgumentException("Provide either 'text' or a valid positive 'note_id'.")
    }

    return when (action) {
      "stats" -> {
        val words = resolvedText.split(Regex("""\s+""")).filter { it.isNotBlank() }
        val sentences = resolvedText.split(Regex("""[.!?]+""")).map { it.trim() }.filter { it.length > 2 }
        val paragraphs = resolvedText.split(Regex("""\n\s*\n""")).map { it.trim() }.filter { it.isNotBlank() }
        val avgWordLen = if (words.isEmpty()) 0.0 else words.sumOf { it.length }.toDouble() / words.size
        val readingMin = (words.size / 200.0).coerceAtLeast(if (words.isEmpty()) 0.0 else 0.1)
        JSONObject()
          .put("characters", resolvedText.length)
          .put("words", words.size)
          .put("sentences", sentences.size)
          .put("paragraphs", paragraphs.size)
          .put("avg_word_length", String.format("%.2f", avgWordLen).toDouble())
          .put("estimated_reading_minutes", String.format("%.1f", readingMin).toDouble())
          .put("approx_tokens", (resolvedText.length / 4.0).toInt().coerceAtLeast(1))
          .toString(2)
      }
      "key_phrases" -> {
        val counts = mutableMapOf<String, Int>()
        Regex("""[a-zA-Z][a-zA-Z0-9'-]{2,}""").findAll(resolvedText.lowercase()).forEach { match ->
          val token = match.value.trim('\'', '-')
          if (token.length >= 3 && token !in STOPWORDS) {
            counts[token] = (counts[token] ?: 0) + 1
          }
        }
        val topArr = JSONArray()
        counts.entries
          .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
          .take(15)
          .forEach { (term, count) ->
            topArr.put(JSONObject().put("term", term).put("count", count))
          }
        JSONObject()
          .put("unique_terms", counts.size)
          .put("top_terms", topArr)
          .toString(2)
      }
      "outline" -> {
        val headings = resolvedText.lines()
          .map { it.trim() }
          .filter { it.startsWith("#") || (it.length in 4..80 && it.endsWith(":")) }
        val arr = JSONArray()
        if (headings.isNotEmpty()) {
          headings.take(25).forEach { arr.put(it) }
        } else {
          resolvedText.split(Regex("""\n\s*\n"""))
            .map { it.trim().replace(Regex("""\s+"""), " ") }
            .filter { it.isNotBlank() }
            .take(15)
            .forEachIndexed { idx, para ->
              arr.put("Section ${idx + 1}: ${para.take(120)}")
            }
        }
        JSONObject().put("outline_items", arr.length()).put("outline", arr).toString(2)
      }
      "extract_actions" -> {
        val candidates = resolvedText.lines()
          .map { it.trim() }
          .filter { it.length >= 6 && ACTION_LINE_REGEX.containsMatchIn(it) }
          .take(25)
        val arr = JSONArray()
        candidates.forEach { arr.put(it) }
        JSONObject().put("action_count", candidates.size).put("actions", arr).toString(2)
      }
      else -> throw IllegalArgumentException("Invalid action '$action'. Use outline, key_phrases, extract_actions, or stats.")
    }
  }

  fun runCodeUtility(args: JSONObject): String {
    val op = args.optString("operation").lowercase().trim()
    val text = args.optString("text")
    require(text.isNotEmpty() || op == "regex_replace") { "Parameter 'text' is required." }

    return when (op) {
      "regex_match" -> {
        val pattern = args.optString("pattern")
        require(pattern.isNotBlank()) { "Parameter 'pattern' is required for regex_match." }
        val regex = Regex(pattern)
        val arr = JSONArray()
        regex.findAll(text).take(50).forEach { m ->
          val groups = JSONArray()
          m.groupValues.drop(1).forEach { groups.put(it) }
          arr.put(
            JSONObject()
              .put("match", m.value)
              .put("start", m.range.first)
              .put("groups", groups)
          )
        }
        JSONObject().put("count", arr.length()).put("matches", arr).toString(2)
      }
      "regex_replace" -> {
        val pattern = args.optString("pattern")
        require(pattern.isNotBlank()) { "Parameter 'pattern' is required for regex_replace." }
        val replacement = args.optString("replacement")
        val updated = Regex(pattern).replace(text, replacement)
        JSONObject().put("output", updated.take(4000)).toString(2)
      }
      "extract_urls" -> {
        val urls = URL_REGEX.findAll(text).map { it.value }.distinct().take(50).toList()
        val arr = JSONArray()
        urls.forEach { arr.put(it) }
        JSONObject().put("count", urls.size).put("urls", arr).toString(2)
      }
      "markdown_headings" -> {
        val arr = JSONArray()
        Regex("""^(#{1,6})\s+(.+)$""", RegexOption.MULTILINE).findAll(text).forEach { m ->
          arr.put(
            JSONObject()
              .put("level", m.groupValues[1].length)
              .put("title", m.groupValues[2].trim())
          )
        }
        JSONObject().put("count", arr.length()).put("headings", arr).toString(2)
      }
      "parse_url" -> {
        val parsed = URL(text.trim())
        val queryParams = JSONObject()
        val rawQuery = parsed.query.orEmpty()
        if (rawQuery.isNotBlank()) {
          rawQuery.split("&").forEach { pair ->
            val parts = pair.split("=", limit = 2)
            val k = URLDecoder.decode(parts[0], StandardCharsets.UTF_8.name())
            val v = if (parts.size > 1) URLDecoder.decode(parts[1], StandardCharsets.UTF_8.name()) else ""
            queryParams.put(k, v)
          }
        }
        JSONObject()
          .put("protocol", parsed.protocol)
          .put("host", parsed.host)
          .put("port", parsed.port)
          .put("path", parsed.path)
          .put("fragment", parsed.ref ?: "")
          .put("query_params", queryParams)
          .toString(2)
      }
      "csv_to_json" -> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
        require(lines.size >= 2) { "CSV needs at least a header row and one data row." }
        val headers = splitCsvLine(lines.first())
        val arr = JSONArray()
        for (line in lines.drop(1).take(100)) {
          val cols = splitCsvLine(line)
          val obj = JSONObject()
          headers.forEachIndexed { idx, h ->
            obj.put(h.ifBlank { "col_$idx" }, cols.getOrElse(idx) { "" })
          }
          arr.put(obj)
        }
        JSONObject().put("rows", arr.length()).put("data", arr).toString(2)
      }
      "json_to_csv" -> {
        val arr = JSONArray(text.trim())
        require(arr.length() > 0) { "JSON array must contain at least one object." }
        val keys = linkedSetOf<String>()
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          val it = obj.keys()
          while (it.hasNext()) keys.add(it.next())
        }
        val keyList = keys.toList()
        val csv = buildString {
          appendLine(keyList.joinToString(",") { escapeCsv(it) })
          for (i in 0 until arr.length().coerceAtMost(100)) {
            val obj = arr.getJSONObject(i)
            appendLine(keyList.joinToString(",") { k -> escapeCsv(obj.optString(k, "")) })
          }
        }.trim()
        JSONObject().put("rows", arr.length()).put("csv", csv).toString(2)
      }
      else -> throw IllegalArgumentException(
        "Invalid operation '$op'. Use regex_match, regex_replace, csv_to_json, json_to_csv, extract_urls, markdown_headings, or parse_url."
      )
    }
  }

  fun runWebExtract(httpClient: OkHttpClient, args: JSONObject): String {
    val url = args.optString("url").trim()
    require(url.startsWith("https://")) { "Only secure https:// URLs are allowed for web_extract." }
    val maxChars = args.optInt("max_chars", 3500).coerceIn(500, 6000)

    val req = Request.Builder()
      .url(url)
      .header("User-Agent", "LocalForge-Android/1.0")
      .header("Accept", "text/html,application/xhtml+xml,text/plain,application/json;q=0.9,*/*;q=0.8")
      .build()

    httpClient.newCall(req).execute().use { resp ->
      val contentType = resp.header("Content-Type").orEmpty().lowercase()
      val raw = resp.body?.string().orEmpty()
      val titleMatch = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE).find(raw)
      val title = decodeHtmlEntities(titleMatch?.groupValues?.get(1).orEmpty().trim())

      val cleaned = if ("html" in contentType || raw.contains("<html", ignoreCase = true) || raw.contains("<body", ignoreCase = true)) {
        raw
          .replace(Regex("""<!--[\s\S]*?-->"""), " ")
          .replace(Regex("""<(script|style|noscript|svg|head)[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE), " ")
          .replace(Regex("""<(br|p|div|li|h[1-6]|tr)\b[^>]*>""", RegexOption.IGNORE_CASE), "\n")
          .replace(Regex("""<[^>]+>"""), " ")
          .let { decodeHtmlEntities(it) }
          .lines()
          .map { it.trim().replace(Regex("""[ \t]+"""), " ") }
          .filter { it.isNotBlank() }
          .joinToString("\n")
      } else {
        raw.trim()
      }

      return JSONObject()
        .put("url", url)
        .put("status_code", resp.code)
        .put("title", title)
        .put("content_length", cleaned.length)
        .put("truncated", cleaned.length > maxChars)
        .put("text", cleaned.take(maxChars))
        .toString(2)
    }
  }

  suspend fun runClipboardTool(context: Context, args: JSONObject): String =
    withContext(Dispatchers.Main) {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
      when (args.optString("action").lowercase().trim()) {
        "read" -> {
          val clip = cm.primaryClip
          val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
          } else {
            ""
          }
          JSONObject()
            .put("action", "read")
            .put("has_text", text.isNotBlank())
            .put("text", text.take(4000))
            .toString(2)
        }
        "write" -> {
          val text = args.optString("text")
          require(text.isNotEmpty()) { "Parameter 'text' is required for action=write." }
          cm.setPrimaryClip(ClipData.newPlainText("LocalForge", text))
          JSONObject()
            .put("action", "write")
            .put("status", "copied")
            .put("characters", text.length)
            .toString(2)
        }
        else -> throw IllegalArgumentException("Invalid action. Use 'read' or 'write'.")
      }
    }

  suspend fun runDeviceAction(context: Context, args: JSONObject): String =
    withContext(Dispatchers.Main) {
      val action = args.optString("action").lowercase().trim()
      when (action) {
        "share_text" -> {
          val text = args.optString("text").trim()
          require(text.isNotBlank()) { "Parameter 'text' is required for share_text." }
          val title = args.optString("title").trim().ifBlank { "Shared from LocalForge" }
          val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
          }
          val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          context.startActivity(chooser)
          JSONObject().put("status", "launched").put("action", action).put("title", title).toString(2)
        }
        "open_url" -> {
          val url = args.optString("url").trim()
          require(url.startsWith("https://") || url.startsWith("http://")) {
            "Parameter 'url' must start with https:// or http://"
          }
          val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          context.startActivity(intent)
          JSONObject().put("status", "launched").put("action", action).put("url", url).toString(2)
        }
        "email_draft" -> {
          val email = args.optString("email").trim()
          val subject = args.optString("title").trim()
          val body = args.optString("text").trim()
          val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:$email")
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          context.startActivity(intent)
          JSONObject().put("status", "launched").put("action", action).put("to", email).toString(2)
        }
        "calendar_event" -> {
          val title = args.optString("title").trim().ifBlank { "Agent Event" }
          val description = args.optString("text").trim()
          val location = args.optString("location").trim()
          val startMs = args.optLong("start_ms", System.currentTimeMillis() + 3_600_000L)
          val durationMin = args.optLong("duration_minutes", 60L).coerceIn(5L, 1440L)
          val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (description.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (location.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMs + durationMin * 60_000L)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          context.startActivity(intent)
          JSONObject().put("status", "launched").put("action", action).put("title", title).toString(2)
        }
        else -> throw IllegalArgumentException("Invalid action '$action'. Use share_text, open_url, calendar_event, or email_draft.")
      }
    }

  private fun splitCsvLine(line: String): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
      val c = line[i]
      when {
        c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
          current.append('"')
          i++
        }
        c == '"' -> inQuotes = !inQuotes
        c == ',' && !inQuotes -> {
          result.add(current.toString().trim())
          current.clear()
        }
        else -> current.append(c)
      }
      i++
    }
    result.add(current.toString().trim())
    return result
  }

  private fun escapeCsv(value: String): String {
    return if (value.contains(',') || value.contains('"') || value.contains('\n')) {
      "\"${value.replace("\"", "\"\"")}\""
    } else {
      value
    }
  }

  private fun decodeHtmlEntities(input: String): String = input
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&mdash;", "—")
    .replace("&ndash;", "–")
}
