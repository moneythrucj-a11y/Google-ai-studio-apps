package com.example.engine

import com.example.data.local.LocalNoteDao
import com.example.data.local.LocalNoteEntity
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Built-in free, zero-API-key Novel & Script Writing Research Agent toolkit.
 * - `web_research`: Wikipedia factual research, Open Library book/trope lookup, Datamuse wordcraft.
 * - `story_writer_tool`: Beat sheets, character dossiers, Fountain/screenplay formatter,
 *   readability/pacing analyzer, and Story Bible persistence in local Room notes.
 */
object WritingResearchTools {
  val DEFINITIONS: List<ToolDefinition> = listOf(
    ToolDefinition(
      name = "web_research",
      description = "Research real-world facts, historical eras, books, tropes, and sensory vocabulary using free public APIs (Wikipedia, Open Library, Datamuse — no API key required).",
      category = "Writing",
      parameters = listOf(
        ToolParamSpec("source", "string", "One of: wikipedia, openlibrary, datamuse"),
        ToolParamSpec("query", "string", "Topic, historical term, book theme, or seed word"),
        ToolParamSpec("mode", "string", "For datamuse: similar, synonym, adjective, rhyme, triggers", required = false),
        ToolParamSpec("limit", "number", "Max results to return (1-10, default 5)", required = false),
      ),
      sampleArgsJson = """{"source":"wikipedia","query":"1920s deep sea diving bell","limit":3}""",
    ),
    ToolDefinition(
      name = "story_writer_tool",
      description = "Novel & screenplay craft engine + Story Bible manager. Generate Save the Cat / 3-Act / Hero's Journey / 5-Act beat sheets, build character sheets, format raw scenes into Fountain screenplay format, analyze prose readability/pacing, or save/list Story Bible research dossiers.",
      category = "Writing",
      parameters = listOf(
        ToolParamSpec("action", "string", "One of: beat_sheet, character_sheet, format_screenplay, readability_check, save_research, list_bible"),
        ToolParamSpec("title", "string", "Story/character/research title", required = false),
        ToolParamSpec("framework", "string", "For beat_sheet: save_the_cat, three_act, heros_journey, five_act", required = false),
        ToolParamSpec("genre", "string", "Story genre (e.g. noir thriller, sci-fi drama)", required = false),
        ToolParamSpec("logline", "string", "One-sentence premise or research summary", required = false),
        ToolParamSpec("text", "string", "Raw scene text, prose draft, or research findings", required = false),
        ToolParamSpec("source_url", "string", "Citation URL (for save_research)", required = false),
        ToolParamSpec("protagonist", "string", "Lead character name (optional)", required = false),
        ToolParamSpec("role", "string", "Character role (protagonist, antagonist, mentor, ally)", required = false),
        ToolParamSpec("want", "string", "Character's external goal", required = false),
        ToolParamSpec("need", "string", "Character's internal emotional need", required = false),
        ToolParamSpec("flaw", "string", "Character's fatal flaw or misbelief", required = false),
        ToolParamSpec("voice", "string", "Dialogue style, rhythm, or verbal quirks", required = false),
        ToolParamSpec("tag", "string", "Filter tag for list_bible (research, character, outline, script)", required = false),
        ToolParamSpec("save", "boolean", "Save generated output to local Story Bible (default true for sheets/research)", required = false),
      ),
      sampleArgsJson = """{"action":"format_screenplay","title":"Neon Rain","text":"INT. RAIN-SOAKED ALLEY - NIGHT\nNeon reflects off broken glass.\nMARA\n(whispering)\nYou're late. They already swept the dock.\nCOLE\nThen we take the diving bell before dawn."}""",
    ),
  )

  fun runWebResearch(httpClient: OkHttpClient, args: JSONObject): String {
    val source = args.optString("source", "wikipedia").lowercase().trim()
    val query = args.optString("query").trim()
    require(query.isNotBlank()) { "Parameter 'query' is required." }
    val limit = args.optInt("limit", 5).coerceIn(1, 10)

    return when (source) {
      "wikipedia", "wiki" -> searchWikipedia(httpClient, query, limit)
      "openlibrary", "books" -> searchOpenLibrary(httpClient, query, limit)
      "datamuse", "words", "thesaurus" -> searchDatamuse(
        httpClient,
        query,
        args.optString("mode", "similar").lowercase().trim(),
        limit.coerceAtLeast(10).coerceAtMost(20),
      )
      else -> throw IllegalArgumentException("Unsupported source '$source'. Use wikipedia, openlibrary, or datamuse.")
    }
  }

  private fun searchWikipedia(httpClient: OkHttpClient, query: String, limit: Int): String {
    val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
    val searchUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=$limit&format=json&utf8=1"
    val searchJson = JSONObject(getHttps(httpClient, searchUrl))
    val hits = searchJson.optJSONObject("query")?.optJSONArray("search") ?: JSONArray()

    val results = JSONArray()
    for (i in 0 until hits.length()) {
      val hit = hits.optJSONObject(i) ?: continue
      val title = hit.optString("title")
      val snippet = hit.optString("snippet").replace(Regex("<[^>]+>"), "").trim()
      val slug = URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8.name())

      val summaryExtract = if (i == 0) {
        runCatching {
          val sumUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/$slug"
          val sumJson = JSONObject(getHttps(httpClient, sumUrl))
          sumJson.optString("extract").take(1400)
        }.getOrDefault(snippet)
      } else {
        snippet
      }

      results.put(
        JSONObject()
          .put("title", title)
          .put("summary", summaryExtract)
          .put("url", "https://en.wikipedia.org/wiki/${title.replace(' ', '_')}")
      )
    }
    return JSONObject()
      .put("source", "wikipedia")
      .put("query", query)
      .put("count", results.length())
      .put("results", results)
      .toString(2)
  }

  private fun searchOpenLibrary(httpClient: OkHttpClient, query: String, limit: Int): String {
    val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
    val url = "https://openlibrary.org/search.json?q=$encoded&limit=$limit&fields=title,author_name,first_publish_year,subject,key"
    val json = JSONObject(getHttps(httpClient, url))
    val docs = json.optJSONArray("docs") ?: JSONArray()
    val results = JSONArray()
    for (i in 0 until docs.length()) {
      val doc = docs.optJSONObject(i) ?: continue
      val authors = doc.optJSONArray("author_name") ?: JSONArray()
      val authorList = JSONArray()
      for (a in 0 until minOf(authors.length(), 3)) authorList.put(authors.optString(a))
      val subjects = doc.optJSONArray("subject") ?: JSONArray()
      val subjList = JSONArray()
      for (s in 0 until minOf(subjects.length(), 5)) subjList.put(subjects.optString(s))
      val key = doc.optString("key")
      results.put(
        JSONObject()
          .put("title", doc.optString("title"))
          .put("authors", authorList)
          .put("first_publish_year", doc.optInt("first_publish_year", 0).takeIf { it > 0 } ?: JSONObject.NULL)
          .put("subjects", subjList)
          .put("url", if (key.isNotBlank()) "https://openlibrary.org$key" else "")
      )
    }
    return JSONObject()
      .put("source", "openlibrary")
      .put("query", query)
      .put("count", results.length())
      .put("results", results)
      .toString(2)
  }

  private fun searchDatamuse(httpClient: OkHttpClient, query: String, mode: String, limit: Int): String {
    val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
    val param = when (mode) {
      "synonym", "syn" -> "rel_syn"
      "adjective", "adj" -> "rel_jjb"
      "rhyme" -> "rel_rhy"
      "triggers", "sensory" -> "rel_trg"
      else -> "ml"
    }
    val url = "https://api.datamuse.com/words?$param=$encoded&max=$limit"
    val arr = JSONArray(getHttps(httpClient, url))
    val words = JSONArray()
    for (i in 0 until arr.length()) {
      val item = arr.optJSONObject(i) ?: continue
      words.put(item.optString("word"))
    }
    return JSONObject()
      .put("source", "datamuse")
      .put("mode", mode)
      .put("query", query)
      .put("words", words)
      .toString(2)
  }

  suspend fun runStoryWriterTool(noteDao: LocalNoteDao, args: JSONObject): String {
    val action = args.optString("action").lowercase().trim()
    return when (action) {
      "beat_sheet" -> buildBeatSheet(noteDao, args)
      "character_sheet" -> buildCharacterSheet(noteDao, args)
      "format_screenplay" -> formatScreenplay(noteDao, args)
      "readability_check" -> analyzeReadability(args)
      "save_research" -> saveResearch(noteDao, args)
      "list_bible" -> listBible(noteDao, args)
      else -> throw IllegalArgumentException(
        "Invalid action '$action'. Use: beat_sheet, character_sheet, format_screenplay, readability_check, save_research, list_bible."
      )
    }
  }

  private suspend fun buildBeatSheet(noteDao: LocalNoteDao, args: JSONObject): String {
    val title = args.optString("title").trim().ifBlank { "Untitled Story" }
    val framework = args.optString("framework", "save_the_cat").lowercase().trim()
    val genre = args.optString("genre").trim().ifBlank { "Drama" }
    val protagonist = args.optString("protagonist").trim().ifBlank { "The Protagonist" }
    val logline = args.optString("logline").trim().ifBlank { "A compelling turning point forces $protagonist to change." }
    val save = args.optBoolean("save", true)

    val beats: List<Pair<String, String>> = when (framework) {
      "three_act", "3_act" -> listOf(
        "Act I • Hook (0-5%)" to "Establish $protagonist's ordinary world and genre tone ($genre).",
        "Act I • Inciting Incident (10-12%)" to "The disruption tied to: $logline",
        "Act I • Plot Point 1 (25%)" to "$protagonist commits to the central quest with no easy return.",
        "Act II • Rising Action (25-50%)" to "Allies, escalating obstacles, and rules of the world.",
        "Act II • Midpoint Shift (50%)" to "Major revelation raises stakes from survival to personal cost.",
        "Act II • Dark Crisis (75%)" to "Worst setback strips away $protagonist's crutch or plan.",
        "Act III • Climax (85-95%)" to "Decisive confrontation resolving external & internal conflict.",
        "Act III • Resolution (95-100%)" to "Echo image showing how $protagonist and the world transformed.",
      )
      "heros_journey", "hero" -> listOf(
        "1. Ordinary World" to "Introduce $protagonist and what feels missing.",
        "2. Call to Adventure" to "The problem surfaces: $logline",
        "3. Refusal of the Call" to "Fear or duty makes $protagonist hesitate.",
        "4. Meeting the Mentor" to "Guidance, tool, or warning prepares the leap.",
        "5. Crossing the Threshold" to "$protagonist enters the unfamiliar world.",
        "6. Tests, Allies & Enemies" to "Rules, loyalty checks, and early reversals.",
        "7. Approach to Inmost Cave" to "Preparations before the central danger.",
        "8. The Ordeal" to "Brush with defeat forces rebirth at the midpoint.",
        "9. Reward (Seizing the Sword)" to "Truth or advantage won through sacrifice.",
        "10. The Road Back" to "Consequences pursue $protagonist toward home.",
        "11. Resurrection" to "Final high-stakes test proves inner growth.",
        "12. Return with Elixir" to "New wisdom restores or reshapes the world.",
      )
      "five_act", "5_act" -> listOf(
        "Teaser / Cold Open" to "Punchy $genre hook dropping straight into tension.",
        "Act I • Setup" to "Central problem launches: $logline",
        "Act II • Escalation" to "$protagonist investigates/adapts; complications stack.",
        "Act III • Reversal" to "Plan collapses or hidden agenda flips the episode.",
        "Act IV • Low Point & Pivot" to "Personal sacrifice forces a bold final gambit.",
        "Act V • Climax & Tag" to "Resolve main arc and plant next-chapter hook.",
      )
      else -> listOf(
        "1. Opening Image (1%)" to "Visual snapshot of $protagonist before transformation.",
        "2. Theme Stated (5%)" to "A line hinting at the moral lesson of this $genre story.",
        "3. Set-Up (1-10%)" to "Key relationships, daily stakes, and missing piece.",
        "4. Catalyst (10%)" to "Inciting event: $logline",
        "5. Debate (10-20%)" to "$protagonist weighs the risk of stepping forward.",
        "6. Break into Two (20%)" to "Active choice to enter the new arena.",
        "7. B Story (22%)" to "Relationship mirroring the core theme.",
        "8. Fun & Games (20-50%)" to "Deliver the core promise of the premise.",
        "9. Midpoint (50%)" to "False victory or false defeat with ticking clock.",
        "10. Bad Guys Close In (50-75%)" to "External pressure and internal cracks compound.",
        "11. All Is Lost (75%)" to "Whiff of death; old strategy fails completely.",
        "12. Dark Night of the Soul (75-80%)" to "$protagonist confronts their deepest flaw.",
        "13. Break into Three (80%)" to "Synthesis of A & B story unlocks the true plan.",
        "14. Finale (80-99%)" to "Execute the climax, proving genuine change.",
        "15. Final Image (100%)" to "Mirror of Opening Image showing the transformed world.",
      )
    }

    val beatsArray = JSONArray()
    val markdown = buildString {
      appendLine("Framework: $framework | Genre: $genre | Lead: $protagonist")
      appendLine("Logline: $logline")
      appendLine()
      beats.forEach { (name, desc) ->
        appendLine("• $name — $desc")
        beatsArray.put(JSONObject().put("beat", name).put("guide", desc))
      }
    }

    var savedId: Long? = null
    if (save) {
      savedId = noteDao.insert(
        LocalNoteEntity(
          title = "[Outline] $title",
          content = markdown.trim(),
          tags = "outline,${framework.replace('_', '-')},${genre.lowercase().replace(' ', '-')}",
        )
      )
    }

    return JSONObject().apply {
      put("title", title)
      put("framework", framework)
      put("genre", genre)
      put("beat_count", beats.size)
      put("beats", beatsArray)
      if (savedId != null) put("saved_bible_id", savedId)
    }.toString(2)
  }

  private suspend fun buildCharacterSheet(noteDao: LocalNoteDao, args: JSONObject): String {
    val name = args.optString("title").ifBlank { args.optString("protagonist") }.trim().ifBlank { "Unnamed Character" }
    val role = args.optString("role", "protagonist").trim()
    val want = args.optString("want").trim().ifBlank { "Define external measurable goal" }
    val need = args.optString("need").trim().ifBlank { "Define hidden internal growth need" }
    val flaw = args.optString("flaw").trim().ifBlank { "Define misbelief or fatal blind spot" }
    val voice = args.optString("voice").trim().ifBlank { "Define cadence, vocabulary, and subtext habits" }
    val arcSummary = args.optString("logline").trim().ifBlank { args.optString("text").trim() }
    val save = args.optBoolean("save", true)

    val formatted = buildString {
      appendLine("Role: $role")
      appendLine("External Want: $want")
      appendLine("Internal Need: $need")
      appendLine("Fatal Flaw / Misbelief: $flaw")
      appendLine("Dialogue Voice: $voice")
      if (arcSummary.isNotBlank()) appendLine("Notes / Arc: $arcSummary")
    }.trim()

    var savedId: Long? = null
    if (save) {
      savedId = noteDao.insert(
        LocalNoteEntity(
          title = "[Character] $name",
          content = formatted,
          tags = "character,${role.lowercase().replace(' ', '-')}",
        )
      )
    }

    return JSONObject().apply {
      put("character", name)
      put("role", role)
      put("want", want)
      put("need", need)
      put("flaw", flaw)
      put("voice", voice)
      if (arcSummary.isNotBlank()) put("arc_notes", arcSummary)
      if (savedId != null) put("saved_bible_id", savedId)
    }.toString(2)
  }

  private suspend fun formatScreenplay(noteDao: LocalNoteDao, args: JSONObject): String {
    val title = args.optString("title").trim().ifBlank { "Untitled Scene" }
    val rawText = args.optString("text").trim()
    require(rawText.isNotBlank()) { "Parameter 'text' with raw scene lines is required." }
    val save = args.optBoolean("save", false)

    val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
    val formattedLines = mutableListOf<String>()
    var dialogueLines = 0
    var actionLines = 0
    var sceneCount = 0

    for (line in lines) {
      val upper = line.uppercase(Locale.US)
      val isHeading = upper.startsWith("INT.") || upper.startsWith("EXT.") ||
        upper.startsWith("INT/EXT") || upper.startsWith("EST.")
      val isTransition = upper.endsWith("TO:") && line == upper
      val isParen = line.startsWith("(") && line.endsWith(")")
      val isCharacterCue = !isHeading && !isTransition && !isParen &&
        line.length in 2..36 &&
        line == upper &&
        !line.endsWith(".") && !line.endsWith("!") && !line.endsWith("?")

      when {
        isHeading -> {
          sceneCount++
          if (formattedLines.isNotEmpty()) formattedLines.add("")
          formattedLines.add(upper)
          formattedLines.add("")
        }
        isTransition -> {
          formattedLines.add("")
          formattedLines.add("                                        $upper")
          formattedLines.add("")
        }
        isCharacterCue -> {
          formattedLines.add("")
          formattedLines.add("                    $upper")
        }
        isParen -> {
          formattedLines.add("              $line")
        }
        else -> {
          val prev = formattedLines.lastOrNull().orEmpty()
          val followsCue = prev.startsWith("                    ") || prev.startsWith("              (")
          if (followsCue) {
            dialogueLines++
            formattedLines.add("          $line")
          } else {
            actionLines++
            formattedLines.add(line)
          }
        }
      }
    }

    val screenplay = formattedLines.joinToString("\n")
    val wordCount = rawText.split(Regex("\\s+")).count { it.isNotBlank() }
    val estPages = (formattedLines.size / 52.0).coerceAtLeast(0.1)
    val estSeconds = (estPages * 60.0).toInt().coerceAtLeast(10)
    val totalLines = (dialogueLines + actionLines).coerceAtLeast(1)
    val dialoguePct = (dialogueLines * 100) / totalLines

    var savedId: Long? = null
    if (save) {
      savedId = noteDao.insert(
        LocalNoteEntity(
          title = "[Script] $title",
          content = screenplay,
          tags = "script,scene",
        )
      )
    }

    return JSONObject().apply {
      put("title", title)
      put("scene_count", sceneCount)
      put("word_count", wordCount)
      put("estimated_pages", String.format(Locale.US, "%.2f", estPages))
      put("estimated_runtime_seconds", estSeconds)
      put("dialogue_ratio_percent", dialoguePct)
      put("formatted_screenplay", screenplay)
      if (savedId != null) put("saved_bible_id", savedId)
    }.toString(2)
  }

  private fun analyzeReadability(args: JSONObject): String {
    val text = args.optString("text").trim()
    require(text.isNotBlank()) { "Parameter 'text' is required for readability_check." }
    val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
    val wordCount = words.size
    val sentences = text.split(Regex("[.!?]+")).count { it.trim().isNotEmpty() }.coerceAtLeast(1)
    val avgSentenceWords = wordCount.toDouble() / sentences
    val adverbCount = words.count {
      val clean = it.lowercase(Locale.US).replace(Regex("[^a-z]"), "")
      clean.length > 4 && clean.endsWith("ly") &&
        clean !in setOf("early", "family", "only", "reply", "apply", "supply", "belly", "jolly", "daily")
    }
    val passiveMarkers = Regex("""\b(was|were|been|being|is|are)\s+\w+ed\b""", RegexOption.IGNORE_CASE)
      .findAll(text).count()
    val dialogueChars = Regex(""""[^"]*"""").findAll(text).sumOf { it.value.length }
    val dialoguePct = ((dialogueChars * 100.0) / text.length.coerceAtLeast(1)).toInt().coerceIn(0, 100)
    val novelPages = wordCount / 250.0
    val readMinutes = (wordCount / 230.0).coerceAtLeast(0.1)

    val pacing = when {
      avgSentenceWords <= 11.0 -> "Crisp & fast-paced (thriller/action rhythm)"
      avgSentenceWords <= 18.0 -> "Balanced & readable (commercial prose)"
      else -> "Dense & lyrical (literary/slow-burn cadence)"
    }

    return JSONObject()
      .put("word_count", wordCount)
      .put("sentence_count", sentences)
      .put("avg_words_per_sentence", String.format(Locale.US, "%.1f", avgSentenceWords))
      .put("estimated_novel_pages", String.format(Locale.US, "%.2f", novelPages))
      .put("estimated_read_minutes", String.format(Locale.US, "%.1f", readMinutes))
      .put("dialogue_percent", dialoguePct)
      .put("adverb_count", adverbCount)
      .put("passive_voice_hints", passiveMarkers)
      .put("pacing_assessment", pacing)
      .toString(2)
  }

  private suspend fun saveResearch(noteDao: LocalNoteDao, args: JSONObject): String {
    val title = args.optString("title").trim().ifBlank { "Research Dossier" }
    val findings = args.optString("text").ifBlank { args.optString("logline") }.trim()
    require(findings.isNotBlank()) { "Parameter 'text' (research findings) is required." }
    val sourceUrl = args.optString("source_url").trim()
    val extraTag = args.optString("tag").trim().lowercase()
    val tags = listOf("research", extraTag).filter { it.isNotBlank() }.distinct().joinToString(",")
    val body = buildString {
      appendLine(findings)
      if (sourceUrl.isNotBlank()) {
        appendLine()
        append("Source: $sourceUrl")
      }
    }.trim()
    val id = noteDao.insert(
      LocalNoteEntity(
        title = "[Research] $title",
        content = body,
        tags = tags,
      )
    )
    return JSONObject()
      .put("status", "saved")
      .put("bible_id", id)
      .put("title", title)
      .put("tags", tags)
      .toString(2)
  }

  private suspend fun listBible(noteDao: LocalNoteDao, args: JSONObject): String {
    val tagFilter = args.optString("tag").trim().lowercase()
    val notes = if (tagFilter.isBlank()) noteDao.getAll() else noteDao.search(tagFilter)
    val arr = JSONArray()
    notes.forEach { n ->
      arr.put(
        JSONObject()
          .put("id", n.id)
          .put("title", n.title)
          .put("tags", n.tags)
          .put("preview", n.content.take(280))
      )
    }
    return JSONObject()
      .put("filter_tag", tagFilter.ifBlank { "all" })
      .put("count", notes.size)
      .put("entries", arr)
      .toString(2)
  }

  private fun getHttps(httpClient: OkHttpClient, url: String): String {
    require(url.startsWith("https://")) { "Only secure HTTPS research endpoints allowed." }
    val request = Request.Builder()
      .url(url)
      .header("User-Agent", "LocalForge-Android/1.0 (https://github.com/localforge; research-tool)")
      .build()
    httpClient.newCall(request).execute().use { response ->
      if (!response.isSuccessful) error("Research API HTTP ${response.code}")
      return response.body?.string() ?: error("Empty research response")
    }
  }
}
