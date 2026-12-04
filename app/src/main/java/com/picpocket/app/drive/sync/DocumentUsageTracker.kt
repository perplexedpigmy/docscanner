package com.picpocket.app.drive.sync

import com.picpocket.app.data.model.DocumentId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Tracks documents currently open on screen so retention never evicts them. */
@Singleton
class DocumentUsageTracker @Inject constructor() {
    private val _active = MutableStateFlow<Set<DocumentId>>(emptySet())
    val activeDocuments: StateFlow<Set<DocumentId>> = _active.asStateFlow()

    fun enter(documentId: DocumentId) {
        _active.value = _active.value + documentId
    }

    fun exit(documentId: DocumentId) {
        _active.value = _active.value - documentId
    }

    fun isActive(documentId: DocumentId): Boolean = documentId in _active.value
}
