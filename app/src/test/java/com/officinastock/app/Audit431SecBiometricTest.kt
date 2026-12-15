package com.officinastock.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 4.31: after a reboot the 7 days of the fingerprint cannot be stretched by setting the date back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class Audit431SecBiometricTest {
    private val day = 24L * 60 * 60 * 1000

    @Test fun awakeTimeAddsUpAcrossReboots() {
        // Same boot: the exact difference.
        assertEquals(5_000L, BiometricLogin.awakeAfter(1_000, 3, 2_000, 3, 6_000))
        // New boot: at least the time since the phone started, whatever the date says.
        assertEquals(1_000L + 4 * day, BiometricLogin.awakeAfter(1_000, 3, 9 * day, 4, 4 * day))
        // Boot count unknown, monotonic clock went back: that was a reboot too.
        assertEquals(1_500L, BiometricLogin.awakeAfter(1_000, -1, 9_000, -1, 500))
    }

    @Test fun rebootAndDateBackStillAsksThePinAfterSevenDaysAwake() {
        val pinAwake = 10 * day
        // Phone rebooted several times; the date is set back each time, but 8 days of awake time were counted.
        var awake = pinAwake
        repeat(4) { awake = BiometricLogin.awakeAfter(awake, it, 2 * day, it + 1, 2 * day) }
        assertFalse(BiometricLogin.awakeFresh(pinAwake, awake))
        assertTrue(BiometricLogin.awakeFresh(pinAwake, pinAwake + 6 * day))
        // A PIN typed before 4.31 has no count: the PIN is asked once.
        assertFalse(BiometricLogin.awakeFresh(-1, pinAwake))
    }
}
