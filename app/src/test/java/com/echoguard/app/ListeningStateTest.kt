package com.echoguard.app

import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.state.EchoGuardRepository.ScenarioControlState
import com.echoguard.app.state.EchoGuardRepository.UiState
import com.echoguard.app.state.needsMaintenance
import com.echoguard.app.state.restoredTasks
import com.echoguard.app.core.domain.HotwordSemanticParser.quickCategory
import com.echoguard.app.ui.screens.formatDeadline
import com.echoguard.app.ui.screens.listeningTargets
import com.echoguard.app.ui.screens.playbackRemainingMs
import com.echoguard.app.ui.screens.remainingMinutesForEditor
import com.echoguard.app.ui.screens.quickDurations
import com.echoguard.app.ui.screens.replayLabel
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningStateTest {
    private val number = WatchTask("n", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = 2000)
    private val name = WatchTask("p", "小明", TaskCategory.PERSONAL_NAME, expiresAtMs = null)

    @Test fun hidesPausedAndExpiredTargets() {
        val targets = listeningTargets(listOf(number, name.copy(isActive = false)),
            ScenarioControlState(enablePersonalName = false), 2000)
        assertEquals(emptyList<WatchTask>(), targets.active)
        assertEquals(emptyList<WatchTask>(), targets.blocked)
    }

    @Test fun disabledCategoriesAreNotAdvertisedAsListening() {
        val gate = number.copy(id = "g", keyword = "12B", category = TaskCategory.STATION_GATE)
        val custom = name.copy(id = "c", category = TaskCategory.CUSTOM)
        val targets = listeningTargets(listOf(number, name, gate, custom),
            ScenarioControlState(enableQueueAndStation = false), 1000)
        assertEquals(listOf(name, custom), targets.active)
        assertEquals(listOf(number, gate), targets.blocked)
    }

    @Test fun keepsReviewOnlyTargetsAndRespectsNameSwitch() {
        val review = number.copy(manualReviewOnly = true)
        val targets = listeningTargets(listOf(name, review), ScenarioControlState(enablePersonalName = false), 1000)
        assertEquals(listOf(review), targets.active)
        assertEquals(listOf(name), targets.blocked)
    }

    @Test fun audioExpiresOrMayBeEvictedEarly() {
        val event = AlertEvent("e", "A38", "n", "A38", "A38", 1f, MatchLevel.HIGH_CONFIDENCE, timestampMs = 1000)
        assertEquals(15000L, event.playbackRemainingMs(900))
        assertEquals(1L, event.playbackRemainingMs(15999))
        assertEquals(0L, event.playbackRemainingMs(16000))
        assertEquals(0L, event.copy(hasCachedAudio = false).playbackRemainingMs(1500))
    }

    @Test fun showsNextDayWhenTaskSpansMidnight() {
        val zone = ZoneId.of("Asia/Shanghai")
        val date = LocalDate.of(2026, 12, 31)
        val midnight = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals("23:59 结束", formatDeadline(midnight - 1L, zone, date))
        assertEquals("明天 00:00 结束", formatDeadline(midnight, zone, date))
    }

    @Test fun editingNeverRoundsTheLastMinuteDownToZero() {
        assertEquals(1, remainingMinutesForEditor(1100L, 1000L))
        assertEquals(60, remainingMinutesForEditor(3600000L, 3000L))
        assertEquals(1440, remainingMinutesForEditor(86400000L, 0L))
    }

    @Test fun replayFollowsActualBufferAndStopsAtFiveSeconds() {
        assertEquals("等待录音", replayLabel(false, 0f))
        assertEquals("重听片段", replayLabel(false, .4f))
        assertEquals("重听 2 秒", replayLabel(false, 2.9f))
        assertEquals("重听 5 秒", replayLabel(false, 14f))
        assertEquals("停止回放", replayLabel(true, 0f))
    }

    @Test fun eachTimedCategoryOffersItsDefaultAndNamesStayPermanent() {
        for (category in TaskCategory.entries) {
            val options = category.quickDurations()
            if (category == TaskCategory.PERSONAL_NAME) assertEquals(emptyList<Int>(), options)
            else {
                assertEquals(3, options.distinct().size)
                assertEquals(true, category.defaultTtlMinutes in options)
            }
        }
    }

    @Test fun idlePhoneDoesNotPollButSavedTasksAndSnapshotsKeepTheirOwnLifetimes() {
        val idle = UiState(tasks = listOf(number))
        assertEquals(false, idle.needsMaintenance())
        assertEquals(true, idle.copy(isMonitoring = true).needsMaintenance())
        assertEquals(true, idle.copy(isLanSyncEnabled = true).needsMaintenance())
        val event = AlertEvent("demo", "A38", "n", "A38", "请取餐", .8f, MatchLevel.FUZZY_SUSPECT,
            hasCachedAudio = true)
        assertEquals(true, idle.copy(recentEvents = listOf(event)).needsMaintenance())
        assertEquals(true, idle.copy(activeCapsuleEvent = event).needsMaintenance())
        assertEquals(false, idle.copy(recentEvents = listOf(event.copy(hasCachedAudio = false))).needsMaintenance())
    }

    @Test fun bulkUndoPreservesStateAndSkipsExpiredOrRecreatedTasks() {
        val paused = name.copy(isActive = false, manualReviewOnly = true)
        val removed = listOf(number, paused)
        assertEquals(removed, restoredTasks(emptyList(), removed, 1000))
        assertEquals(listOf(paused), restoredTasks(emptyList(), removed, 2000))
        val replacement = number.copy(id = "new", keyword = "a38")
        assertEquals(listOf(paused, replacement), restoredTasks(listOf(replacement), removed, 1000))
    }

    @Test fun quickEntryRecognizesTravelCodesAndKeepsTheOriginalKeyword() {
        assertEquals(TaskCategory.STATION_GATE, quickCategory("g1205"))
        assertEquals(TaskCategory.STATION_GATE, quickCategory("检票口12B"))
        assertEquals(TaskCategory.STATION_GATE, quickCategory("MU5101"))
        assertEquals(TaskCategory.STATION_GATE, quickCategory("12B检票口"))
        assertEquals(TaskCategory.QUEUE_NUMBER, quickCategory("A042"))
        assertEquals(TaskCategory.QUEUE_NUMBER, quickCategory("318"))
        assertEquals(TaskCategory.CUSTOM, quickCategory("开始上课"))
    }
}
