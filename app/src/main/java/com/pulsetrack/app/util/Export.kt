package com.pulsetrack.app.util

import com.pulsetrack.app.data.DayReport
import org.json.JSONArray
import org.json.JSONObject

object Export {
    /** Quotes a CSV cell and stops spreadsheet apps from running it as a formula. */
    private fun cell(value: Any): String {
        val s = value.toString()
        val safe = if (s.firstOrNull() in listOf('=', '+', '-', '@')) "'$s" else s
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }

    fun csv(report: DayReport, label: (String) -> String): String =
        "app,package,category,activity,start,end,durationMs,items\n" + report.segments.joinToString("\n") {
            listOf<Any>(
                label(it.packageName), it.packageName, it.category.label, it.subActivity,
                java.time.Instant.ofEpochMilli(it.start), java.time.Instant.ofEpochMilli(it.end), it.duration, it.items,
            ).joinToString(",", transform = ::cell)
        }

    fun json(report: DayReport, label: (String) -> String): String {
        val sessions = JSONArray()
        report.segments.forEach {
            sessions.put(
                JSONObject().put("app", label(it.packageName)).put("packageName", it.packageName)
                    .put("category", it.category.name).put("subActivity", it.subActivity)
                    .put("startTime", it.start).put("endTime", it.end).put("durationMs", it.duration)
                    .put("scrollOrItemCount", it.items)
            )
        }
        val bluetooth = JSONArray()
        report.bluetooth.forEach {
            bluetooth.put(
                JSONObject().put("name", it.name).put("type", it.type).put("startTime", it.startTime)
                    .put("endTime", it.endTime ?: JSONObject.NULL)
            )
        }
        return JSONObject().put("totalMs", report.total).put("sessions", sessions).put("bluetooth", bluetooth).toString(2)
    }
}
