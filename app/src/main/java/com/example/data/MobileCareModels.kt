package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class DiagnosticReport(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val deviceSummary: String = "",
    val cameraSummary: String = "",
    val networkSummary: String = "",
    val storageSummary: String = "",
    val batterySummary: String = "",
    val aiInsights: String? = null,
    val unresolvedCount: Int = 0,
    val hasUnresolved: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class QuickFixLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val module: String = "",
    val title: String = "",
    val errorDetails: String = "",
    val outcome: String = "OPEN",
    val resultDetail: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun outcomeEnum(): FixOutcome =
        FixOutcome.entries.firstOrNull { it.name == outcome } ?: FixOutcome.OPEN
}

enum class FixOutcome {
    OPEN,
    SUCCESS,
    PARTIAL,
    UNAVAILABLE
}

@Keep
@IgnoreExtraProperties
data class UserPreferences(
    @DocumentId val id: String = "",
    val userId: String = "",
    val language: String = "bn",
    val networkEndpoint: String = DEFAULT_PROBE_URL,
    val largeFileThresholdMb: Int = DEFAULT_LARGE_FILE_MB,
    val oldFileThresholdDays: Int = DEFAULT_OLD_FILE_DAYS,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    companion object {
        const val DEFAULT_PROBE_URL = "https://www.gstatic.com/generate_204"
        const val DEFAULT_LARGE_FILE_MB = 25
        const val DEFAULT_OLD_FILE_DAYS = 90
    }
}

@Keep
@IgnoreExtraProperties
data class UserDiagnosticSummary(
    @DocumentId val id: String = "",
    val userId: String = "",
    val totalReports: Long = 0L,
    val lastUnresolvedCount: Int = 0,
    val lastScanTitle: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class PagedResult<T>(
    val items: List<T>,
    val lastSnapshot: DocumentSnapshot?,
    val hasMore: Boolean
)

data class QuickFixBatchItem(
    val issueId: String,
    val module: String,
    val title: String,
    val errorDetails: String,
    val outcome: FixOutcome,
    val resultDetail: String
)
