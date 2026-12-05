package com.shellstead.ssh

import com.shellstead.data.ConnectionEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JumpHostRulesTest {
    private fun c(id: Long, jump: Long? = null, name: String = "c$id") =
        ConnectionEntity(id = id, name = name, host = "h$id", username = "u", jumpHostId = jump)

    @Test
    fun `candidates exclude the connection itself and anything that already uses a jump host`() {
        val all = listOf(c(1), c(2), c(3, jump = 1), c(4))
        assertEquals(listOf(2L, 4L), JumpHostRules.candidates(all, editingId = 1).map { it.id })
        assertEquals(listOf(1L, 2L, 4L), JumpHostRules.candidates(all, editingId = 0).map { it.id })
    }

    @Test
    fun `no jump host is always fine`() {
        assertNull(JumpHostRules.problem(5, true, null, null, usedAsJumpByOthers = true))
    }

    @Test
    fun `a connection cannot jump through itself`() {
        assertNotNull(JumpHostRules.problem(5, true, 5, c(5), false))
    }

    @Test
    fun `a missing jump host is reported`() {
        assertTrue(JumpHostRules.problem(5, true, 9, null, false)!!.contains("no longer exists"))
    }

    @Test
    fun `chains are refused in both directions`() {
        // choosing a connection that itself has a jump host
        assertTrue(JumpHostRules.problem(1, true, 2, c(2, jump = 3, name = "mid"), false)!!.contains("mid"))
        // giving a jump host to a connection that others already jump through
        assertNotNull(JumpHostRules.problem(1, true, 2, c(2), usedAsJumpByOthers = true))
    }

    @Test
    fun `a valid choice passes, and a new connection cannot be anyone's jump host yet`() {
        assertNull(JumpHostRules.problem(1, true, 2, c(2), false))
        assertNull(JumpHostRules.problem(0, false, 2, c(2), usedAsJumpByOthers = false))
    }
}
