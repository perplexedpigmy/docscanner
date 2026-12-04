package com.picpocket.app.drive.sync

import com.picpocket.app.data.model.LocalContentPolicy
import com.picpocket.app.data.store.DocumentAccessStore
import com.picpocket.app.data.store.DocumentContentPolicyStore
import com.picpocket.app.data.store.DocumentStore
import com.picpocket.app.data.store.StoredDocument
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalRetentionManagerTest {

    private val store = mockk<DocumentStore>()
    private val access = mockk<DocumentAccessStore>()
    private val policy = mockk<DocumentContentPolicyStore>()
    private val settings = mockk<SyncSettings>()
    private val usage = DocumentUsageTracker()
    private val manager = LocalRetentionManager(store, access, policy, usage, settings)

    private val oldId = "old"
    private val recentId = "recent"
    private val stashedId = "stashed"
    private val pinnedId = "pinned"
    private val excludedId = "excluded"
    private val localAheadId = "local-ahead"

    private fun stored(id: String, syncExclude: Boolean = false) =
        StoredDocument(id = id, name = id, createdAt = 0L, updatedAt = 0L, syncExclude = syncExclude)

    private fun remote(id: String, version: Int = 1) =
        DownloadEngine.RemoteDocument(
            docId = id,
            fileNames = emptyList(),
            metadata = null,
            version = version,
            passphrase = 0,
            isDeleted = false,
        )

    private fun setUpEligibility() {
        val now = System.currentTimeMillis()
        every { settings.localRetentionDays } returns 30
        every { access.snapshot() } returns mapOf(
            oldId to now - 60L * 24 * 60 * 60 * 1000,
            recentId to now - 60_000L,
            stashedId to now - 60_000L,
            pinnedId to now - 60L * 24 * 60 * 60 * 1000,
            excludedId to now - 60L * 24 * 60 * 60 * 1000,
            localAheadId to now - 60L * 24 * 60 * 60 * 1000,
        )
        every { policy.policyFor(oldId) } returns LocalContentPolicy.AUTO
        every { policy.policyFor(recentId) } returns LocalContentPolicy.AUTO
        every { policy.policyFor(stashedId) } returns LocalContentPolicy.STASHED
        every { policy.policyFor(pinnedId) } returns LocalContentPolicy.PINNED
        every { policy.policyFor(excludedId) } returns LocalContentPolicy.AUTO
        every { policy.policyFor(localAheadId) } returns LocalContentPolicy.AUTO
        every { store.isContentStashed(any()) } returns false
        every { store.metadataVersion(oldId) } returns 1
        every { store.metadataVersion(recentId) } returns 1
        every { store.metadataVersion(stashedId) } returns 1
        every { store.metadataVersion(pinnedId) } returns 1
        every { store.metadataVersion(excludedId) } returns 1
        every { store.metadataVersion(localAheadId) } returns 2
        coEvery { store.stashContent(any()) } returns Result.success(10)
    }

    private fun docs() = listOf(
        stored(oldId),
        stored(recentId),
        stored(stashedId),
        stored(pinnedId),
        stored(excludedId, syncExclude = true),
        stored(localAheadId),
    )

    private fun remotes() = listOf(
        remote(oldId),
        remote(recentId),
        remote(stashedId),
        remote(pinnedId),
        remote(excludedId),
        remote(localAheadId, version = 1),
    )

    @Test
    fun `evicts only old auto documents`() = runBlocking {
        setUpEligibility()

        val docs = docs().filter { it.id != stashedId }
        val remotes = remotes().filter { it.docId != stashedId }
        val evicted = manager.enforce(docs, remotes, emptySet(), forceAll = false)

        assertEquals(1, evicted)
        coVerify(exactly = 1) { store.stashContent(oldId) }
        coVerify(inverse = true) { store.stashContent(recentId) }
        coVerify(inverse = true) { store.stashContent(pinnedId) }
    }

    @Test
    fun `stashed docs are evicted regardless of age`() = runBlocking {
        setUpEligibility()

        val evicted = manager.enforce(
            listOf(stored(stashedId)),
            listOf(remote(stashedId)),
            emptySet(),
            forceAll = false,
        )

        coVerify(exactly = 1) { store.stashContent(stashedId) }
        assertEquals(1, evicted)
    }

    @Test
    fun `force all also evicts recent auto docs but never pinned or open`() = runBlocking {
        setUpEligibility()
        usage.enter(recentId)
        try {
            val evicted = manager.enforce(docs(), remotes(), emptySet(), forceAll = true)

            assertEquals(2, evicted)
            coVerify(exactly = 1) { store.stashContent(oldId) }
            coVerify(inverse = true) { store.stashContent(recentId) }
            coVerify(inverse = true) { store.stashContent(pinnedId) }
        } finally {
            usage.exit(recentId)
        }
    }

    @Test
    fun `skips excluded, local-ahead and deleted remote docs`() = runBlocking {
        setUpEligibility()
        val remotes = remotes().map {
            if (it.docId == oldId) it.copy(isDeleted = true) else it
        }

        val evicted = manager.enforce(docs(), remotes, emptySet(), forceAll = false)

        coVerify(inverse = true) { store.stashContent(excludedId) }
        coVerify(inverse = true) { store.stashContent(localAheadId) }
        coVerify(inverse = true) { store.stashContent(oldId) }
        assertEquals(1, evicted) // stashed only
    }

    @Test
    fun `summary separates local bytes from cloud-only documents`() = runBlocking {
        val a = stored("a")
        val b = stored("b")
        coEvery { store.listDocuments() } returns Result.success(listOf(a, b))
        every { store.isContentStashed("a") } returns false
        every { store.isContentStashed("b") } returns true

        val summary = manager.summary()

        assertEquals(2, summary.totalCount)
        assertEquals(1, summary.cloudOnlyCount)
        assertEquals(0L, summary.localBytes)
    }
}
