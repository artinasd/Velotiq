/**
 * Unit tests for batch and single-profile ping progress state and formatting.
 */
package com.pira.veloce

import org.junit.Assert.*
import org.junit.Test

class PingFeedbackTest {
    @Test
    fun computePingBatchProgressTracksInitialMidBatchAndCompletion() {
        val initial = computePingBatchProgress(total = 8, settledUnavailableByKey = emptyMap(), serial = 1L)
        assertEquals(PingBatchStatus.RUNNING, initial.status)
        assertEquals(0, initial.completed)
        assertEquals(8, initial.total)
        assertEquals(0, initial.unavailable)
        assertEquals(0f, initial.fraction, 0.0001f)
        assertEquals("Testing · 0/8 checked", formatPingBatchSubtitle(initial))

        val midSettled = mapOf(
            pingKey("subA", "1") to true,
            pingKey("subA", "2") to false,
            pingKey("subA", "3") to false,
            pingKey("subA", "5") to false,
        )
        val mid = computePingBatchProgress(total = 8, settledUnavailableByKey = midSettled, serial = 1L)
        assertEquals(4, mid.completed)
        assertEquals(8, mid.total)
        assertEquals(1, mid.unavailable)
        assertEquals(0.5f, mid.fraction, 0.0001f)
        assertEquals("Testing · 4/8 checked", formatPingBatchSubtitle(mid))

        val doneSettled = midSettled + mapOf(
            pingKey("subA", "4") to true,
            pingKey("subA", "6") to false,
            pingKey("subA", "7") to false,
            pingKey("subA", "8") to false,
        )
        val done = computePingBatchProgress(
            total = 8,
            settledUnavailableByKey = doneSettled,
            serial = 1L,
            status = PingBatchStatus.COMPLETED,
        )
        assertEquals(8, done.completed)
        assertEquals(2, done.unavailable)
        assertEquals(1f, done.fraction, 0.0001f)
        assertEquals("8 checked · 2 unavailable", formatPingBatchSubtitle(done))
    }

    @Test
    fun computePingBatchProgressGuardsZeroTotalAndDuplicateNodeIdsAcrossSources() {
        val empty = computePingBatchProgress(total = 0, settledUnavailableByKey = emptyMap(), serial = 2L)
        assertEquals(0f, empty.fraction, 0.0001f)

        val crossSource = mapOf(
            pingKey("subA", "shared") to false,
            pingKey("subB", "shared") to true,
        )
        val progress = computePingBatchProgress(total = 2, settledUnavailableByKey = crossSource, serial = 3L)
        assertEquals(2, progress.completed)
        assertEquals(1, progress.unavailable)
        assertEquals(1f, progress.fraction, 0.0001f)
    }

    @Test
    fun stopPingBatchProgressTransitionsOnlyRunningEntries() {
        val running = PingBatchProgress(PingBatchStatus.RUNNING, completed = 4, total = 8, unavailable = 1, serial = 7L)
        val stopped = stopPingBatchProgress(running)
        assertEquals(
            PingBatchProgress(PingBatchStatus.STOPPED, completed = 4, total = 8, unavailable = 1, serial = 7L),
            stopped,
        )
        assertEquals("Stopped · 4/8 checked", formatPingBatchSubtitle(stopped!!))

        val completed = PingBatchProgress(PingBatchStatus.COMPLETED, completed = 8, total = 8, unavailable = 2, serial = 8L)
        assertEquals(completed, stopPingBatchProgress(completed))
        assertEquals(stopped, stopPingBatchProgress(stopped))
        assertNull(stopPingBatchProgress(null))
    }

    @Test
    fun delayDistinguishesSingleAndBatchBusyStates() {
        val single = Delay(busy = true)
        assertTrue(single.busy)
        assertFalse(single.batch)
        assertEquals("Testing…", single.label)

        val batch = Delay(busy = true, batch = true)
        assertTrue(batch.busy)
        assertTrue(batch.batch)
        assertEquals("Testing…", batch.label)
    }

    @Test
    fun pruneSourcePingProgressDropsRemovedSources() {
        val node = Node("n1", "EU", "vless", "example.com", 443, """{"type":"vless"}""")
        val remaining = Profile(listOf(Source("subA", "A", "https://example.com/a", 1L, listOf(node))))
        val progress = mapOf(
            "subA" to PingBatchProgress(PingBatchStatus.COMPLETED, completed = 1, total = 1, serial = 1L),
            "subB" to PingBatchProgress(PingBatchStatus.STOPPED, completed = 2, total = 4, serial = 2L),
        )
        val pruned = pruneSourcePingProgress(progress, remaining)
        assertEquals(setOf("subA"), pruned.keys)
    }

    @Test
    fun isProvenUnavailablePingOnlyShowsNaAfterFailedProbe() {
        assertFalse(isProvenUnavailablePing(canTest = true, delay = null))
        assertFalse(isProvenUnavailablePing(canTest = false, delay = Delay(problem = "Failed")))
        assertFalse(isProvenUnavailablePing(canTest = true, delay = Delay(busy = true)))
        assertFalse(isProvenUnavailablePing(canTest = true, delay = Delay(busy = true, batch = true)))
        assertFalse(isProvenUnavailablePing(canTest = true, delay = Delay(median = 0)))
        assertFalse(isProvenUnavailablePing(canTest = true, delay = Delay(median = 120)))
        assertFalse(isProvenUnavailablePing(canTest = true, delay = Delay(problem = "Stopped")))

        assertTrue(isProvenUnavailablePing(canTest = true, delay = Delay(problem = "Failed")))
        assertTrue(isProvenUnavailablePing(canTest = true, delay = Delay(problem = "Timeout")))
        assertTrue(isProvenUnavailablePing(canTest = true, delay = Delay(median = -1)))
    }
}
