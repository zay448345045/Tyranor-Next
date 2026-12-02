package com.tyranor.next.ui.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EngineDirectorySizeTest {
    @Test
    fun aNewGameCountCancelsTheInFlightCalculation() = runTest {
        val counts = MutableStateFlow(1)
        val roots = MutableStateFlow(0)
        val published = mutableListOf<Long>()
        val computedFor = mutableListOf<Int>()
        var oldCalculationCancelled = false
        backgroundScope.launch {
            collectLatestGameDirectorySize(counts, roots, compute = { count ->
                computedFor += count
                if (count == 1) {
                    try {
                        awaitCancellation()
                    } finally {
                        oldCalculationCancelled = true
                    }
                }
                20L
            }, publish = { published += it })
        }

        runCurrent()
        assertEquals(listOf(1), computedFor)
        counts.value = 2
        runCurrent()

        assertTrue(oldCalculationCancelled)
        assertEquals(listOf(1, 2), computedFor)
        assertEquals(listOf(20L), published)
    }

    @Test
    fun aRootRevisionRecalculatesEvenWhenTheGameCountIsUnchanged() = runTest {
        val counts = MutableStateFlow(3)
        val roots = MutableStateFlow(0)
        val published = mutableListOf<Long>()
        val computedFor = mutableListOf<Int>()
        backgroundScope.launch {
            collectLatestGameDirectorySize(counts, roots, compute = { count ->
                computedFor += count
                if (roots.value == 0) {
                    // 模拟 IO 刚结束时根目录已变化、新的修订号还未被收集。
                    roots.value = 1
                    30L
                } else {
                    60L
                }
            }, publish = { published += it })
        }

        runCurrent()
        assertEquals(listOf(3, 3), computedFor)
        assertEquals(listOf(60L), published)
    }
}
