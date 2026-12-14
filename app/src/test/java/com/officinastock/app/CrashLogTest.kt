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
        assertTrue(report.contains("IllegalArgumentException: Cannot coerce value to an empty range"))
        assertNull(CrashLog.take(c))
    }
}
