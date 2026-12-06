package com.taskpilot.ai.engine

import com.taskpilot.ai.data.AppJson
import com.taskpilot.ai.data.MacroAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Turns a plain-English instruction into a macro using the Claude API (user supplies their own key). */
object AiAssistant {
    private const val SYSTEM = """You convert user instructions into Android automation steps.
Reply with ONLY a JSON array, no prose, no code fences. Each element:
{"type":"TAP|LONG_PRESS|SWIPE|CLICK_TEXT|TYPE_TEXT|BACK|HOME|OPEN_APP|DELAY",
 "x":0,"y":0,"x2":0,"y2":0,"durationMs":60,"delayMs":600,"text":""}
Rules: delayMs is the wait before the step. Coordinates are screen pixels.
Prefer CLICK_TEXT (text = visible label) over coordinates whenever a label is known.
TYPE_TEXT enters text (in "text") into the focused input field. IMAGE_CLICK is NOT allowed (needs a captured picture).
OPEN_APP uses text = Android package name (e.g. com.android.chrome). SWIPE durationMs 250-500. Max 40 steps."""

    suspend fun generate(
        apiKey: String, model: String, prompt: String, width: Int, height: Int
    ): Result<List<MacroAction>> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank()) { "Add your API key first" }
            val body = JSONObject()
                .put("model", model).put("max_tokens", 2000)
                .put("system", SYSTEM + "\nScreen size: ${width}x$height px.")
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 20000; c.readTimeout = 60000
            c.setRequestProperty("x-api-key", apiKey)
            c.setRequestProperty("anthropic-version", "2023-06-01")
            c.setRequestProperty("content-type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val ok = c.responseCode in 200..299
            val txt = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
            if (!ok) error("API ${c.responseCode}: ${txt.take(160)}")
            val text = JSONObject(txt).getJSONArray("content").getJSONObject(0).getString("text")
            val json = "[" + text.substringAfter("[").substringBeforeLast("]") + "]"
            AppJson.decodeFromString<List<MacroAction>>(json)
        }
    }
}
