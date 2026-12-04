package com.picpocket.app.data.store

import android.app.Application
import com.picpocket.app.data.model.PageKind
import com.picpocket.app.data.model.RedactionRect
import com.picpocket.app.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class StoredDocument(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pages: MutableList<StoredPage> = mutableListOf(),
    val tags: List<String> = emptyList(),
    val qualityTier: Int = 0,
    val ocrComplete: Boolean = false,
    val pageSize: String? = null,
    val syncExclude: Boolean = false,
)

/** A document moved to the local trash by a workflow delete. */
data class TrashedDocument(
    val id: String,
    val name: String,
    val pageCount: Int,
    val trashedAt: Long,
)

@Serializable
data class StoredPage(
    val pageNumber: Int,
    val filename: String,
    val fileSizeBytes: Long = 0,
    val filterTypeOrdinal: Int = 0,
    val ocrText: String? = null,
    val createdAt: Long,
    val kind: PageKind = PageKind.IMAGE,
    val pdfPageIndex: Int = 0,
    /** Areas hidden when a redacted export is generated. Synced inside metadata. */
    val redactions: List<RedactionRect> = emptyList(),
)

private fun StoredDocument.normalizedPages(): StoredDocument {
    val sequential = pages.withIndex().all { (index, page) -> page.pageNumber == index + 1 }
    if (sequential) return this
    return copy(
        pages = pages.mapIndexed { index, page -> page.copy(pageNumber = index + 1) }.toMutableList(),
    )
}

@Singleton
class DocumentStore @Inject constructor(
    private val app: Application,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    /** Serializes every metadata read-modify-write so page numbering stays unique. */
    private val mutex = Mutex()

    private val documentsRoot: File
        get() = File(app.filesDir, "documents")

    private val trashRoot: File
        get() = File(app.filesDir, "trash")

    fun documentDir(documentId: String): File =
        File(documentsRoot, documentId)

    fun pageFile(documentId: String, filename: String): File =
        File(documentDir(documentId), filename)

    fun pageFilenameFor(bytes: ByteArray): String =
        PageNaming.filenameFor(bytes)

    fun metadataFileName(documentId: String): String? {
        val dir = documentDir(documentId)
        val files = dir.listFiles() ?: return null
        return files.mapNotNull { f ->
            MetadataNaming.parse(f.name)?.let { vp -> f.name to vp }
        }.maxByOrNull { it.second.first }?.first
    }

    fun metadataVersion(documentId: String): Int {
        val name = metadataFileName(documentId) ?: return 0
        return MetadataNaming.parse(name)?.first ?: 0
    }

    fun metadataPassphrase(documentId: String): Int {
        val name = metadataFileName(documentId) ?: return 0
        return MetadataNaming.parse(name)?.second ?: 0
    }

    private fun decodeRaw(documentId: String): StoredDocument? {
        val name = metadataFileName(documentId) ?: return null
        val file = File(documentDir(documentId), name)
        return try {
            json.decodeFromString<StoredDocument>(file.readText())
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Page numbers are always returned unique and sequential in stored order, so
     * a document that was written with duplicate numbers (older builds, or a bad
     * sync) can never reach the UI with colliding page keys.
     */
    suspend fun readMetadata(documentId: String): Result<StoredDocument> = withContext(io) {
        val doc = decodeRaw(documentId)
            ?: return@withContext Result.failure(Exception("Document not found: $documentId"))
        Result.success(doc.normalizedPages())
    }

    suspend fun writeMetadata(documentId: String, doc: StoredDocument): Result<Unit> = withContext(io) {
        mutex.withLock {
            writeMetadataTo(documentId, doc, metadataVersion(documentId) + 1, metadataPassphrase(documentId))
        }
    }

    suspend fun writeMetadataAt(documentId: String, doc: StoredDocument, version: Int, passphrase: Int): Result<Unit> =
        withContext(io) {
            mutex.withLock { writeMetadataTo(documentId, doc, version, passphrase) }
        }

    private fun writeMetadataTo(documentId: String, doc: StoredDocument, version: Int, passphrase: Int): Result<Unit> {
        return try {
            val dir = documentDir(documentId)
            dir.mkdirs()
            val name = MetadataNaming.name(version, passphrase)
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(json.encodeToString(doc))
            tmp.renameTo(File(dir, name))
            for (f in dir.listFiles() ?: emptyArray()) {
                if (f.name != name && MetadataNaming.isMetadata(f.name)) f.delete()
            }
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun createDocument(
        name: String,
        qualityTier: Int = 0,
        pageSize: String? = null,
    ): Result<StoredDocument> = withContext(io) {
        try {
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            val doc = StoredDocument(
                id = id,
                name = name,
                createdAt = now,
                updatedAt = now,
                qualityTier = qualityTier,
                pageSize = pageSize,
            )
            writeMetadataAt(id, doc, 0, 0).getOrElse { return@withContext Result.failure(it) }
            Result.success(doc)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun listDocuments(): Result<List<StoredDocument>> = withContext(io) {
        try {
            val root = documentsRoot
            if (!root.exists()) return@withContext Result.success(emptyList())
            val docs = root.listFiles()
                ?.filter { it.isDirectory }
                ?.mapNotNull { dir -> readMetadata(dir.name).getOrNull() }
                ?.sortedByDescending { it.updatedAt }
                ?: emptyList()
            Result.success(docs)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun deleteDocument(documentId: String): Result<Unit> = withContext(io) {
        try {
            documentDir(documentId).deleteRecursively()
            clearWorkflowArtifacts(documentId)
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    /** Moves a document out of the list and into the recoverable local trash. */
    suspend fun moveToTrash(documentId: String): Result<Unit> = withContext(io) {
        try {
            val source = documentDir(documentId)
            if (!source.exists()) return@withContext Result.failure(Exception("Document not found"))
            val trash = trashRoot.apply { mkdirs() }
            val target = File(trash, documentId)
            if (target.exists()) target.deleteRecursively()
            if (!source.renameTo(target)) {
                return@withContext Result.failure(Exception("Could not move the document to trash"))
            }
            target.setLastModified(System.currentTimeMillis())
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun restoreFromTrash(documentId: String): Result<Unit> = withContext(io) {
        try {
            val source = File(trashRoot, documentId)
            if (!source.exists()) return@withContext Result.failure(Exception("Document is not in trash"))
            val target = documentDir(documentId)
            if (target.exists()) return@withContext Result.failure(Exception("Document already exists"))
            documentsRoot.mkdirs()
            if (!source.renameTo(target)) {
                return@withContext Result.failure(Exception("Could not restore the document"))
            }
            target.setLastModified(System.currentTimeMillis())
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun listTrash(): Result<List<TrashedDocument>> = withContext(io) {
        try {
            val root = trashRoot
            if (!root.exists()) return@withContext Result.success(emptyList())
            val docs = root.listFiles()
                ?.filter { it.isDirectory }
                ?.mapNotNull { dir ->
                    val doc = decodeRawIn(dir) ?: return@mapNotNull null
                    TrashedDocument(dir.name, doc.name, doc.pages.size, dir.lastModified())
                }
                ?.sortedByDescending { it.trashedAt }
                ?: emptyList()
            Result.success(docs)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun deleteTrashed(documentId: String): Result<Unit> = withContext(io) {
        try {
            File(trashRoot, documentId).deleteRecursively()
            clearWorkflowArtifacts(documentId)
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun purgeTrash(retentionDays: Int): Int = withContext(io) {
        val cutoff = System.currentTimeMillis() -
            retentionDays.coerceAtLeast(1) * 24L * 60L * 60L * 1000L
        var removed = 0
        trashRoot.listFiles()
            ?.filter { it.isDirectory && it.lastModified() < cutoff }
            ?.forEach {
                if (it.deleteRecursively()) {
                    clearWorkflowArtifacts(it.name)
                    removed++
                }
            }
        removed
    }

    /** Removes the document's rendered PDF and any encrypted/zipped artifacts. */
    private fun clearWorkflowArtifacts(documentId: String) {
        File(app.cacheDir, "workflow").listFiles()
            ?.filter { it.isFile && it.name.startsWith("$documentId.") }
            ?.forEach { it.delete() }
    }

    private fun decodeRawIn(dir: File): StoredDocument? {
        val metadata = dir.listFiles()
            ?.mapNotNull { file -> MetadataNaming.parse(file.name)?.let { file.name to it.first } }
            ?.maxByOrNull { it.second }
            ?.first
            ?: return null
        return try {
            json.decodeFromString<StoredDocument>(File(dir, metadata).readText())
        } catch (e: Exception) { null }
    }

    /**
     * Rewrites the metadata of every document whose page numbers are not unique
     * and sequential, so corruption from older builds or a bad sync is repaired
     * on disk at startup. Returns how many documents were fixed.
     */
    suspend fun repairPageNumbers(): Int = withContext(io) {
        mutex.withLock {
            val root = documentsRoot
            if (!root.exists()) return@withLock 0
            var repaired = 0
            for (dir in root.listFiles()?.filter { it.isDirectory } ?: emptyList()) {
                val raw = decodeRaw(dir.name) ?: continue
                val fixed = raw.normalizedPages()
                if (fixed !== raw) {
                    writeMetadataTo(dir.name, fixed, metadataVersion(dir.name) + 1, metadataPassphrase(dir.name))
                    repaired++
                }
            }
            repaired
        }
    }

    private fun MutableList<StoredPage>.nextNumber(): Int =
        (maxOfOrNull { it.pageNumber } ?: 0) + 1

    /**
     * Appends a page with a guaranteed-unique number (assigned inside the lock)
     * and returns it. This is the only path new pages should use.
     */
    suspend fun appendPage(
        documentId: String,
        filename: String,
        fileSizeBytes: Long,
        filterTypeOrdinal: Int = 0,
        createdAt: Long = System.currentTimeMillis(),
        kind: PageKind = PageKind.IMAGE,
        pdfPageIndex: Int = 0,
        ocrText: String? = null,
    ): Result<Int> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val pageNumber = doc.pages.nextNumber()
            doc.pages.add(
                StoredPage(
                    pageNumber = pageNumber,
                    filename = filename,
                    fileSizeBytes = fileSizeBytes,
                    filterTypeOrdinal = filterTypeOrdinal,
                    createdAt = createdAt,
                    kind = kind,
                    pdfPageIndex = pdfPageIndex,
                    ocrText = ocrText,
                ),
            )
            writeMetadataTo(
                documentId,
                doc.copy(updatedAt = System.currentTimeMillis(), pages = doc.pages),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            ).getOrElse { return@withLock Result.failure(it) }
            Result.success(pageNumber)
        }
    }

    /**
     * Appends a page at an explicit number, reassigning it when that number is
     * already taken so a document never ends up with duplicate page numbers.
     */
    suspend fun addPage(
        documentId: String,
        pageNumber: Int,
        filename: String,
        fileSizeBytes: Long,
        filterTypeOrdinal: Int = 0,
        createdAt: Long = System.currentTimeMillis(),
    ): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val assigned = if (doc.pages.any { it.pageNumber == pageNumber }) doc.pages.nextNumber() else pageNumber
            doc.pages.add(
                StoredPage(
                    pageNumber = assigned,
                    filename = filename,
                    fileSizeBytes = fileSizeBytes,
                    filterTypeOrdinal = filterTypeOrdinal,
                    createdAt = createdAt,
                ),
            )
            writeMetadataTo(
                documentId,
                doc.copy(updatedAt = System.currentTimeMillis(), pages = doc.pages),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            )
        }
    }

    suspend fun removePage(documentId: String, pageNumber: Int): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val removed = doc.pages.filter { it.pageNumber == pageNumber }
            doc.pages.removeAll { it.pageNumber == pageNumber }
            renumberPages(doc)
            writeMetadataTo(
                documentId,
                doc.copy(updatedAt = System.currentTimeMillis()),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            ).getOrElse { return@withLock Result.failure(it) }
            deleteUnreferenced(documentId, removed, doc.pages)
            Result.success(Unit)
        }
    }

    suspend fun reorderPages(documentId: String, orderedPageNumbers: List<Int>): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val byNumber = doc.pages.associateBy { it.pageNumber }
            val reordered = orderedPageNumbers.mapNotNull { byNumber[it] }
            // Fall back to stored order if the caller's numbers did not cover the pages.
            val ordered = if (reordered.size == doc.pages.size) reordered else doc.pages
            val updated = ordered.mapIndexed { index, page -> page.copy(pageNumber = index + 1) }
            writeMetadataTo(
                documentId,
                doc.copy(pages = updated.toMutableList(), updatedAt = System.currentTimeMillis()),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            )
        }
    }

    suspend fun updatePageOcrText(documentId: String, pageNumber: Int, ocrText: String): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val idx = doc.pages.indexOfFirst { it.pageNumber == pageNumber }
            if (idx < 0) return@withLock Result.failure(Exception("Page $pageNumber not found"))
            doc.pages[idx] = doc.pages[idx].copy(ocrText = ocrText)
            writeMetadataTo(documentId, doc.copy(pages = doc.pages), metadataVersion(documentId) + 1, metadataPassphrase(documentId))
        }
    }

    /** Replaces the hidden areas of one page (normalized page fractions). */
    suspend fun updatePageRedactions(
        documentId: String,
        pageNumber: Int,
        redactions: List<RedactionRect>,
    ): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val idx = doc.pages.indexOfFirst { it.pageNumber == pageNumber }
            if (idx < 0) return@withLock Result.failure(Exception("Page $pageNumber not found"))
            doc.pages[idx] = doc.pages[idx].copy(
                redactions = redactions.filter { it.isUsable() }.map { it.normalized() },
            )
            writeMetadataTo(
                documentId,
                doc.copy(pages = doc.pages, updatedAt = System.currentTimeMillis()),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            )
        }
    }

    suspend fun updateDocumentName(documentId: String, name: String): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            writeMetadataTo(
                documentId,
                doc.copy(name = name, updatedAt = System.currentTimeMillis()),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            )
        }
    }

    suspend fun nextPageNumber(documentId: String): Result<Int> = withContext(io) {
        val doc = readMetadata(documentId).getOrElse { return@withContext Result.failure(it) }
        Result.success(doc.pages.nextNumber())
    }

    suspend fun replacePageImage(
        documentId: String,
        pageNumber: Int,
        filename: String,
        fileSizeBytes: Long,
    ): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val idx = doc.pages.indexOfFirst { it.pageNumber == pageNumber }
            if (idx < 0) return@withLock Result.failure(Exception("Page $pageNumber not found"))
            doc.pages[idx] = doc.pages[idx].copy(
                filename = filename,
                fileSizeBytes = fileSizeBytes,
                ocrText = null,
                kind = PageKind.IMAGE,
                pdfPageIndex = 0,
            )
            writeMetadataTo(
                documentId,
                doc.copy(
                    pages = doc.pages,
                    ocrComplete = false,
                    updatedAt = System.currentTimeMillis(),
                ),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            )
        }
    }

    suspend fun totalFileSize(documentId: String): Result<Long> = withContext(io) {
        val doc = readMetadata(documentId).getOrElse { return@withContext Result.failure(it) }
        // A native document shares one source file across pages; count each file once.
        Result.success(doc.pages.distinctBy { it.filename }.sumOf { it.fileSizeBytes })
    }

    /** True when the page files were removed and only metadata remains locally. */
    fun isContentStashed(documentId: String): Boolean =
        File(documentDir(documentId), CLOUD_MARKER).isFile

    fun markContentLocal(documentId: String) {
        File(documentDir(documentId), CLOUD_MARKER).delete()
    }

    /**
     * Removes the page files but keeps metadata (name, pages, OCR text, tags)
     * so the document stays in the library and can be downloaded on open.
     * Returns the number of bytes freed.
     */
    suspend fun stashContent(documentId: String): Result<Long> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            var freed = 0L
            for (filename in doc.pages.map { it.filename }.distinct()) {
                val file = pageFile(documentId, filename)
                if (file.isFile) {
                    freed += file.length()
                    file.delete()
                }
            }
            clearWorkflowArtifacts(documentId)
            // These caches are keyed by content hashes, not doc id, so clearing
            // the whole derived cache is the safe move; it regenerates lazily.
            File(app.cacheDir, "page-thumbs").deleteRecursively()
            File(app.cacheDir, "exports").listFiles()
                ?.filter { it.name == "$documentId.pdf" || it.name == "${documentId}_redacted.pdf" }
                ?.forEach { it.delete() }
            File(documentDir(documentId), CLOUD_MARKER).writeText("1")
            Result.success(freed)
        }
    }

    /** Bytes of page content still on this device; zero for a stashed document. */
    suspend fun localContentBytes(documentId: String): Long = withContext(io) {
        if (isContentStashed(documentId)) return@withContext 0L
        readMetadata(documentId).getOrNull()
            ?.pages?.distinctBy { it.filename }?.sumOf { it.fileSizeBytes }
            ?: 0L
    }

    private companion object {
        const val CLOUD_MARKER = ".cloud-only"
    }

    suspend fun replacePages(documentId: String, keptFilenames: List<String>): Result<List<String>> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val kept = keptFilenames.mapNotNull { filename ->
                doc.pages.find { it.filename == filename }
            }
            val keptSet = keptFilenames.toSet()
            val removed = doc.pages.filter { it.filename !in keptSet }

            if (kept.isEmpty()) {
                deleteDocument(documentId)
                return@withLock Result.success(removed.map { it.filename })
            }

            val updated = kept.mapIndexed { index, page ->
                page.copy(pageNumber = index + 1)
            }
            val writeResult = writeMetadataTo(
                documentId,
                doc.copy(pages = updated.toMutableList(), updatedAt = System.currentTimeMillis()),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            )
            writeResult.getOrElse { return@withLock Result.failure(it) }
            deleteUnreferenced(documentId, removed, updated)
            Result.success(removed.map { it.filename })
        }
    }

    /**
     * Adds the merged page and, when [removeSources], removes the source pages in
     * a single metadata write. The merged page takes the position of the first
     * source so reading order is preserved. `ocrComplete` is recomputed so a page
     * without text is picked up by OCR later.
     */
    suspend fun insertMergedPage(
        documentId: String,
        mergedFilename: String,
        mergedFileSize: Long,
        sourcePageNumbers: List<Int>,
        removeSources: Boolean,
        mergedOcrText: String?,
    ): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            val sources = doc.pages.filter { it.pageNumber in sourcePageNumbers }
            val firstSourceIndex = doc.pages.indexOfFirst { it.pageNumber in sourcePageNumbers }
            val insertIndex = if (firstSourceIndex < 0) doc.pages.size else firstSourceIndex
            val kept = if (removeSources) doc.pages.filter { it.pageNumber !in sourcePageNumbers } else doc.pages.toList()
            val merged = StoredPage(
                pageNumber = 0,
                filename = mergedFilename,
                fileSizeBytes = mergedFileSize,
                ocrText = mergedOcrText,
                createdAt = System.currentTimeMillis(),
            )
            val result = kept.toMutableList().apply { add(insertIndex.coerceIn(0, size), merged) }
            result.forEachIndexed { index, page -> result[index] = page.copy(pageNumber = index + 1) }
            writeMetadataTo(
                documentId,
                doc.copy(
                    pages = result,
                    ocrComplete = result.all { it.ocrText != null },
                    updatedAt = System.currentTimeMillis(),
                ),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            ).getOrElse { return@withLock Result.failure(it) }
            if (removeSources) {
                deleteUnreferenced(documentId, sources, result)
            }
            Result.success(Unit)
        }
    }

    suspend fun updateSyncExclude(documentId: String, excluded: Boolean): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            writeMetadataTo(documentId, doc.copy(syncExclude = excluded), metadataVersion(documentId) + 1, metadataPassphrase(documentId))
        }
    }

    /** Recomputes `ocrComplete` from whether every page has text. */
    suspend fun refreshOcrComplete(documentId: String): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            writeMetadataTo(
                documentId,
                doc.copy(ocrComplete = doc.pages.isNotEmpty() && doc.pages.all { it.ocrText != null }),
                metadataVersion(documentId) + 1,
                metadataPassphrase(documentId),
            )
        }
    }

    /** Deletes a page file only when no page still references it (shared PDF sources). */
    suspend fun deleteFileIfUnreferenced(documentId: String, filename: String): Result<Unit> = withContext(io) {
        mutex.withLock {
            val doc = readMetadata(documentId).getOrElse { return@withLock Result.failure(it) }
            if (doc.pages.none { it.filename == filename }) {
                pageFile(documentId, filename).delete()
            }
            Result.success(Unit)
        }
    }

    private fun deleteUnreferenced(
        documentId: String,
        candidates: List<StoredPage>,
        remaining: List<StoredPage>,
    ) {
        val referenced = remaining.map { it.filename }.toSet()
        for (page in candidates) {
            if (page.filename !in referenced) pageFile(documentId, page.filename).delete()
        }
    }

    private fun renumberPages(doc: StoredDocument) {
        for ((i, page) in doc.pages.withIndex()) {
            doc.pages[i] = page.copy(pageNumber = i + 1)
        }
    }
}
