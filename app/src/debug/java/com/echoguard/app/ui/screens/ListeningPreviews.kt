package com.echoguard.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.DataProvenance
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.state.EchoGuardRepository.UiState
import com.echoguard.app.ui.components.EchoScreenBackground
import com.echoguard.app.ui.theme.EchoGuardTheme
import com.echoguard.app.ui.theme.EchoUiAppearance
import com.echoguard.app.ui.theme.EchoVisualStyle

// Only used by Android Studio. Previews never request permissions or start the service.
private fun waitingState() = UiState(
    areModelsReady = true,
    isMonitoring = true,
    inputRouteLabel = "手机麦克风",
    bufferedSeconds = 12f,
    waveformBars = List(36) { index ->
        listOf(.12f, .3f, .72f, .46f, .18f, .1f, .4f, .9f, .58f)[index % 9]
    },
    tasks = listOf(WatchTask("queue", "A38", TaskCategory.QUEUE_NUMBER)),
    livePartialSubtitle = "请 A38 号顾客到前台取餐。"
)

@Composable
private fun HomePreview(
    state: UiState,
    dark: Boolean = false,
    style: EchoVisualStyle = EchoVisualStyle.MINIMAL,
    elder: Boolean = false
) {
    val appearance = EchoUiAppearance(style = style, darkTheme = dark, elderMode = elder)
    EchoGuardTheme(darkTheme = dark, appearance = appearance) {
        EchoScreenBackground {
            HomeScreen(
                state = state, isDarkTheme = dark, onToggleMonitoring = {}, onReplay5s = {},
                onReadCalls = { error("预览不读取音频") },
                onCameraOcrClick = {}, onGalleryOcrClick = {}, onDismissOcrResult = {},
                onAddTask = { _, _, _ -> }, onToggleTask = {}, onRemoveTasks = {}, onOpenSettings = {},
                onSelectMode = {}, onReplayEvent = {}
            )
        }
    }
}

@Preview(name = "首屏·极简商务风", widthDp = 360, heightDp = 660, locale = "zh-rCN")
@Composable
private fun EmptyPreview() = HomePreview(UiState(areModelsReady = true), style = EchoVisualStyle.MINIMAL)

@Preview(name = "首屏·像素电玩风", widthDp = 360, heightDp = 660, locale = "zh-rCN")
@Composable
private fun PixelEmptyPreview() = HomePreview(UiState(areModelsReady = true), style = EchoVisualStyle.PIXEL)

@Preview(name = "首屏·少女樱粉风", widthDp = 360, heightDp = 660, locale = "zh-rCN")
@Composable
private fun PinkEmptyPreview() = HomePreview(UiState(areModelsReady = true), style = EchoVisualStyle.PINK)

@Preview(name = "首屏·老年大字模式", widthDp = 360, heightDp = 660, locale = "zh-rCN")
@Composable
private fun ElderEmptyPreview() = HomePreview(UiState(areModelsReady = true), elder = true)

@Preview(name = "等候叫号", widthDp = 390, heightDp = 706, locale = "zh-rCN")
@Composable
private fun WaitingPreview() = HomePreview(waitingState())

@Preview(name = "小屏大字监听", widthDp = 320, heightDp = 630, fontScale = 1.4f, locale = "zh-rCN")
@Composable
private fun GatePreview() = HomePreview(waitingState().copy(
    tasks = listOf(WatchTask("station", "12B检票口", TaskCategory.STATION_GATE)),
    livePartialSubtitle = "请前往 12B 检票口。"
))

@Preview(name = "深色多任务", widthDp = 360, heightDp = 640, locale = "zh-rCN")
@Composable
private fun MultiplePreview() {
    val state = waitingState()
    HomePreview(state.copy(tasks = state.tasks + WatchTask(
        "station", "12B检票口", TaskCategory.STATION_GATE, isActive = false
    )), dark = true)
}

@Preview(name = "核对与回放", widthDp = 360, heightDp = 640, locale = "zh-rCN")
@Composable
private fun ReviewPreview() {
    val event = AlertEvent(
        "example", "请核对 A38", "queue", "A38", "请 38 号顾客到前台取餐。",
        .78f, MatchLevel.FUZZY_SUSPECT, provenance = DataProvenance.DEMO_SIMULATION
    )
    EchoGuardTheme {
        EchoScreenBackground {
            AlertsScreen(
                state = waitingState().copy(recentEvents = listOf(event), livePartialSubtitle = ""),
                isDarkTheme = false, onToggleTheme = {}, onGoHome = {}, onReplay2s = {},
                onFeedback = { _, _ -> }, onReplayEvent = { _, _ -> }, onApplySuggestedChange = {}, onComplete = {}
            )
        }
    }
}
