package com.picpocket.app.data.store

import android.content.Context
import com.picpocket.app.data.model.DocumentId
import com.picpocket.app.data.model.LocalContentPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Device-local pin/stash policy per document. Not synced: the same document can
 * be pinned on one device and cloud-only on another.
 */
@Singleton
class DocumentContentPolicyStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("document_content_policy", Context.MODE_PRIVATE)

    private val _policies = MutableStateFlow(load())
    val policies: StateFlow<Map<DocumentId, LocalContentPolicy>> = _policies.asStateFlow()

    fun policyFor(documentId: DocumentId): LocalContentPolicy =
        _policies.value[documentId] ?: LocalContentPolicy.AUTO

    fun setPolicy(documentId: DocumentId, policy: LocalContentPolicy) {
        // Policy changes are rare and must survive an app kill, so use a
        // synchronous commit instead of apply().
        if (policy == LocalContentPolicy.AUTO) {
            prefs.edit().remove(KEY_PREFIX + documentId).commit()
            _policies.value = _policies.value - documentId
        } else {
            prefs.edit().putString(KEY_PREFIX + documentId, policy.name).commit()
            _policies.value = _policies.value + (documentId to policy)
        }
    }

    fun remove(documentIds: Collection<DocumentId>) {
        if (documentIds.isEmpty()) return
        val editor = prefs.edit()
        documentIds.forEach { editor.remove(KEY_PREFIX + it) }
        editor.commit()
        _policies.value = _policies.value - documentIds.toSet()
    }

    private fun load(): Map<DocumentId, LocalContentPolicy> =
        prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith(KEY_PREFIX) || value !is String) return@mapNotNull null
            val policy = runCatching { LocalContentPolicy.valueOf(value) }.getOrNull()
                ?: return@mapNotNull null
            key.removePrefix(KEY_PREFIX) to policy
        }.toMap()

    companion object {
        private const val KEY_PREFIX = "policy_"
    }
}
