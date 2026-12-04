package com.picpocket.app.data.store

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.picpocket.app.data.model.LocalContentPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentContentPolicyStoreTest {

    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `defaults to auto and persists overrides`() {
        val store = DocumentContentPolicyStore(context)
        assertEquals(LocalContentPolicy.AUTO, store.policyFor("doc-1"))

        store.setPolicy("doc-1", LocalContentPolicy.PINNED)
        store.setPolicy("doc-2", LocalContentPolicy.STASHED)

        assertEquals(LocalContentPolicy.PINNED, store.policyFor("doc-1"))
        assertEquals(LocalContentPolicy.STASHED, store.policyFor("doc-2"))
        assertEquals(
            LocalContentPolicy.PINNED,
            DocumentContentPolicyStore(context).policyFor("doc-1"),
        )
    }

    @Test
    fun `auto removes an override and remove drops entries`() {
        val store = DocumentContentPolicyStore(context)
        store.setPolicy("doc-1", LocalContentPolicy.PINNED)
        store.setPolicy("doc-2", LocalContentPolicy.STASHED)

        store.setPolicy("doc-1", LocalContentPolicy.AUTO)
        assertEquals(LocalContentPolicy.AUTO, store.policyFor("doc-1"))

        store.remove(listOf("doc-2"))
        assertEquals(LocalContentPolicy.AUTO, store.policyFor("doc-2"))
        assertFalse(store.policies.value.containsKey("doc-2"))
    }
}
