package com.shellstead.ssh

import com.shellstead.data.AuthType

/**
 * Agent forwarding lets the server you log in to ask this app to sign with your key, so you can hop
 * onward from there without copying the key. The price: anyone with admin rights on that server can use
 * the key for as long as you are connected. So it is opt-in per connection, and only possible with a key.
 */
object AgentForwardingRules {

    /** A message when the combination cannot work, or null when it is fine. */
    fun problem(authType: AuthType, enabled: Boolean): String? =
        if (enabled && authType != AuthType.KEY) "Agent forwarding needs a key. Switch to key authentication or turn it off." else null

    /**
     * Whether to ask the server for forwarding on this connection. Beyond the setting, a key must really be
     * loaded: an empty forwarded agent would only be an open door with nothing behind it.
     */
    fun shouldForward(enabled: Boolean, authType: AuthType, keyLoaded: Boolean): Boolean =
        enabled && authType == AuthType.KEY && keyLoaded

    const val WARNING =
        "Anyone with admin access to that server can use your key while you are connected. Turn this on only for servers you trust."
}
