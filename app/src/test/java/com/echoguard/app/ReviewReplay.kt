package com.echoguard.app

import com.echoguard.app.core.audio.NoiseReviewFilter
import com.echoguard.app.core.domain.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** 只供 scripts/replay-review.py 在桌面 JVM 调用，不进入安装包。 */
object ReviewReplay {
    @JvmStatic fun main(args: Array<String>) {
        println(QueueCallReview.vocabulary.joinToString("\t"))
        System.`in`.bufferedReader(Charsets.UTF_8).forEachLine { line ->
            val fields = line.split('\t')
            when (fields[0]) {
                "filter" -> {
                    val bytes = Base64.getDecoder().decode(fields[1])
                    val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val samples = ShortArray(input.remaining())
                    input.get(samples)
                    input.rewind()
                    input.put(NoiseReviewFilter.process(samples))
                    println(Base64.getEncoder().encodeToString(bytes))
                }
                "score" -> {
                    val (_, keyword, primary, raw, filtered) = fields
                    val task = WatchTask("probe", keyword, TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
                    val match = QueueCallReview.choose(primary, raw, filtered, listOf(task), 0L)
                    val plain = QueueNumberMatcher.match(primary, task)
                    println(listOf(QueueCallReview.identifier(raw).orEmpty(),
                        QueueCallReview.identifier(filtered).orEmpty(), match?.level?.name ?: "NONE",
                        plain?.level?.name ?: "NONE").joinToString("\t"))
                }
                else -> error("Unknown replay command")
            }
        }
    }
}
