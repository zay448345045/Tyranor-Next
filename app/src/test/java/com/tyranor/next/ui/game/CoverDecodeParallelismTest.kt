package com.tyranor.next.ui.game

import org.junit.Assert.assertEquals
import org.junit.Test

class CoverDecodeParallelismTest {
    @Test
    fun lowCoreDevicesUseTwoDecodeSlots() {
        assertEquals(2, coverDecodeParallelism(1))
        assertEquals(2, coverDecodeParallelism(2))
        assertEquals(2, coverDecodeParallelism(4))
    }

    @Test
    fun highCoreDevicesKeepAtMostFourSlots() {
        assertEquals(3, coverDecodeParallelism(6))
        assertEquals(4, coverDecodeParallelism(8))
        assertEquals(4, coverDecodeParallelism(16))
    }
}
