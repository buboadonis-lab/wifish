package com.wifish.app

import com.wifish.app.engine.RootShellExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the hardened shell executor. The regression being pinned:
 * a command that hangs (e.g. an interactive `su` prompt) must be killed at the
 * timeout instead of blocking the caller (previously the monitor loop) forever.
 */
class RootShellExecutorTest {

    @Test
    fun executeLocalCapturesStdoutAndExitCode() {
        val res = RootShellExecutor.executeLocal("echo wifish-ok", 5L)
        assertTrue("expected success, got exit=${res.exitCode} stderr=${res.stderr}", res.isSuccess)
        assertEquals("wifish-ok", res.stdout)
    }

    @Test
    fun executeLocalTimesOutAndReturnsPromptly() {
        val startMs = System.currentTimeMillis()
        val res = RootShellExecutor.executeLocal("sleep 10", 1L)
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals(-1, res.exitCode)
        assertTrue(
            "timeout must return promptly, took ${elapsedMs}ms",
            elapsedMs < 6_000L
        )
    }

    @Test
    fun executeLocalNonZeroExitIsReported() {
        val res = RootShellExecutor.executeLocal("echo out; echo err 1>&2; exit 3", 5L)
        assertEquals(3, res.exitCode)
        assertEquals("out", res.stdout)
        assertEquals("err", res.stderr)
    }
}
