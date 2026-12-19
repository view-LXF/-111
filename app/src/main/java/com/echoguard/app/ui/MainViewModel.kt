package com.echoguard.app.ui

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.echoguard.app.EchoGuardApplication
import com.echoguard.app.core.ai.SampleTicketBitmapGenerator
import com.echoguard.app.core.domain.ExtractedTaskCandidate
import com.echoguard.app.core.domain.HazardDirection
import com.echoguard.app.core.ai.QueueSource
import com.echoguard.app.core.ai.ProbeResult
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.MonitoringMode
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.service.EchoGuardAudioService
import com.echoguard.app.state.EchoGuardRepository
import kotlinx.coroutines.flow.StateFlow

/**
 * 主界面 ViewModel，统一向 Jetpack Compose 界面暴露不可变 UI 状态与操作意图。
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo: EchoGuardRepository =
        (application as EchoGuardApplication).repository

    val uiState: StateFlow<EchoGuardRepository.UiState> = repo.uiState

    fun selectMonitoringMode(mode: MonitoringMode) = repo.selectMonitoringMode(mode)

    fun toggleMonitoring(currentlyMonitoring: Boolean) {
        val ctx = getApplication<Application>()
        runCatching {
            if (currentlyMonitoring) EchoGuardAudioService.stopService(ctx) else EchoGuardAudioService.startService(ctx)
        }.onFailure { repo.reportError("无法开始监听，请回到首页重试：" + it.message) }
    }

    fun setWaveformVisible(visible: Boolean) = repo.setWaveformVisible(visible)

    fun refreshEnvironment() = repo.refreshDeviceEnvironment()

    fun replayLast5Seconds(useEnhanced: Boolean = true) =
        repo.replayLast5SecondsAudio(useEnhanced)

    fun replayRetroactive2Seconds(useEnhanced: Boolean = true) =
        repo.replayRetroactive2SecondsAudio(useEnhanced)

    fun replayEventAudio(eventId: String, useEnhanced: Boolean) =
        repo.replayEventAudio(eventId, useEnhanced)

    fun stopPlayback() = repo.stopAudioPlayback()

    fun clearRingBuffer() = repo.clearAudioRingBuffer()

    fun dismissCapsule() = repo.dismissActiveCapsule()

    fun submitFeedback(eventId: String, accurate: Boolean) =
        repo.submitEventFeedback(eventId, accurate)

    fun completeAlertTask(eventId: String) = repo.completeAlertTask(eventId)

    fun applySuggestedChange(eventId: String) =
        repo.applySuggestedTaskChange(eventId)

    fun addTask(keyword: String, category: TaskCategory, ttlMinutes: Int?) =
        repo.addWatchTask(keyword, category, ttlMinutes)

    fun toggleTask(taskId: String) = repo.toggleTaskActive(taskId)

    fun removeTasks(ids: Set<String>) = repo.removeWatchTasks(ids)

    fun updateTask(taskId: String, keyword: String, category: TaskCategory, ttlMinutes: Int?) =
        repo.updateWatchTask(taskId, keyword, category, ttlMinutes)

    fun restoreTasks(tasks: List<WatchTask>) = repo.restoreWatchTasks(tasks)

    fun clearPitchLogs() = repo.clearPitchLogs()

    fun clearCalibrationHistory() = repo.clearCalibrationHistory()

    fun processImageUriForOcr(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val bitmap = try {
                withContext(Dispatchers.IO) { ctx.contentResolver.decodeImage(uri, 2048) }
            } catch (error: Exception) {
                discardCapture(uri)
                if (error is CancellationException) throw error
                repo.reportError("无法读取票据图片：" + error.message)
                return@launch
            }
            repo.runOfflineTicketOcr(bitmap).invokeOnCompletion { discardCapture(uri) }
        }
    }

    fun discardCapture(uri: Uri) {
        val ctx = getApplication<Application>()
        if (uri.authority == ctx.packageName + ".fileprovider")
            runCatching { ctx.contentResolver.delete(uri, null, null) }
    }

    fun clearError() = repo.clearError()
    fun resetTaskReview(id: String) = repo.resetTaskReview(id)
    fun retryModels() = repo.bootstrapOfflineModels()
    fun rotatePairingCode() = repo.rotatePairingCode()

    fun handleSharedText(text: String) = repo.runOfflineTextExtraction(text)

    fun runSampleTicketOcr(type: SampleTicketBitmapGenerator.SampleType) =
        repo.runSampleTicketOcr(type)

    fun confirmOcrCandidate(candidate: ExtractedTaskCandidate) =
        repo.confirmOcrCandidate(candidate)

    fun clearPendingOcr() = repo.clearPendingOcrCandidates()

    fun setManualPocketSimulation(enabled: Boolean) =
        repo.setManualPocketSimulation(enabled)

    fun setLanSyncEnabled(enabled: Boolean) =
        repo.setLanSyncEnabled(enabled)

    fun testDirectionalAlert(direction: HazardDirection) =
        repo.testDirectionalAlert(direction)

    suspend fun readRecentCalls() = repo.readRecentCalls()

    suspend fun probeQueue(source: QueueSource): ProbeResult = repo.probeQueue(source)
    fun previewQueueSample(source: QueueSource) = repo.previewQueueSample(source)
    fun runQueueComparison() = repo.runQueueComparison()

    fun runPitchScenario1() = repo.runPitchScenario1AntiInterference()

    fun runPitchScenario2() = repo.runPitchScenario2FuzzySubtleCheck()

    fun runPitchScenarioDialect() = repo.runPitchScenarioDialectCheck()

    fun runPitchScenario3(direction: HazardDirection) =
        repo.runPitchScenario3DirectionalHazard(direction)

    fun updateScenarioControl(transform: (EchoGuardRepository.ScenarioControlState) -> EchoGuardRepository.ScenarioControlState) =
        repo.updateScenarioControl(transform)
}
