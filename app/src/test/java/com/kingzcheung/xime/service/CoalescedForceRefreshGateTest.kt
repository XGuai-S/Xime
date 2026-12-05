package com.kingzcheung.xime.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoalescedForceRefreshGateTest {
    @Test
    fun `force request during normal refresh schedules a follow-up pass`() {
        val gate = CoalescedForceRefreshGate()

        assertTrue(gate.tryStart(force = false))
        assertFalse(gate.tryStart(force = true))
        assertTrue("当前轮结束后必须补跑 force 刷新", gate.finishPass())
        assertFalse("补跑结束后应释放运行标志", gate.finishPass())
        assertTrue("后续新刷新可以启动", gate.tryStart(force = false))
        assertFalse(gate.finishPass())
    }

    @Test
    fun `multiple force requests coalesce into one follow-up`() {
        val gate = CoalescedForceRefreshGate()

        assertTrue(gate.tryStart(force = false))
        assertFalse(gate.tryStart(force = true))
        assertFalse(gate.tryStart(force = true))
        assertTrue(gate.finishPass())
        assertFalse(gate.finishPass())
    }
}
