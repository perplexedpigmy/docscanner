package com.picpocket.app.drive.sync

import com.picpocket.app.data.model.LocalContentPolicy
import com.picpocket.app.data.store.DocumentAccessStore
import com.picpocket.app.data.store.DocumentContentPolicyStore
import com.picpocket.app.data.store.DocumentStore
import com.picpocket.app.data.store.StoredDocument
import com.picpocket.app.debug.Category
import com.picpocket.app.debug.Tracing
import javax.inject.Inject
import javax.inject.Singleton

/** Evicts page files according to the per-device retention policy. */
@Singleton
class LocalRetentionManager @Inject constructor(
    private val documentStore: DocumentStore,
    private val documentAccess: DocumentAccessStore,
    private val contentPolicy: DocumentContentPolicyStore,
    private val usageTracker: DocumentUsageTracker,
    private val syncSettings: SyncSettings,
) {
    data class Summary(
        val localBytes: Long,
        val cloudOnlyCount: Int,
        val totalCount: Int,
    )

    /**
     * Stashes every eligible document. [forceAll] ignores the age cutoff (the
     * "Free up space now" action) but still respects pin/open/unsynced guards.
     */
    suspend fun enforce(
        localDocs: List<StoredDocument>,
        remoteDocs: List<DownloadEngine.RemoteDocument>,
        excludeIds: Set<String>,
        forceAll: Boolean,
    ): Int {
        val now = System.currentTimeMillis()
        val days = syncSettings.localRetentionDays
        val cutoff = now - days.coerceAtLeast(0) * DAY_MS
        var evicted = 0

        for (doc in localDocs) {
            if (doc.id in excludeIds || doc.syncExclude) continue
            if (usageTracker.isActive(doc.id)) continue
            if (documentStore.isContentStashed(doc.id)) continue
            val policy = contentPolicy.policyFor(doc.id)
            if (policy == LocalContentPolicy.PINNED) continue

            val remote = remoteDocs.find { it.docId == doc.id } ?: continue
            if (remote.isDeleted) continue
            if (documentStore.metadataVersion(doc.id) > remote.version) continue

            if (policy == LocalContentPolicy.AUTO && !forceAll) {
                if (days <= 0) continue
                val lastUsed = documentAccess.snapshot()[doc.id] ?: doc.createdAt
                if (lastUsed >= cutoff) continue
            }

            documentStore.stashContent(doc.id)
                .onSuccess { freed ->
                    evicted++
                    Tracing.d(
                        Category.STORE_STATE, TAG,
                        "retention: stashed doc=${doc.id} policy=$policy freed=${freed}B",
                    )
                }
                .onFailure { error ->
                    Tracing.w(
                        Category.STORE_STATE, TAG,
                        "retention: stash failed for doc=${doc.id}: ${error.message}",
                    )
                }
        }
        if (evicted > 0) {
            Tracing.d(Category.STORE_STATE, TAG, "retention: evicted $evicted doc(s)")
        }
        return evicted
    }

    suspend fun summary(): Summary {
        val docs = documentStore.listDocuments().getOrDefault(emptyList())
        var localBytes = 0L
        var cloudOnly = 0
        for (doc in docs) {
            if (documentStore.isContentStashed(doc.id)) {
                cloudOnly++
            } else {
                localBytes += doc.pages.distinctBy { it.filename }.sumOf { it.fileSizeBytes }
            }
        }
        return Summary(localBytes = localBytes, cloudOnlyCount = cloudOnly, totalCount = docs.size)
    }

    private companion object {
        const val TAG = "LocalRetention"
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
