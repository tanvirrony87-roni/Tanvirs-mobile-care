package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

class MobileCareRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        const val REPORTS_PAGE_SIZE = 10
        const val QUICK_FIX_PAGE_SIZE = 12
        private const val MAX_BATCH_DELETE_SIZE = 450
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
        private val VALID_URL_REGEX = Regex("^https?://[^\\s]+$")
    }

    // Tracks known document existence from prior reads/writes to eliminate redundant pre-write get() reads.
    private val knownQuickFixIds = ConcurrentHashMap.newKeySet<String>()
    private val preferencesExists = ConcurrentHashMap<String, Boolean>()
    private val summaryExists = ConcurrentHashMap<String, Boolean>()

    private fun requireSignedInUid(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUserId) { "Signed-in user mismatch; refusing cross-user operation." }
        return uid
    }

    private fun sanitizeId(rawId: String, fallback: String): String =
        rawId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128).ifBlank { fallback }

    private fun sanitizeProbeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().take(300)
        return if (trimmed.length >= 8 && VALID_URL_REGEX.matches(trimmed)) {
            trimmed
        } else {
            UserPreferences.DEFAULT_PROBE_URL
        }
    }

    private fun buildReportsQuery(
        userId: String,
        unresolvedOnly: Boolean,
        startAfterSnapshot: DocumentSnapshot? = null
    ): Query {
        var query: Query = db.collection("users").document(userId).collection("reports")
        if (unresolvedOnly) {
            query = query.whereEqualTo("hasUnresolved", true)
        }
        query = query.orderBy("updatedAt", Query.Direction.DESCENDING)
        if (startAfterSnapshot != null) {
            query = query.startAfter(startAfterSnapshot)
        }
        return query.limit((REPORTS_PAGE_SIZE + 1).toLong())
    }

    private fun buildQuickFixesQuery(
        userId: String,
        moduleFilter: String?,
        outcomeFilter: FixOutcome?,
        startAfterSnapshot: DocumentSnapshot? = null
    ): Query {
        var query: Query = db.collection("users").document(userId).collection("quickFixes")
        if (!moduleFilter.isNullOrBlank()) {
            query = query.whereEqualTo("module", moduleFilter.take(60))
        }
        if (outcomeFilter != null) {
            query = query.whereEqualTo("outcome", outcomeFilter.name)
        }
        query = query.orderBy("updatedAt", Query.Direction.DESCENDING)
        if (startAfterSnapshot != null) {
            query = query.startAfter(startAfterSnapshot)
        }
        return query.limit((QUICK_FIX_PAGE_SIZE + 1).toLong())
    }

    fun observeReportsPage(
        userId: String,
        unresolvedOnly: Boolean = false
    ): Flow<PagedResult<DiagnosticReport>> =
        buildReportsQuery(userId, unresolvedOnly)
            .snapshots()
            .map { snapshot ->
                val docs = snapshot.documents
                val hasMore = docs.size > REPORTS_PAGE_SIZE
                val pageDocs = if (hasMore) docs.take(REPORTS_PAGE_SIZE) else docs
                val items = pageDocs.mapNotNull { doc ->
                    doc.toObject(
                        DiagnosticReport::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                PagedResult(
                    items = items,
                    lastSnapshot = pageDocs.lastOrNull(),
                    hasMore = hasMore
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == userId) {
                    handleFirestoreError(firestoreError ?: error, OperationType.LIST, "users/$userId/reports")
                }
                throw error
            }

    suspend fun loadMoreReports(
        userId: String,
        afterSnapshot: DocumentSnapshot,
        unresolvedOnly: Boolean = false
    ): Result<PagedResult<DiagnosticReport>> {
        val listPath = "users/$userId/reports"
        return try {
            val uid = requireSignedInUid(userId)
            val snapshot = buildReportsQuery(uid, unresolvedOnly, afterSnapshot).get().await()
            val docs = snapshot.documents
            val hasMore = docs.size > REPORTS_PAGE_SIZE
            val pageDocs = if (hasMore) docs.take(REPORTS_PAGE_SIZE) else docs
            val items = pageDocs.mapNotNull { doc ->
                doc.toObject(
                    DiagnosticReport::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            Result.success(PagedResult(items = items, lastSnapshot = pageDocs.lastOrNull(), hasMore = hasMore))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, listPath)
            Result.failure(e)
        }
    }

    fun observeQuickFixesPage(
        userId: String,
        moduleFilter: String? = null,
        outcomeFilter: FixOutcome? = null
    ): Flow<PagedResult<QuickFixLog>> =
        buildQuickFixesQuery(userId, moduleFilter, outcomeFilter)
            .snapshots()
            .map { snapshot ->
                val docs = snapshot.documents
                val hasMore = docs.size > QUICK_FIX_PAGE_SIZE
                val pageDocs = if (hasMore) docs.take(QUICK_FIX_PAGE_SIZE) else docs
                pageDocs.forEach { doc -> knownQuickFixIds.add("$userId/${doc.id}") }
                val items = pageDocs.mapNotNull { doc ->
                    doc.toObject(
                        QuickFixLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                PagedResult(
                    items = items,
                    lastSnapshot = pageDocs.lastOrNull(),
                    hasMore = hasMore
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == userId) {
                    handleFirestoreError(firestoreError ?: error, OperationType.LIST, "users/$userId/quickFixes")
                }
                throw error
            }

    suspend fun loadMoreQuickFixes(
        userId: String,
        afterSnapshot: DocumentSnapshot,
        moduleFilter: String? = null,
        outcomeFilter: FixOutcome? = null
    ): Result<PagedResult<QuickFixLog>> {
        val listPath = "users/$userId/quickFixes"
        return try {
            val uid = requireSignedInUid(userId)
            val snapshot = buildQuickFixesQuery(uid, moduleFilter, outcomeFilter, afterSnapshot).get().await()
            val docs = snapshot.documents
            val hasMore = docs.size > QUICK_FIX_PAGE_SIZE
            val pageDocs = if (hasMore) docs.take(QUICK_FIX_PAGE_SIZE) else docs
            pageDocs.forEach { doc -> knownQuickFixIds.add("$uid/${doc.id}") }
            val items = pageDocs.mapNotNull { doc ->
                doc.toObject(
                    QuickFixLog::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            Result.success(PagedResult(items = items, lastSnapshot = pageDocs.lastOrNull(), hasMore = hasMore))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, listPath)
            Result.failure(e)
        }
    }

    fun observeSummary(userId: String): Flow<UserDiagnosticSummary?> =
        db.collection("users").document(userId).collection("meta").document("summary")
            .snapshots()
            .map { snapshot ->
                summaryExists[userId] = snapshot.exists()
                if (snapshot.exists()) {
                    snapshot.toObject(
                        UserDiagnosticSummary::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                } else {
                    null
                }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == userId) {
                    handleFirestoreError(firestoreError ?: error, OperationType.GET, "users/$userId/meta/summary")
                }
                throw error
            }

    // One-shot read at startup instead of keeping a permanent snapshot listener open on rare preferences edits.
    suspend fun getPreferencesOnce(userId: String): Result<UserPreferences?> {
        val docPath = "users/$userId/preferences/default"
        return try {
            val uid = requireSignedInUid(userId)
            val snapshot = db.collection("users").document(uid)
                .collection("preferences").document("default")
                .get()
                .await()
            preferencesExists[uid] = snapshot.exists()
            val prefs = if (snapshot.exists()) {
                snapshot.toObject(
                    UserPreferences::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            } else {
                null
            }
            Result.success(prefs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    // Batches report creation, active quick-fix logs sync, and summary counter update in a single commit.
    suspend fun saveReportWithBatch(
        userId: String,
        title: String,
        deviceSummary: String,
        cameraSummary: String,
        networkSummary: String,
        storageSummary: String,
        batterySummary: String,
        aiInsights: String?,
        unresolvedCount: Int,
        quickFixes: List<QuickFixBatchItem> = emptyList()
    ): Result<String> {
        var docPath = "users/$userId/reports"
        return try {
            val uid = requireSignedInUid(userId)
            val userDoc = db.collection("users").document(uid)
            val reportRef = userDoc.collection("reports").document()
            docPath = reportRef.path

            val safeTitle = title.trim().ifBlank { "Mobile Care Report" }.take(160)
            val safeUnresolved = unresolvedCount.coerceIn(0, 500)
            val hasUnresolved = safeUnresolved > 0

            val reportPayload = mutableMapOf<String, Any>(
                "userId" to uid,
                "title" to safeTitle,
                "deviceSummary" to deviceSummary.take(600),
                "cameraSummary" to cameraSummary.take(600),
                "networkSummary" to networkSummary.take(600),
                "storageSummary" to storageSummary.take(600),
                "batterySummary" to batterySummary.take(400),
                "unresolvedCount" to safeUnresolved,
                "hasUnresolved" to hasUnresolved,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!aiInsights.isNullOrBlank()) {
                reportPayload["aiInsights"] = aiInsights.take(4000)
            }

            val summaryRef = userDoc.collection("meta").document("summary")
            val hasSummary = summaryExists[uid] ?: summaryRef.get().await().exists().also {
                summaryExists[uid] = it
            }

            val cappedIssues = quickFixes.take(15).distinctBy { sanitizeId(it.issueId, "issue_default") }
            val issueExistence = mutableMapOf<String, Boolean>()
            for (item in cappedIssues) {
                val safeId = sanitizeId(item.issueId, "issue_default")
                val cacheKey = "$uid/$safeId"
                if (cacheKey in knownQuickFixIds) {
                    issueExistence[safeId] = true
                } else {
                    val exists = userDoc.collection("quickFixes").document(safeId).get().await().exists()
                    issueExistence[safeId] = exists
                }
            }

            val batch = db.batch()
            batch.set(reportRef, reportPayload)

            for (item in cappedIssues) {
                val safeId = sanitizeId(item.issueId, "issue_default")
                val issueRef = userDoc.collection("quickFixes").document(safeId)
                if (issueExistence[safeId] == true) {
                    batch.update(
                        issueRef,
                        mapOf(
                            "errorDetails" to item.errorDetails.take(600),
                            "outcome" to item.outcome.name,
                            "resultDetail" to item.resultDetail.take(600),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    batch.set(
                        issueRef,
                        mapOf(
                            "userId" to uid,
                            "module" to item.module.take(60).ifBlank { "General" },
                            "title" to item.title.take(180).ifBlank { "Issue" },
                            "errorDetails" to item.errorDetails.take(600),
                            "outcome" to item.outcome.name,
                            "resultDetail" to item.resultDetail.take(600),
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }

            if (hasSummary) {
                batch.update(
                    summaryRef,
                    mapOf(
                        "totalReports" to FieldValue.increment(1L),
                        "lastUnresolvedCount" to safeUnresolved,
                        "lastScanTitle" to safeTitle,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    summaryRef,
                    mapOf(
                        "userId" to uid,
                        "totalReports" to 1L,
                        "lastUnresolvedCount" to safeUnresolved,
                        "lastScanTitle" to safeTitle,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            batch.commit().await()
            summaryExists[uid] = true
            cappedIssues.forEach { item ->
                knownQuickFixIds.add("$uid/${sanitizeId(item.issueId, "issue_default")}")
            }
            Result.success(reportRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteReport(userId: String, reportId: String): Result<Unit> =
        deleteReportsBatch(userId, listOf(reportId)).map { Unit }

    suspend fun deleteReportsBatch(userId: String, reportIds: List<String>): Result<Int> {
        val validIds = reportIds.filter { it.isNotBlank() && VALID_ID_REGEX.matches(it) }.distinct()
        if (validIds.isEmpty()) return Result.success(0)
        val basePath = "users/$userId/reports"
        return try {
            val uid = requireSignedInUid(userId)
            val userDoc = db.collection("users").document(uid)
            val summaryRef = userDoc.collection("meta").document("summary")
            val summarySnap = if (summaryExists[uid] != false) summaryRef.get().await() else null
            var remainingSummaryTotal = if (summarySnap != null && summarySnap.exists()) {
                summaryExists[uid] = true
                (summarySnap.getLong("totalReports") ?: 0L).coerceAtLeast(0L)
            } else {
                if (summarySnap != null) summaryExists[uid] = false
                null
            }

            var deletedTotal = 0
            for (chunk in validIds.chunked(MAX_BATCH_DELETE_SIZE)) {
                val batch = db.batch()
                for (id in chunk) {
                    batch.delete(userDoc.collection("reports").document(id))
                }
                if (remainingSummaryTotal != null) {
                    remainingSummaryTotal = (remainingSummaryTotal - chunk.size.toLong()).coerceAtLeast(0L)
                    batch.update(
                        summaryRef,
                        mapOf(
                            "totalReports" to remainingSummaryTotal,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
                deletedTotal += chunk.size
            }
            Result.success(deletedTotal)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, basePath)
            Result.failure(e)
        }
    }

    suspend fun upsertQuickFixLog(
        userId: String,
        issueId: String,
        module: String,
        title: String,
        errorDetails: String,
        outcome: FixOutcome,
        resultDetail: String
    ): Result<Unit> {
        val safeId = sanitizeId(issueId, "issue_default")
        val docPath = "users/$userId/quickFixes/$safeId"
        return try {
            val uid = requireSignedInUid(userId)
            val docRef = db.collection("users").document(uid).collection("quickFixes").document(safeId)
            val cacheKey = "$uid/$safeId"
            val updatePayload = mapOf(
                "errorDetails" to errorDetails.take(600),
                "outcome" to outcome.name,
                "resultDetail" to resultDetail.take(600),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val createPayload = mapOf(
                "userId" to uid,
                "module" to module.take(60).ifBlank { "General" },
                "title" to title.take(180).ifBlank { "Issue" },
                "errorDetails" to errorDetails.take(600),
                "outcome" to outcome.name,
                "resultDetail" to resultDetail.take(600),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            if (cacheKey in knownQuickFixIds) {
                try {
                    docRef.update(updatePayload).await()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                        docRef.set(createPayload).await()
                    } else {
                        throw e
                    }
                }
            } else {
                val existing = docRef.get().await()
                if (existing.exists()) {
                    docRef.update(updatePayload).await()
                } else {
                    docRef.set(createPayload).await()
                }
                knownQuickFixIds.add(cacheKey)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun savePreferences(
        userId: String,
        language: String,
        networkEndpoint: String,
        largeFileThresholdMb: Int,
        oldFileThresholdDays: Int
    ): Result<Unit> {
        val docPath = "users/$userId/preferences/default"
        return try {
            val uid = requireSignedInUid(userId)
            val safeLang = if (language == "en") "en" else "bn"
            val safeEndpoint = sanitizeProbeUrl(networkEndpoint)
            val safeLargeMb = largeFileThresholdMb.coerceIn(1, 5000)
            val safeOldDays = oldFileThresholdDays.coerceIn(1, 3650)
            val docRef = db.collection("users").document(uid).collection("preferences").document("default")

            val updatePayload = mapOf(
                "language" to safeLang,
                "networkEndpoint" to safeEndpoint,
                "largeFileThresholdMb" to safeLargeMb,
                "oldFileThresholdDays" to safeOldDays,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val createPayload = mapOf(
                "userId" to uid,
                "language" to safeLang,
                "networkEndpoint" to safeEndpoint,
                "largeFileThresholdMb" to safeLargeMb,
                "oldFileThresholdDays" to safeOldDays,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            when (preferencesExists[uid]) {
                true -> {
                    try {
                        docRef.update(updatePayload).await()
                    } catch (e: FirebaseFirestoreException) {
                        if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                            docRef.set(createPayload).await()
                        } else {
                            throw e
                        }
                    }
                }
                false -> {
                    docRef.set(createPayload).await()
                    preferencesExists[uid] = true
                }
                null -> {
                    val existing = docRef.get().await()
                    if (existing.exists()) {
                        docRef.update(updatePayload).await()
                    } else {
                        docRef.set(createPayload).await()
                    }
                    preferencesExists[uid] = true
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }
}
