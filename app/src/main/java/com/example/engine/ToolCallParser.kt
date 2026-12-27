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

  fun buildSystemPrompt(basePrompt: String, enabledTools: List<ToolDefinition>): String {
    if (enabledTools.isEmpty()) return basePrompt
    val schemaLines = enabledTools.joinToString("\n") { "- ${it.toSchemaJson()}" }
    return buildString {
      appendLine(basePrompt.trim())
      appendLine()
      appendLine("Available local tools (${enabledTools.size}):")
      appendLine(schemaLines)
      appendLine()
      appendLine("Tool calling protocol:")
      appendLine("1. To call a tool, output ONLY a tag like:")
      appendLine("<tool_call>{\"name\":\"tool_name\",\"arguments\":{\"key\":\"value\"}}</tool_call>")
      appendLine("2. After the harness replies with <tool_result>{...}</tool_result>, either call another tool or write your final concise answer.")
      appendLine("3. Never fabricate tool results.")
    }.trim()
  }

  fun parseFirstToolCall(modelOutput: String, allowedNames: Set<String>): ParsedToolCall? {
    val matchers = listOf(xmlToolCallRegex, fencedToolCallRegex, bareJsonRegex)
    for (regex in matchers) {
      val matches = regex.findAll(modelOutput)
      for (match in matches) {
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
        if (parsed != null) return parsed
      }
    }
    return null
  }

  fun stripThinkingAndToolTags(text: String): String {
    return text
      .replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
      .replace(xmlToolCallRegex, "")
      .trim()
  }
}
