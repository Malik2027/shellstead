package com.shellstead.security

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLockPolicyTest {

    private val now = 1_000_000L

    @Test
    fun `disabled lock never asks`() {
        assertFalse(AppLockPolicy.needsUnlock(false, true, null, now))
        assertFalse(AppLockPolicy.needsUnlock(false, true, now - 10 * 60_000, now))
    }

    @Test
    fun `device without a screen lock is never locked out`() {
        assertFalse(AppLockPolicy.needsUnlock(true, false, null, now))
    }

    @Test
    fun `cold start asks`() {
        assertTrue(AppLockPolicy.needsUnlock(true, true, null, now))
    }

    @Test
    fun `quick return within grace does not ask`() {
        assertFalse(AppLockPolicy.needsUnlock(true, true, now - 5_000, now))
    }

    @Test
    fun `return after grace asks`() {
        assertTrue(AppLockPolicy.needsUnlock(true, true, now - AppLockPolicy.GRACE_MILLIS, now))
        assertTrue(AppLockPolicy.needsUnlock(true, true, now - 5 * 60_000, now))
    }

    @Test
    fun `clock going backwards asks`() {
        assertTrue(AppLockPolicy.needsUnlock(true, true, now + 10_000, now))
    }
}
