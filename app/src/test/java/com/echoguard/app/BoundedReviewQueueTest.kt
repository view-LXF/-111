package com.echoguard.app

import com.echoguard.app.core.domain.BoundedReviewQueue
import org.junit.Assert.*
import org.junit.Test

class BoundedReviewQueueTest {
    @Test fun busyWorkerRetainsRecentWaitingAudioAndClearsEvictedData() {
        val queue = BoundedReviewQueue<ShortArray>(2) { it.fill(0) }
        val first = shortArrayOf(1)
        val second = shortArrayOf(2)
        val third = shortArrayOf(3)
        val fourth = shortArrayOf(4)
        val worker = queue.offer(first)!!
        assertNull(queue.offer(second))
        assertNull(queue.offer(third))
        assertNull(queue.offer(fourth))
        assertArrayEquals(shortArrayOf(0), second)
        assertSame(third, queue.next(worker.token))
        assertSame(fourth, queue.next(worker.token))
        assertNull(queue.next(worker.token))
    }

    @Test fun cancellationClearsWaitingButAnOldWorkerCannotAbortANewOne() {
        val queue = BoundedReviewQueue<ShortArray>(2) { it.fill(0) }
        val old = queue.offer(shortArrayOf(1))!!
        val dropped = shortArrayOf(2)
        queue.offer(dropped)
        queue.clearWaiting()
        assertArrayEquals(shortArrayOf(0), dropped)
        assertNull(queue.next(old.token))
        val fresh = queue.offer(shortArrayOf(3))!!
        val pending = shortArrayOf(4)
        queue.offer(pending)
        queue.abort(old.token)
        assertSame(pending, queue.next(fresh.token))
        val aborted = shortArrayOf(6)
        queue.offer(aborted)
        queue.abort(fresh.token)
        assertArrayEquals(shortArrayOf(0), aborted)
        assertNotNull(queue.offer(shortArrayOf(5)))
    }
}
