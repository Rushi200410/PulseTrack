package com.pulsetrack.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pulsetrack.app.ai.AiClient
import com.pulsetrack.app.data.DayReport
import com.pulsetrack.app.data.TaskEntity
import com.pulsetrack.app.pulse
import com.pulsetrack.app.util.Export
import com.pulsetrack.app.work.RefreshWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    val repo = app.pulse.repo
    val prefs = app.pulse.prefs
    private val ai = AiClient(prefs)
    private val day = MutableStateFlow(repo.today())

    val report = day.flatMapLatest { repo.dayReport(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DayReport())
    val selectedDay = MutableStateFlow(repo.today())
    val selectedReport = selectedDay.flatMapLatest { repo.dayReport(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DayReport())

    fun moveDay(by: Int) {
        selectedDay.value = (selectedDay.value + by).coerceAtMost(repo.today())
    }

    fun deleteHistory() = run {
        repo.deleteHistory()
        RefreshWorker.updateWidgets(getApplication())
        message.value = "History deleted."
    }

    val tasks = day.flatMapLatest { repo.dao.tasks(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val coaching = day.flatMapLatest { repo.dao.report(it) }.map { it?.text.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val habits = MutableStateFlow<List<String>>(emptyList())
    val score = MutableStateFlow(100)
    val message = MutableStateFlow("")
    val busy = MutableStateFlow(false)
    val models = MutableStateFlow<List<String>>(emptyList())

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            busy.value = true
            runCatching { block() }.onFailure { message.value = it.message ?: "Something went wrong" }
            busy.value = false
        }
    }

    fun refresh() = run {
        day.value = repo.today()
        RefreshWorker.refresh(getApplication())
        analyzeNow()
    }

    private suspend fun analyzeNow() {
        val result = repo.insights()
        habits.value = result.habits
        score.value = result.score
    }

    fun analyzeLocal() = run {
        analyzeNow()
        repo.generateTasks()
        RefreshWorker.updateWidgets(getApplication())
    }

    fun analyzeAi() = run {
        ai.coach(repo)
        message.value = "Report ready. New tasks were added for tomorrow."
    }

    fun testConnection() = run {
        models.value = ai.models()
        message.value = "Connected. ${models.value.size} models available."
    }

    fun addTask(title: String) = run {
        if (title.isNotBlank()) repo.dao.insertTasks(listOf(TaskEntity(day = repo.today(), title = title.trim(), source = "Manual")))
        RefreshWorker.updateWidgets(getApplication())
    }

    fun toggle(id: Long) = run { repo.dao.toggleTask(id); RefreshWorker.updateWidgets(getApplication()) }
    fun delete(id: Long) = run { repo.dao.deleteTask(id); RefreshWorker.updateWidgets(getApplication()) }

    fun export(uri: Uri, csv: Boolean) = run {
        val report = repo.dayReport(selectedDay.value).first()
        val text = if (csv) Export.csv(report, repo::label) else Export.json(report, repo::label)
        getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
        message.value = "Exported."
    }
}
