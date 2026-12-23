package com.pulsetrack.app.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.pulsetrack.app.MainActivity
import com.pulsetrack.app.data.DayReport
import com.pulsetrack.app.domain.formatDuration
import com.pulsetrack.app.pulse
import com.pulsetrack.app.work.RefreshWorker

private val Background = Color(0xFF0D0F14)
private val White = ColorProvider(Color(0xFFF2F4F8))
private val Muted = ColorProvider(Color(0xFF9AA3B2))
private val Accent = ColorProvider(Color(0xFF7C9CFF))

private fun style(size: Int, color: ColorProvider = White, bold: Boolean = false) = TextStyle(
    color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
)

@Composable
private fun Shell(content: @Composable ColumnScope.() -> Unit) {
    Column(
        GlanceModifier.fillMaxSize().background(Background).cornerRadius(24.dp).padding(14.dp),
        content = content,
    )
}

class ReportWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = context.pulse.repo
        provideContent {
            val day = repo.today()
            val report by remember(day) { repo.dayReport(day) }.collectAsState(DayReport())
            Shell {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>())) {
                        Text(formatDuration(report.total), style = style(24, bold = true))
                        Text("Reels ${report.reels} · Shorts ${report.shorts}", style = style(12, Accent))
                    }
                    Text("↻", GlanceModifier.padding(8.dp).clickable(actionRunCallback<RefreshAction>()), style(22, Accent))
                }
                val top = report.categories.entries.take(3)
                val max = top.firstOrNull()?.value?.coerceAtLeast(1) ?: 1
                top.forEach { (category, ms) ->
                    Spacer(GlanceModifier.height(6.dp))
                    Text("${category.label}  ${formatDuration(ms)}", style = style(11, Muted))
                    LinearProgressIndicator(
                        ms.toFloat() / max, GlanceModifier.fillMaxWidth().height(5.dp),
                        color = Accent, backgroundColor = ColorProvider(Color(0xFF222733)),
                    )
                }
            }
        }
    }
}

private val TaskId = ActionParameters.Key<Long>("task")

class TasksWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = context.pulse.repo
        provideContent {
            val day = repo.today()
            val tasks by remember(day) { repo.dao.tasks(day) }.collectAsState(emptyList())
            Shell {
                Text(
                    "Today ${tasks.count { it.done }}/${tasks.size}",
                    GlanceModifier.clickable(actionStartActivity<MainActivity>()), style(15, bold = true),
                )
                if (tasks.isEmpty()) Text("No tasks yet. Tap the title to add one.", style = style(12, Muted))
                LazyColumn {
                    items(tasks, itemId = { it.id }) { task ->
                        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            CheckBox(
                                checked = task.done,
                                onCheckedChange = actionRunCallback<ToggleAction>(actionParametersOf(TaskId to task.id)),
                                text = task.title,
                                modifier = GlanceModifier.defaultWeight().padding(vertical = 4.dp),
                                style = style(13, if (task.done) Muted else White),
                            )
                            val launch: Intent? = task.targetPackage?.let(context.packageManager::getLaunchIntentForPackage)
                            if (launch != null) {
                                Text("Open", GlanceModifier.padding(6.dp).clickable(actionStartActivity(launch)), style(12, Accent))
                            }
                        }
                    }
                }
            }
        }
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        RefreshWorker.refresh(context)
}

class ToggleAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.pulse.repo.dao.toggleTask(parameters[TaskId] ?: return)
        TasksWidget().update(context, glanceId)
    }
}

class ReportWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ReportWidget()
}

class TasksWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TasksWidget()
}
