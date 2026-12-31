package app.finanzas.lock

import org.junit.Assert.*
import org.junit.Test

class LockPolicyTest {
    private var now = 0L
    private val policy = LockPolicy { now }

    @Test fun startsLocked() { assertTrue(policy.isLocked) }
    @Test fun locksWhenDeviceSecurityIsRemoved() {
        policy.onUnlocked(); policy.lock(); assertTrue(policy.isLocked)
    }
    @Test fun unlocks() { policy.onUnlocked(); assertFalse(policy.isLocked) }
    @Test fun staysUnlockedAt59Seconds() {
        policy.onUnlocked(); policy.onBackground(); now = 59_000; policy.onForeground()
        assertFalse(policy.isLocked)
    }
    @Test fun locksAt60Seconds() {
        policy.onUnlocked(); policy.onBackground(); now = 60_000; policy.onForeground()
        assertTrue(policy.isLocked)
    }
    @Test fun repeatedBackgroundDoesNotResetCountdown() {
        policy.onUnlocked(); policy.onBackground(); now = 40_000; policy.onBackground()
        now = 60_000; policy.onForeground(); assertTrue(policy.isLocked)
    }
    @Test fun separateShortAbsencesDoNotAccumulate() {
        policy.onUnlocked(); policy.onBackground(); now = 59_000; policy.onForeground()
        now = 100_000; policy.onBackground(); now = 159_000; policy.onForeground()
        assertFalse(policy.isLocked)
    }
    @Test fun foregroundWithoutBackgroundDoesNotRelock() {
        policy.onUnlocked(); now = 100_000; policy.onForeground(); assertFalse(policy.isLocked)
    }
}
