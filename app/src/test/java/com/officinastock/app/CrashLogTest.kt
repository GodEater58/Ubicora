package com.officinastock.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 4.27.1: the error of a closing is shown once at the next start, then forgotten. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class CrashLogTest {
    @Test fun theLastErrorIsKeptAndReadOnce() {
        val c = RuntimeEnvironment.getApplication()
        assertNull(CrashLog.take(c))
        CrashLog.record(c, IllegalArgumentException("Cannot coerce value to an empty range"))
        val report = CrashLog.take(c)!!
        assertTrue(report.startsWith("Ubicora "))
        // 4.31: the class and the code lines, never the message (it can hold values of the archive).
        assertTrue(report.contains("java.lang.IllegalArgumentException"))
        assertTrue(report.contains("\tat "))
        assertFalse(report.contains("Cannot coerce"))
        assertNull(CrashLog.take(c))
    }

    @Test fun aCauseIsKeptWithoutItsMessage() {
        val report = CrashLog.trace(RuntimeException("SELECT * FROM items WHERE name='Segreto'",
            IllegalStateException("valore 42")))
        assertTrue(report.contains("java.lang.RuntimeException"))
        assertTrue(report.contains("Caused by: java.lang.IllegalStateException"))
        assertFalse(report.contains("Segreto"))
        assertFalse(report.contains("valore 42"))
    }
}
