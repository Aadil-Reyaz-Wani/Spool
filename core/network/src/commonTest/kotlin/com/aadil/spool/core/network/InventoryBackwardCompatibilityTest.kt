package com.aadil.spool.core.network

import com.aadil.spool.core.model.InventoryPullPage
import com.aadil.spool.core.model.RemoteInventoryLog
import com.aadil.spool.core.model.RemoteInventorySnapshot
import com.aadil.spool.core.model.RemoteInventorySpool
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

// Freeze the previous client's history shape and ignoreUnknownKeys setting.
// Reusing the new RemoteInventoryLog here would not test an older client.
@Serializable
private data class LegacyInventoryLog(
    @SerialName("owner_id") val ownerId: String,
    val uuid: String,
    @SerialName("spool_uuid") val spoolUuid: String,
    @SerialName("deleted_at") val deletedAt: String?,
    val title: String,
    @SerialName("grams_used") val gramsUsed: Double,
    val timestamp: Long,
    @SerialName("is_failure") val isFailure: Boolean,
    @SerialName("price_per_print") val pricePerPrint: Double,
)

@Serializable
private data class LegacyInventorySnapshot(val spool: RemoteInventorySpool, val logs: List<LegacyInventoryLog>)

@Serializable
private data class LegacyInventoryPage(
    @SerialName("owner_id") val ownerId: String,
    val cursor: Long,
    @SerialName("next_cursor") val nextCursor: Long,
    @SerialName("has_more") val hasMore: Boolean,
    val snapshot: LegacyInventorySnapshot?,
)

class InventoryBackwardCompatibilityTest {
    private val legacyJson = Json { ignoreUnknownKeys = true }
    private val serverJson = Json { encodeDefaults = true }
    private val owner = "99000000-0000-4000-8000-000000000001"
    private val uuid = "99100000-0000-4000-8000-000000000001"
    private val spool = RemoteInventorySpool(owner, uuid, 2, null, "Legacy", "PLA", "Black", 123,
        1000.0, 850.0, 200, 60, "Keep data", 20.0, 123, null, null, 140.0, null)
    private fun snapshot(covered: Boolean?, deleted: String?) = RemoteInventorySnapshot(
        spool.copy(deletedAt = deleted), listOf(RemoteInventoryLog(owner,
            "99200000-0000-4000-8000-000000000001", uuid, deleted, "Original print", 100.5, 456, true, 2.01, covered)))
    private fun expected(deleted: String?) = LegacyInventorySnapshot(spool.copy(deletedAt = deleted),
        listOf(LegacyInventoryLog(owner, "99200000-0000-4000-8000-000000000001", uuid, deleted,
            "Original print", 100.5, 456, true, 2.01)))

    @Test fun oldClientReadsNewPullResponsesWithoutChangingInventoryValues() {
        for (covered in listOf(null, true, false)) for (deleted in listOf(null, "2026-12-26T00:00:00Z")) {
            val response = InventoryPullPage(owner, 1, 2, false, snapshot(covered, deleted))
            val decoded = legacyJson.decodeFromString<LegacyInventoryPage>(serverJson.encodeToString(response))
            assertEquals(LegacyInventoryPage(owner, 1, 2, false, expected(deleted)), decoded)
        }
    }

    @Test fun oldClientReadsNewConflictAndRecoverySnapshotsIncludingDeletedPrints() {
        for (covered in listOf(null, true, false)) for (deleted in listOf(null, "2026-12-26T00:00:00Z")) {
            val decoded = legacyJson.decodeFromString<LegacyInventorySnapshot>(
                serverJson.encodeToString(snapshot(covered, deleted)))
            assertEquals(expected(deleted), decoded)
        }
    }
}
