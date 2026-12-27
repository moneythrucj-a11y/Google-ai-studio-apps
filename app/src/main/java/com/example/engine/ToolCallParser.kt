package com.example.engine

import org.json.JSONObject

object ToolCallParser {
  private val xmlToolCallRegex = Regex(
    """<tool_call>\s*(\{[\s\S]*?\})\s*</tool_call>""",
    setOf(RegexOption.IGNORE_CASE),
  )
  private val fencedToolCallRegex = Regex(
    """```(?:tool_call|json)\s*(\{[\s\S]*?"name"\s*:[\s\S]*?\})\s*```""",
    setOf(RegexOption.IGNORE_CASE),
  )
  private val bareJsonRegex = Regex(
    """(\{\s*"name"\s*:\s*"[^"]+"\s*,\s*"(?:arguments|parameters|args)"\s*:\s*\{[\s\S]*?\}\s*\})""",
  )

  fun buildSystemPrompt(
    basePrompt: String,
    enabledTools: List<ToolDefinition>,
    memoryContext: String = "",
    planContext: String = "",
  ): String {
    return buildString {
      appendLine(basePrompt.trim())
      if (memoryContext.isNotBlank()) {
        appendLine()
        appendLine("Relevant saved memory from user notes/history:")
        appendLine(memoryContext.trim())
      }
      if (planContext.isNotBlank()) {
        appendLine()
        appendLine("Active execution plan:")
        appendLine(planContext.trim())
      }
      if (enabledTools.isNotEmpty()) {
        val schemaLines = enabledTools.joinToString("\n") { "- ${it.toSchemaJson()}" }
        appendLine()
        appendLine("Available local tools (${enabledTools.size}):")
        appendLine(schemaLines)
        appendLine()
        appendLine("Tool calling protocol:")
        appendLine("1. To call a tool, output tag(s) like:")
        appendLine("<tool_call>{\"name\":\"tool_name\",\"arguments\":{\"key\":\"value\"}}</tool_call>")
        appendLine("2. You may emit multiple <tool_call> tags in one turn when tools are independent.")
        appendLine("3. After receiving <tool_result>{...}</tool_result>, either call more tools, self-correct if an error JSON includes required_parameters, or write your final clear answer.")
        appendLine("4. Never fabricate tool results or claim an action succeeded unless a tool returned success.")
      }
    }.trim()
  }

  fun parseFirstToolCall(modelOutput: String, allowedNames: Set<String>): ParsedToolCall? {
    return parseAllToolCalls(modelOutput, allowedNames).firstOrNull()
  }

  fun parseAllToolCalls(modelOutput: String, allowedNames: Set<String>): List<ParsedToolCall> {
    val matchers = listOf(xmlToolCallRegex, fencedToolCallRegex, bareJsonRegex)
    for (regex in matchers) {
      val collected = mutableListOf<ParsedToolCall>()
      val seen = mutableSetOf<String>()
      for (match in regex.findAll(modelOutput)) {
        val candidateJson = match.groupValues[1].trim()
        val parsed = runCatching {
          val obj = JSONObject(candidateJson)
          val name = obj.optString("name").trim()
          if (name.isBlank() || (allowedNames.isNotEmpty() && name !in allowedNames)) {
            return@runCatching null
          }
          val argsRaw = when {
            obj.has("arguments") -> obj.get("arguments")
            obj.has("parameters") -> obj.get("parameters")
            obj.has("args") -> obj.get("args")
            else -> JSONObject()
          }
          val argsJson = when (argsRaw) {
            is JSONObject -> argsRaw.toString()
            is String -> if (argsRaw.isBlank()) "{}" else argsRaw
            else -> "{}"
          }
          ParsedToolCall(
            name = name,
            argumentsJson = argsJson,
            rawBlock = match.value,
          )
        }.getOrNull()
        if (parsed != null) {
          val dedupeKey = "${parsed.name}::${parsed.argumentsJson}"
          if (seen.add(dedupeKey)) {
            collected.add(parsed)
          }
        }
      }
      if (collected.isNotEmpty()) return collected
    }
    return emptyList()
  }

  fun stripThinkingAndToolTags(text: String): String {
    return text
      .replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
      .replace(xmlToolCallRegex, "")
      .trim()
  }
}
