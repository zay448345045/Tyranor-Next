package com.tyranor.next.core.game.guide

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGuideOfflineDeviceTest {
    @Test
    fun importedTextRemainsReadableWithoutItsSourceOrAnyRemoteRequest() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "offline_guide_${UUID.randomUUID()}.txt"
        val source = File(context.cacheDir, name)
        val gameUri = source.parentFile!!.toURI().toString() + name
        val text = "第一章\n选择山路。"
        try {
            source.writeText(text)
            val imported = LocalGuideStore.import(
                context, gameUri, LocalGuideCandidate(name, source.length(), source.absolutePath),
            ) as LocalGuideImport.Success
            assertTrue(source.delete())
            val body = localGuideFile(context.filesDir, gameUri, imported.guide.bodyExtension)
            assertEquals(text, body.readText())
            assertEquals(imported.guide.document, LocalGuideStore.observe(context, gameUri).first().guide?.document)
        } finally {
            source.delete()
            LocalGuideStore.remove(context, gameUri)
        }
    }
}
