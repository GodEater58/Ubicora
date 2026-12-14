package com.officinastock.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 4.21.1: the fingerprint is good only for 7 days after the last PIN. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class BiometricLoginTest {
    private val day = 24L * 60 * 60 * 1000

    @Test fun thePinIsAskedAgainAfterSevenDays() {
        val c = RuntimeEnvironment.getApplication()
        assertFalse(BiometricLogin.pinStillFresh(c, 41, 1_000 * day))          // never typed: PIN first
        BiometricLogin.pinUsed(c, 41, 1_000 * day)
        assertTrue(BiometricLogin.pinStillFresh(c, 41, 1_000 * day + 6 * day))
        assertFalse(BiometricLogin.pinStillFresh(c, 41, 1_000 * day + 7 * day))
        assertFalse(BiometricLogin.pinStillFresh(c, 42, 1_000 * day))          // each profile on its own
    }

    @Test fun movingTheDateBackDoesNotStretchTheSevenDays() {
        val c = RuntimeEnvironment.getApplication()
        BiometricLogin.pinUsed(c, 43, 2_000 * day)
        assertFalse(BiometricLogin.pinStillFresh(c, 43, 2_000 * day - 1))
    }

    @Test fun movingTheDateBackAgainAndAgainDoesNotKeepTheFingerprint() {
        val pin = 3_000 * day
        // Date set back to just after the PIN, after the phone had already seen a later time.
        assertFalse(BiometricLogin.pinFresh(pin, pin + day, pin + 6 * day, -1, -1, -1, 0))
        // Same boot: the monotonic clock says 8 days passed even if the date says 1.
        assertFalse(BiometricLogin.pinFresh(pin, pin + day, pin + day, 5, 5, 1_000, 1_000 + 8 * day))
        // Honest case: same boot, 2 days on both clocks.
        assertTrue(BiometricLogin.pinFresh(pin, pin + 2 * day, pin + 2 * day, 5, 5, 1_000, 1_000 + 2 * day))
        // After a reboot only the wall-clock checks apply.
        assertTrue(BiometricLogin.pinFresh(pin, pin + 2 * day, pin + 2 * day, 5, 6, 1_000, 10))
    }
}
