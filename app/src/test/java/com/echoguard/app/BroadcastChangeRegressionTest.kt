package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class BroadcastChangeRegressionTest(
    private val caseId: String,
    private val category: String,
    private val keyword: String,
    private val transcript: String,
    private val expectedMatch: String,
    private val expectedSuggestion: String
) {
    @Test fun matchAndChangeStayWithTheCorrectTask() {
        val task = WatchTask(caseId, keyword, TaskCategory.valueOf(category), expiresAtMs = null)
        val match = PinyinFuzzyMatcher.matchBest(transcript, listOf(task))
        assertEquals(caseId, expectedMatch, match?.level?.name ?: "NONE")
        val suggestion = BroadcastChangeDetector.detect(transcript, task, listOf(task))
        assertEquals(caseId, expectedSuggestion, suggestion?.keyword ?: "NONE")
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<String>> = BroadcastChangeRegressionTest::class.java.classLoader!!
            .getResourceAsStream("broadcast-changes.tsv")!!.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t').toTypedArray() }.toList()
            }
    }
}
