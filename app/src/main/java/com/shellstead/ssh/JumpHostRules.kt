package com.shellstead.ssh

import com.shellstead.data.ConnectionEntity

/** Rules for choosing a jump host. Only one hop is supported, so chains and loops are impossible by construction. */
object JumpHostRules {

    /** Connections that may be picked as the jump host for [editingId]. */
    fun candidates(all: List<ConnectionEntity>, editingId: Long): List<ConnectionEntity> =
        all.filter { it.id != editingId && it.jumpHostId == null }

    /**
     * A user-facing problem with choosing [jumpHostId] for the connection being saved, or null.
     * [chosen] is the saved connection with that id (null if it no longer exists) and
     * [usedAsJumpByOthers] tells whether other connections already tunnel through the one being saved.
     */
    fun problem(
        editingId: Long,
        isEditing: Boolean,
        jumpHostId: Long?,
        chosen: ConnectionEntity?,
        usedAsJumpByOthers: Boolean
    ): String? {
        if (jumpHostId == null) return null
        if (isEditing && jumpHostId == editingId) return "A connection cannot use itself as its jump host."
        if (chosen == null) return "The selected jump host no longer exists. Choose another or remove it."
        if (chosen.jumpHostId != null) {
            return "\"${chosen.name}\" already connects through a jump host. Only one jump host is supported."
        }
        if (isEditing && usedAsJumpByOthers) {
            return "Other connections use this one as their jump host, so it cannot use a jump host itself."
        }
        return null
    }
}
