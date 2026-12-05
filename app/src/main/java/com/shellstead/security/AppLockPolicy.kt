package com.shellstead.security

object AppLockPolicy {

    const val GRACE_MILLIS = 30_000L

    /**
     * Whether the app must ask for the device screen lock before showing content.
     * [backgroundedAtMillis] is null on a cold start. A device with no screen lock can never be locked out.
     */
    fun needsUnlock(
        lockEnabled: Boolean,
        deviceSecure: Boolean,
        backgroundedAtMillis: Long?,
        nowMillis: Long,
        graceMillis: Long = GRACE_MILLIS
    ): Boolean {
        if (!lockEnabled || !deviceSecure) return false
        if (backgroundedAtMillis == null) return true
        return nowMillis - backgroundedAtMillis >= graceMillis || nowMillis < backgroundedAtMillis
    }
}
