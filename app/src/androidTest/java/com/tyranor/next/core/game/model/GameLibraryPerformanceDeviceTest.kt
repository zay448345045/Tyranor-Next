package com.tyranor.next.core.game.model

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.storage.GameLibraryRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class GameLibraryPerformanceDeviceTest {
    @Test
    fun measureSortCpuTime() {
        requireIsolatedTarget()
        val games = fixture(4096)
        val sortModes = listOf(
            GameFilterOptions.GAME_SORT_ALPHA,
            GameFilterOptions.GAME_SORT_BRACKET_TAG,
            GameFilterOptions.GAME_SORT_ENGINE,
            GameFilterOptions.GAME_SORT_RECENT,
        )
        for (mode in sortModes) {
            val expected = sortGames(games, mode)
            repeat(12) { sortGames(games, mode) }
            val samples = LongArray(40) {
                val start = Debug.threadCpuTimeNanos()
                val sorted = sortGames(games, mode)
                val elapsed = Debug.threadCpuTimeNanos() - start
                assertEquals(expected, sorted)
                elapsed
            }.sortedArray()
            assertTrue("Thread CPU clock returned no measurement", samples.first() > 0)
            val summary = "sort=$mode games=${games.size} samples=${samples.size} " +
                "p50_ns=${(samples[19] + samples[20]) / 2} p95_ns=${samples[37]}"
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("stream", "\n$summary\n")
            })
        }
    }

    @Test
    fun seedUiFixture() = runBlocking {
        requireIsolatedTarget()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previous = GameLibraryRepository.loadGames(context).filter { it.uri.startsWith(FixtureUriPrefix) }
        val covers = createFixtureCovers(File(context.filesDir, "tyn-performance-fixture"))
        val games = fixture(320).mapIndexed { index, game -> game.copy(coverUri = covers[index % covers.size]) }
        GameLibraryRepository.applyDiff(context, previous, games)
        assertEquals(games.size, GameLibraryRepository.loadGames(context).count { it.uri.startsWith(FixtureUriPrefix) })
    }

    private fun requireIsolatedTarget() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.tyranor.next.perftest" &&
            InstrumentationRegistry.getArguments().getString("library_performance_test") == "true"
        ) { "Requires com.tyranor.next.perftest and -e library_performance_test true" }
    }

    private fun fixture(size: Int): List<ScanGame> = List(size) { index ->
        val tag = when (index % 4) {
            0 -> "【 Studio ${index % 17} 】 "
            1 -> "[ Équipe ${index % 13} ] "
            2 -> "[] "
            else -> ""
        }
        ScanGame(
            title = "${tag}Perf Sample $index 雪の物語",
            uri = "$FixtureUriPrefix$index",
            engine = FixtureEngines[index % FixtureEngines.size],
            launchTarget = "",
            openTime = (index % 8).toLong(),
        )
    }.shuffled(Random(234))

    private fun createFixtureCovers(directory: File): List<String> {
        check(directory.isDirectory || directory.mkdirs())
        val width = 192
        val height = 288
        return List(24) { index ->
            val file = File(directory, "cover-$index.png")
            val pixels = IntArray(width * height) { offset ->
                val x = offset % width
                val y = offset / width
                Color.rgb((x + 47 * index) % 256, (y + 91 * index) % 256, (x + y + 67 * index) % 256)
            }
            val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            try {
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            Uri.fromFile(file).toString()
        }
    }

    private companion object {
        const val FixtureUriPrefix = "file:///tyn-perf-fixture/"
        val FixtureEngines = listOf(EngineType.KIRIKIRI, EngineType.ONS, EngineType.TYRANO)
    }
}
