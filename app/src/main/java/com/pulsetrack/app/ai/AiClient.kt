package com.pulsetrack.app.ai

import com.pulsetrack.app.data.DayReport
import com.pulsetrack.app.data.Prefs
import com.pulsetrack.app.data.ReportEntity
import com.pulsetrack.app.data.Repository
import com.pulsetrack.app.data.TaskEntity
import com.pulsetrack.app.domain.Category
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class AiClient(private val prefs: Prefs) {
    private val gemini get() = prefs.provider == "Gemini"
    private val base
        get() = when (prefs.provider) {
            "Gemini" -> "https://generativelanguage.googleapis.com/v1beta"
            "Groq" -> "https://api.groq.com/openai/v1"
            else -> prefs.baseUrl
        }

    private fun request(url: String, body: JSONObject?): JSONObject {
        require(url.startsWith("https://")) { "The base URL must start with https://" }
        require(prefs.apiKey.isNotBlank()) { "Save an API key first" }
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            if (gemini) c.setRequestProperty("x-goog-api-key", prefs.apiKey)
            else c.setRequestProperty("Authorization", "Bearer ${prefs.apiKey}")
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 300) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            check(code < 300) { "HTTP $code: ${text.take(250)}" }
            return JSONObject(text)
        } finally {
            c.disconnect()
        }
    }

    /** Also serves as "Test connection": it only succeeds with a working key. */
    suspend fun models(): List<String> = withContext(Dispatchers.IO) {
        val json = request("$base/models", null)
        val array = json.getJSONArray(if (gemini) "models" else "data")
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            if (gemini) o.getString("name").removePrefix("models/") else o.getString("id")
        }.filter { !gemini || it.startsWith("gemini") }.sorted()
    }

    private suspend fun complete(prompt: String): String = withContext(Dispatchers.IO) {
        require(prefs.model.isNotBlank()) { "Choose a model in Settings first" }
        if (gemini) {
            val body = JSONObject().put(
                "contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))),
            )
            val parts = request("$base/models/${prefs.model}:generateContent", body)
                .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }
        } else {
            val body = JSONObject().put("model", prefs.model)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            request("$base/chat/completions", body)
                .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }
    }

    /** Only totals and counts leave the phone: no screen text, no device names, no app names. */
    private fun summary(report: DayReport): JSONObject {
        val categories = JSONObject()
        report.categories.forEach { (c, ms) -> categories.put(c.name, ms / 60_000) }
        val activities = JSONObject()
        report.segments.filter { it.subActivity != "App" }.groupBy { it.subActivity }
            .forEach { (name, list) -> activities.put(name, list.sumOf { it.duration } / 60_000) }
        return JSONObject()
            .put("screenMinutes", report.total / 60_000)
            .put("categoryMinutes", categories)
            .put("activityMinutes", activities)
            .put("reelsCount", report.reels)
            .put("shortsCount", report.shorts)
            .put("averageVolumePercent", report.volume.first)
    }

    suspend fun coach(repo: Repository) {
        val day = repo.today()
        val prompt = "You are a kind, practical digital wellbeing coach. Using only this JSON of today's " +
            "phone use, reply with JSON only, no markdown, in the form " +
            "{\"report\":\"under 150 words\",\"tasks\":[{\"title\":\"short task\",\"category\":\"optional category key\",\"minutes\":0}]} " +
            "with 3 to 5 tasks for tomorrow. Category keys: ${Category.entries.joinToString { it.name }}. " +
            "Use category and minutes only for daily limits. Data: ${summary(repo.dayReport(day).first())}"
        val reply = complete(prompt)
        val json = JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
        repo.dao.saveReport(ReportEntity(day, json.getString("report")))
        val tasks = json.getJSONArray("tasks")
        repo.dao.insertTasks((0 until tasks.length()).map {
            val t = tasks.getJSONObject(it)
            TaskEntity(
                day = day + 1, title = t.getString("title"), source = "AI",
                category = Category.entries.firstOrNull { c -> c.name == t.optString("category") }?.name,
                targetMinutes = t.optInt("minutes"),
            )
        })
    }
}
