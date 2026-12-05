package com.echoguard.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.echoguard.app.EchoGuardApplication
import com.echoguard.app.core.ai.SampleTicketBitmapGenerator
import com.echoguard.app.core.domain.ExtractedTaskCandidate
import com.echoguard.app.core.domain.HazardDirection
import com.echoguard.app.core.domain.TaskCategory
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

    fun toggleMonitoring(currentlyMonitoring: Boolean) {
        val ctx = getApplication<Application>()
        runCatching {
            if (currentlyMonitoring) EchoGuardAudioService.stopService(ctx) else EchoGuardAudioService.startService(ctx)
        }.onFailure { repo.reportError("无法开始监听，请回到首页重试：" + it.message) }
    }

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

    fun applySuggestedChange(eventId: String) =
        repo.applySuggestedTaskChange(eventId)

    fun addTask(keyword: String, category: TaskCategory, ttlMinutes: Int?) =
        repo.addWatchTask(keyword, category, ttlMinutes)

    fun toggleTask(taskId: String) = repo.toggleTaskActive(taskId)

    fun removeTask(taskId: String) = repo.removeWatchTask(taskId)

    fun updateTask(taskId: String, keyword: String, category: TaskCategory, ttlMinutes: Int?) =
        repo.updateWatchTask(taskId, keyword, category, ttlMinutes)

    fun restoreTask(task: WatchTask) = repo.restoreWatchTask(task)

    fun clearPitchLogs() = repo.clearPitchLogs()

    fun clearCalibrationHistory() = repo.clearCalibrationHistory()

    fun processImageUriForOcr(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val bitmap = runCatching { withContext(Dispatchers.IO) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val scale = maxOf(info.size.width, info.size.height) / 2048f
                        if (scale > 1f) decoder.setTargetSize(
                            (info.size.width / scale).toInt().coerceAtLeast(1),
                            (info.size.height / scale).toInt().coerceAtLeast(1)
                        )
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val original = MediaStore.Images.Media.getBitmap(ctx.contentResolver, uri)
                    val ratio = 2048f / maxOf(original.width, original.height)
                    if (ratio < 1) {
                        val scaled = Bitmap.createScaledBitmap(
                            original,
                            (original.width * ratio).toInt().coerceAtLeast(1),
                            (original.height * ratio).toInt().coerceAtLeast(1),
                            true
                        )
                        if (scaled !== original) original.recycle()
                        scaled
                    } else original
                }
            } }.getOrElse { repo.reportError("无法读取票据图片：" + it.message); return@launch }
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

    fun runPitchScenario1() = repo.runPitchScenario1AntiInterference()

    fun runPitchScenario2() = repo.runPitchScenario2FuzzySubtleCheck()

    fun runPitchScenarioDialect() = repo.runPitchScenarioDialectCheck()

    fun runPitchScenario3(direction: HazardDirection) =
        repo.runPitchScenario3DirectionalHazard(direction)

    fun updateScenarioControl(transform: (EchoGuardRepository.ScenarioControlState) -> EchoGuardRepository.ScenarioControlState) =
        repo.updateScenarioControl(transform)
}
