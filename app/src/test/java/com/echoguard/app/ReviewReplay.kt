package com.echoguard.app

import com.echoguard.app.core.audio.NoiseReviewFilter
import com.echoguard.app.core.audio.QueueRetryAudio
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
                "filter", "views", "window" -> {
                    val bytes = Base64.getDecoder().decode(fields[1])
                    val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val samples = ShortArray(input.remaining())
                    input.get(samples)
                    if (fields[0] == "window") {
                        println(QueueClues.windowSamples(samples))
                        return@forEachLine
                    }
                    input.rewind()
                    val filtered = NoiseReviewFilter.process(samples)
                    input.put(filtered)
                    val first = Base64.getEncoder().encodeToString(bytes)
                    if (fields[0] == "filter") {
                        println(first)
                    } else {
                        val slow = QueueRetryAudio.slower(filtered)
                        val data = ByteBuffer.allocate(slow.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                        data.asShortBuffer().put(slow)
                        println(first + "\t" + Base64.getEncoder().encodeToString(data.array()))
                    }
                }
                "compare", "letters", "delivery", "current" -> {
                    val keyword = fields[1]
                    val text = fields.drop(2).map { String(Base64.getDecoder().decode(it), Charsets.UTF_8) }
                    val observation = QueueObservation(text[0], text[1], text[2], text[3],
                        text[4].lines(), text[5].lines(), text[6], text[7])
                    val current = fields[0] == "current"
                    val delivery = fields[0] == "delivery" || current
                    val verdicts = listOf(
                        QueueComparison.decide(observation, keyword, strict = false, mainOnly = true),
                        QueueComparison.decide(observation, keyword, strict = false),
                        QueueComparison.decide(observation, keyword, strict = true, retry = false, deliveryRules = delivery,
                            requireCallEvidence = current),
                        QueueComparison.decide(observation, keyword, strict = true, deliveryRules = delivery,
                            requireCallEvidence = current)
                    )
                    val output = if (fields[0] == "letters") verdicts + QueueComparison.decide(
                        observation, keyword, strict = true, letterReview = true, deliveryRules = false
                    ) else verdicts
                    println(output.joinToString("\t") { it.decision.name + "," + it.path + "," + it.attemptedRetry })
                }
                "shared" -> {
                    val groups = fields.drop(1).map { it.split(",").filter(String::isNotEmpty) }
                    println(QueueClues.sharedReading(groups[0], groups[1]).orEmpty())
                }
                "clues" -> {
                    println(fields.drop(1).map {
                        val text = String(Base64.getDecoder().decode(it), Charsets.UTF_8)
                        QueueClues.extract(text).joinToString(",")
                    }.joinToString("\t"))
                }
                "skip" -> {
                    val task = WatchTask("probe", fields[1], TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
                    val text = String(Base64.getDecoder().decode(fields[2]), Charsets.UTF_8)
                    println(QueueDelivery.skipNoise(text, listOf(task), 0, false))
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
