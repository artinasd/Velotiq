package com.pira.veloce

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.junit.Assert.assertEquals
import org.junit.Test

class RefreshStateTest {
    @Test
    fun resolveRefreshPhaseHandlesEmptySuccessPartialAndFailure() {
        assertEquals(RefreshPhase.FAILED, resolveRefreshPhase(emptyList()))

        val ok1 = SourceRefreshOutcome("1", "Alpha", ok = true, serverCount = 12, previousCount = 10)
        val ok2 = SourceRefreshOutcome("2", "Beta", ok = true, serverCount = 4, previousCount = 4)
        val fail1 = SourceRefreshOutcome("3", "Gamma", ok = false, error = "Connection timed out.")
        val fail2 = SourceRefreshOutcome("4", "Delta", ok = false, error = "Server returned HTTP 500.")

        assertEquals(RefreshPhase.SUCCESS, resolveRefreshPhase(listOf(ok1)))
        assertEquals(RefreshPhase.SUCCESS, resolveRefreshPhase(listOf(ok1, ok2)))
        assertEquals(RefreshPhase.PARTIAL, resolveRefreshPhase(listOf(ok1, fail1)))
        assertEquals(RefreshPhase.FAILED, resolveRefreshPhase(listOf(fail1)))
        assertEquals(RefreshPhase.FAILED, resolveRefreshPhase(listOf(fail1, fail2)))
    }

    @Test
    fun refreshErrorSummaryMapsKnownExceptions() {
        assertEquals(
            "Server returned HTTP 404.",
            refreshErrorSummary(ImportError("Server returned HTTP 404.")),
        )
        assertEquals(
            "HTTPS redirected to insecure HTTP.",
            refreshErrorSummary(ImportError("HTTPS redirected to insecure HTTP.")),
        )
        assertEquals(
            "Subscription exceeds 4 MiB limit.",
            refreshErrorSummary(ImportError("Subscription exceeds 4 MiB limit.")),
        )
        assertEquals("Invalid subscription feed.", refreshErrorSummary(ImportError("")))
        assertEquals("Connection timed out.", refreshErrorSummary(SocketTimeoutException("timeout")))
        assertEquals(
            "Could not resolve server address.",
            refreshErrorSummary(UnknownHostException("example.invalid")),
        )
        assertEquals(
            "Secure connection (TLS) failed.",
            refreshErrorSummary(SSLException("handshake failed")),
        )
        assertEquals("Network connection failed.", refreshErrorSummary(IOException("reset")))
        assertEquals(
            "Invalid or empty server list.",
            refreshErrorSummary(IllegalStateException("empty")),
        )
    }
}
