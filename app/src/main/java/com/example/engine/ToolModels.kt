package com.example.engine

import org.json.JSONArray
import org.json.JSONObject

data class ToolParamSpec(
  val name: String,
  val type: String, // "string", "number", "boolean", "object"
  val description: String,
  val required: Boolean = true,
)

data class ToolDefinition(
  val name: String,
  val description: String,
  val category: String, // "Compute", "Device", "Storage", "Network", "Data", "Custom"
  val parameters: List<ToolParamSpec>,
  val sampleArgsJson: String,
  val isBuiltIn: Boolean = true,
  val isEnabled: Boolean = true,
  val executionMode: String = "NATIVE", // "NATIVE", "HTTP_GET", "HTTP_POST", "TEMPLATE"
  val endpointUrl: String = "",
  val outputTemplate: String = "",
) {
  fun toSchemaJson(): JSONObject {
    val props = JSONObject()
    val requiredArr = JSONArray()
    for (param in parameters) {
      props.put(
        param.name,
        JSONObject().apply {
          put("type", param.type)
          put("description", param.description)
        }
      )
      if (param.required) requiredArr.put(param.name)
    }
    return JSONObject().apply {
      put("name", name)
      put("description", description)
      put(
        "parameters",
        JSONObject().apply {
          put("type", "object")
          put("properties", props)
          put("required", requiredArr)
        }
      )
    }
  }
}

data class ParsedToolCall(
  val name: String,
  val argumentsJson: String,
  val rawBlock: String,
)

data class ToolExecutionResult(
  val toolName: String,
  val isSuccess: Boolean,
  val outputJson: String,
  val durationMs: Long,
)

data class ToolTraceStep(
  val stepIndex: Int,
  val toolName: String,
  val argumentsJson: String,
  val resultJson: String,
  val isSuccess: Boolean,
  val durationMs: Long,
  val status: String = if (isSuccess) "OK" else "ERROR", // "RUNNING", "OK", "ERROR"
)

object ToolJsonCodec {
  fun encodeParams(params: List<ToolParamSpec>): String {
    val arr = JSONArray()
    for (p in params) {
      arr.put(
        JSONObject().apply {
          put("name", p.name)
          put("type", p.type)
          put("description", p.description)
          put("required", p.required)
        }
      )
    }
    return arr.toString()
  }

  fun decodeParams(json: String): List<ToolParamSpec> = runCatching {
    val arr = JSONArray(json)
    buildList {
      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        add(
          ToolParamSpec(
            name = obj.optString("name"),
            type = obj.optString("type", "string"),
            description = obj.optString("description"),
            required = obj.optBoolean("required", true),
          )
        )
      }
    }
  }.getOrDefault(emptyList())

  fun encodeTraces(traces: List<ToolTraceStep>): String {
    val arr = JSONArray()
    for (t in traces) {
      arr.put(
        JSONObject().apply {
          put("stepIndex", t.stepIndex)
          put("toolName", t.toolName)
          put("argumentsJson", t.argumentsJson)
          put("resultJson", t.resultJson)
          put("isSuccess", t.isSuccess)
          put("durationMs", t.durationMs)
          put("status", t.status)
        }
      )
    }
    return arr.toString()
  }

  fun decodeTraces(json: String): List<ToolTraceStep> = runCatching {
    if (json.isBlank()) return emptyList()
    val arr = JSONArray(json)
    buildList {
      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        add(
          ToolTraceStep(
            stepIndex = obj.optInt("stepIndex", i + 1),
            toolName = obj.optString("toolName"),
            argumentsJson = obj.optString("argumentsJson", "{}"),
            resultJson = obj.optString("resultJson", "{}"),
            isSuccess = obj.optBoolean("isSuccess", true),
            durationMs = obj.optLong("durationMs", 0L),
            status = obj.optString("status", if (obj.optBoolean("isSuccess", true)) "OK" else "ERROR"),
          )
        )
      }
    }
  }.getOrDefault(emptyList())

  fun prettyJson(raw: String): String = runCatching {
    val trimmed = raw.trim()
    when {
      trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
      trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
      else -> raw
    }
  }.getOrDefault(raw)
}
