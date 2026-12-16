package com.example.diagnostics

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

enum class FileCategory {
    IMAGES,
    VIDEOS,
    AUDIO,
    DOCUMENTS,
    DOWNLOADS_APK,
    ARCHIVES,
    TEMP_LOG,
    OTHER
}

enum class StorageFilter {
    ALL,
    LARGE,
    OLD,
    TEMP
}

data class ScannedSafFile(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val category: FileCategory,
    val relativePath: String
)

data class DuplicateGroup(
    val hash: String,
    val sizeBytes: Long,
    val files: List<ScannedSafFile>
) {
    val reclaimableBytes: Long get() = sizeBytes * (files.size - 1).coerceAtLeast(0)
}

data class CacheSummary(
    val appInternalCacheBytes: Long = 0L,
    val appExternalCacheBytes: Long = 0L,
    val appTempBytes: Long = 0L
) {
    val totalReclaimableBytes: Long get() = appInternalCacheBytes + appExternalCacheBytes + appTempBytes
}

object StorageAndDuplicateEngine {

    fun classifyFile(name: String, mimeType: String): FileCategory {
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = mimeType.lowercase()
        return when {
            ext in setOf("tmp", "temp", "log", "bak", "cache", "chk") || name.startsWith("~$") ->
                FileCategory.TEMP_LOG
            mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp") ->
                FileCategory.IMAGES
            mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp") ->
                FileCategory.VIDEOS
            mime.startsWith("audio/") || ext in setOf("mp3", "wav", "m4a", "aac", "ogg", "flac") ->
                FileCategory.AUDIO
            ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2") ->
                FileCategory.ARCHIVES
            ext in setOf("apk", "xapk", "apks", "exe", "bin") ->
                FileCategory.DOWNLOADS_APK
            mime.startsWith("text/") || mime.contains("pdf") || mime.contains("document") ||
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "json", "md") ->
                FileCategory.DOCUMENTS
            else -> FileCategory.OTHER
        }
    }

    suspend fun scanSafTree(
        context: Context,
        treeUri: Uri,
        isPaused: StateFlow<Boolean>? = null,
        maxFiles: Int = 3000,
        onProgress: (Int, String) -> Unit = { _, _ -> }
    ): List<ScannedSafFile> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val results = mutableListOf<ScannedSafFile>()
        val queue = ArrayDeque<Pair<String, String>>()
        queue.add(rootDocId to "")

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        while (queue.isNotEmpty() && results.size < maxFiles) {
            currentCoroutineContext().ensureActive()
            while (isPaused?.value == true) {
                delay(200L)
                currentCoroutineContext().ensureActive()
            }

            val (dirDocId, relPrefix) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)

            try {
                resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (cursor.moveToNext() && results.size < maxFiles) {
                        currentCoroutineContext().ensureActive()
                        while (isPaused?.value == true) {
                            delay(200L)
                            currentCoroutineContext().ensureActive()
                        }

                        val docId = if (idCol >= 0) cursor.getString(idCol).orEmpty() else continue
                        val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else "unnamed"
                        val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                        val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L
                        val modified = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol) else 0L
                        val relPath = if (relPrefix.isBlank()) name else "$relPrefix/$name"

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (queue.size < 400) {
                                queue.add(docId to relPath)
                            }
                        } else {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            results.add(
                                ScannedSafFile(
                                    uri = docUri,
                                    name = name,
                                    mimeType = mime,
                                    sizeBytes = size.coerceAtLeast(0L),
                                    lastModifiedMs = modified,
                                    category = classifyFile(name, mime),
                                    relativePath = relPath
                                )
                            )
                            if (results.size % 15 == 0) {
                                onProgress(results.size, name)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Skip unreadable subdirectories gracefully
            }
        }
        onProgress(results.size, "Done")
        results
    }

    suspend fun findDuplicates(
        context: Context,
        files: List<ScannedSafFile>,
        isPaused: StateFlow<Boolean>,
        onProgress: (Int, Int, String) -> Unit
    ): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val sizeCandidates = files
            .filter { it.sizeBytes > 0L }
            .groupBy { it.sizeBytes }
            .filterValues { it.size >= 2 }

        val candidateList = sizeCandidates.values.flatten()
        val total = candidateList.size
        if (total == 0) return@withContext emptyList()

        val resolver = context.contentResolver
        val hashGroups = linkedMapOf<String, MutableList<ScannedSafFile>>()

        candidateList.forEachIndexed { index, file ->
            currentCoroutineContext().ensureActive()
            while (isPaused.value) {
                delay(200L)
                currentCoroutineContext().ensureActive()
            }
            onProgress(index + 1, total, file.name)
            val hash = computeSha256(resolver, file.uri)
            if (hash != null) {
                val key = "${file.sizeBytes}:$hash"
                hashGroups.getOrPut(key) { mutableListOf() }.add(file)
            }
        }

        hashGroups.values
            .filter { it.size >= 2 }
            .map { group ->
                val sorted = group.sortedBy { it.lastModifiedMs }
                DuplicateGroup(
                    hash = computeSha256ShortLabel(sorted.first()),
                    sizeBytes = sorted.first().sizeBytes,
                    files = sorted
                )
            }
            .sortedByDescending { it.reclaimableBytes }
    }

    private fun computeSha256ShortLabel(file: ScannedSafFile): String =
        "${file.sizeBytes}_${file.name.hashCode().toUInt().toString(16)}"

    private fun computeSha256(resolver: ContentResolver, uri: Uri): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            resolver.openInputStream(uri)?.use { input ->
                var read = input.read(buffer)
                while (read != -1) {
                    digest.update(buffer, 0, read)
                    read = input.read(buffer)
                }
            } ?: return null
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun deleteSafFiles(
        context: Context,
        files: List<ScannedSafFile>
    ): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var deletedCount = 0
        var reclaimedBytes = 0L
        for (file in files) {
            currentCoroutineContext().ensureActive()
            val deleted = try {
                DocumentsContract.deleteDocument(resolver, file.uri)
            } catch (_: Exception) {
                false
            }
            if (deleted) {
                deletedCount++
                reclaimedBytes += file.sizeBytes
            }
        }
        deletedCount to reclaimedBytes
    }

    fun inspectOwnAppCache(context: Context): CacheSummary {
        val internal = dirSize(context.cacheDir)
        val external = context.externalCacheDir?.let { dirSize(it) } ?: 0L
        val tempDir = File(context.filesDir, "temp_diag")
        val tempBytes = if (tempDir.exists()) dirSize(tempDir) else 0L
        return CacheSummary(
            appInternalCacheBytes = internal,
            appExternalCacheBytes = external,
            appTempBytes = tempBytes
        )
    }

    fun clearOwnAppCache(context: Context): Long {
        val before = inspectOwnAppCache(context).totalReclaimableBytes
        clearDirectoryContents(context.cacheDir)
        context.externalCacheDir?.let { clearDirectoryContents(it) }
        val tempDir = File(context.filesDir, "temp_diag")
        if (tempDir.exists()) clearDirectoryContents(tempDir)
        val after = inspectOwnAppCache(context).totalReclaimableBytes
        return (before - after).coerceAtLeast(0L)
    }

    fun clearOwnTempOnly(context: Context): Long {
        val tempDir = File(context.filesDir, "temp_diag")
        val before = if (tempDir.exists()) dirSize(tempDir) else 0L
        if (tempDir.exists()) clearDirectoryContents(tempDir)
        val after = if (tempDir.exists()) dirSize(tempDir) else 0L
        return (before - after).coerceAtLeast(0L)
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun clearDirectoryContents(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                child.deleteRecursively()
            } else {
                child.delete()
            }
        }
    }
}
