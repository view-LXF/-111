package com.echoguard.app

import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.ui.screens.TaskDraft
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskComposerTest {
    private val events = mutableListOf<String>()
    private val save: (String, TaskCategory, Int?) -> Unit = { word, type, ttl ->
        events += "save $word $type $ttl"
    }
    private val next: (String, TaskCategory, Int?) -> Unit = { word, type, ttl ->
        events += "next $word $type $ttl"
    }
    private val start = { events += "start" }

    @Test fun keyboardDoneKeepsOtherCandidatesAndNeverStartsListening() {
        TaskDraft(" Ａ３８ ", TaskCategory.QUEUE_NUMBER, "60")
            .save(primary = false, onSave = save, onContinue = next, onStart = start)
        TaskDraft("Ｇ７０１２", TaskCategory.STATION_GATE, "180")
            .save(primary = false, onSave = save, onStart = start)
        assertEquals(listOf("next A38 QUEUE_NUMBER 60", "save G7012 STATION_GATE 180"), events)
    }

    @Test fun explicitStartSavesOnlyTheSelectedCandidateFirst() {
        TaskDraft("B106", TaskCategory.QUEUE_NUMBER, "15")
            .save(primary = true, onSave = save, onContinue = next, onStart = start)
        assertEquals(listOf("save B106 QUEUE_NUMBER 15", "start"), events)
    }

    @Test fun invalidFieldsNeitherSaveNorAdvanceNorStart() {
        for (primary in listOf(true, false)) {
            for (minutes in listOf("", "0", "1441")) {
                TaskDraft("D27", TaskCategory.QUEUE_NUMBER, minutes).save(primary, save, next, start)
            }
            TaskDraft("  ", TaskCategory.PERSONAL_NAME, "60").save(primary, save, next, start)
        }
        assertEquals(emptyList<String>(), events)
    }

    @Test fun saveWithoutStartPreservesNamesAndIgnoresThePreviousTime() {
        TaskDraft(" 小Ａ ", TaskCategory.PERSONAL_NAME, "")
            .save(primary = true, onSave = save)
        assertEquals(listOf("save 小Ａ PERSONAL_NAME null"), events)
    }
}
