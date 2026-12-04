package com.picpocket.app.data.store

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentStoreStashTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = DocumentStore(app, Dispatchers.IO)

    @Test
    fun `stashing removes page files but keeps metadata`() = runBlocking {
        val doc = store.createDocument("Stash Me").getOrThrow()
        val file = store.pageFile(doc.id, "page.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        store.appendPage(doc.id, "page.jpg", 4).getOrThrow()

        val freed = store.stashContent(doc.id).getOrThrow()

        assertEquals(4L, freed)
        assertFalse(file.exists())
        assertTrue(store.isContentStashed(doc.id))
        val metadata = store.readMetadata(doc.id).getOrThrow()
        assertEquals(1, metadata.pages.size)
        assertEquals(0L, store.localContentBytes(doc.id))
    }

    @Test
    fun `stashing deletes a native pdf shared by several pages once`() = runBlocking {
        val doc = store.createDocument("Shared PDF").getOrThrow()
        val file = store.pageFile(doc.id, "source.pdf").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(10))
        }
        store.appendPage(doc.id, "source.pdf", 10).getOrThrow()
        store.appendPage(doc.id, "source.pdf", 10).getOrThrow()

        store.stashContent(doc.id).getOrThrow()

        assertFalse(file.exists())
        assertEquals(2, store.readMetadata(doc.id).getOrThrow().pages.size)
    }

    @Test
    fun `marking content local clears the cloud marker`() = runBlocking {
        val doc = store.createDocument("Restore Me").getOrThrow()
        store.stashContent(doc.id).getOrThrow()
        assertTrue(store.isContentStashed(doc.id))

        store.markContentLocal(doc.id)

        assertFalse(store.isContentStashed(doc.id))
    }
}
