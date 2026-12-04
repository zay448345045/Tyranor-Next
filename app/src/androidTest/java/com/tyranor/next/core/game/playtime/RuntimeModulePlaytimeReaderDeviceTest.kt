package com.tyranor.next.core.game.playtime

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class RuntimeModulePlaytimeReaderDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun actualFileIsReadableButStagingAndSymbolicLinksAreIgnored() = runBlocking {
        val root = Files.createTempDirectory(context.noBackupFilesDir.toPath(), "playtime-reader").toFile()
        val game = File(root, "game").apply { mkdir() }
        val alias = File(root, "alias")
        val staging = File(game, "$FILE_NAME.tmp").apply { writeBytes(snapshot) }
        val published = File(game, FILE_NAME)
        try {
            assertNull(read(Uri.fromFile(game)))
            published.writeBytes(snapshot)
            assertArrayEquals(snapshot, read(Uri.fromFile(game)))

            Files.createSymbolicLink(alias.toPath(), game.toPath())
            assertNull(read(Uri.fromFile(alias)))
            Files.delete(published.toPath())
            Files.createSymbolicLink(published.toPath(), staging.toPath())
            assertNull(read(Uri.fromFile(game)))
        } finally {
            Files.deleteIfExists(published.toPath())
            Files.deleteIfExists(alias.toPath())
            root.deleteRecursively()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun safUsesConcreteGameDocumentAndRequiresOneExactMatch() = runBlocking {
        val authority = "com.tyranor.test.playtime.documents"
        val source = File.createTempFile("playtime-reader", ".bin", context.cacheDir).apply { writeBytes(snapshot) }
        var duplicate = false
        val provider = object : DocumentsProvider() {
            override fun onCreate() = true
            override fun isChildDocument(parentDocumentId: String, documentId: String) = parentDocumentId == "root"
            override fun getDocumentType(documentId: String) = "application/octet-stream"
            override fun queryRoots(projection: Array<out String>?): Cursor = error("Unexpected roots query")
            override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
                error("Unexpected metadata query")

            override fun queryChildDocuments(
                parentDocumentId: String,
                projection: Array<out String>?,
                sortOrder: String?,
            ): Cursor {
                assertEquals("game", parentDocumentId)
                return MatrixCursor(
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
                ).apply {
                    addRow(arrayOf("staging", "$FILE_NAME.tmp", "application/octet-stream"))
                    addRow(arrayOf("published", FILE_NAME, "application/octet-stream"))
                    if (duplicate) addRow(arrayOf("second", FILE_NAME, "application/octet-stream"))
                }
            }

            override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
                assertEquals("published", documentId)
                return ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }
        provider.attachInfo(context, ProviderInfo().apply {
            this.authority = authority
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        })
        val resolver = ContentResolver.wrap(provider)
        val providerContext = object : ContextWrapper(context) {
            override fun getContentResolver() = resolver
        }
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
        val game = DocumentsContract.buildDocumentUriUsingTree(tree, "game")
        try {
            assertArrayEquals(snapshot, RuntimeModulePlaytimeReader.read(providerContext, game.toString(), PACKAGE))
            duplicate = true
            assertNull(RuntimeModulePlaytimeReader.read(providerContext, game.toString(), PACKAGE))
        } finally {
            source.delete()
        }
    }

    private suspend fun read(game: Uri): ByteArray? =
        RuntimeModulePlaytimeReader.read(context, game.toString(), PACKAGE)

    private companion object {
        const val PACKAGE = "com.tyranor.runtime.example"
        const val FILE_NAME = "$PACKAGE.tynplaytime"
        val snapshot = """{"version":1,"records":[]}""".toByteArray()
    }
}
