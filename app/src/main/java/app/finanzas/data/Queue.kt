package app.finanzas.data

import androidx.room.*
import app.finanzas.capture.*
import app.finanzas.filter.*
import kotlinx.coroutines.flow.Flow

enum class OutboxStatus { PENDING, SENDING, REGISTERED, REVIEW, ERROR }

@Entity(tableName = "outbox", indices = [Index(value = ["externalId"], unique = true)])
data class OutboxNotice(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val externalId: String,
    val source: Source,
    val packageName: String?,
    val sender: String,
    val title: String?,
    val text: String,
    val receivedAt: Long,
    val status: OutboxStatus = OutboxStatus.PENDING,
    val attempts: Int = 0,
    val lastError: String? = null,
    val sentAt: Long? = null,
    val owner: String? = null,
    val transactionId: String? = null,
    val amount: Double? = null,
    val type: String? = null,
    val description: String? = null,
    val parsed: String? = null,
    val choice: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "discarded")
data class DiscardedNotice(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val decision: Decision,
    val externalId: String? = null,
    val owner: String? = null,
    val source: Source,
    val packageName: String?,
    val appLabel: String?,
    val sender: String,
    val title: String?,
    val text: String,
    val receivedAt: Long,
) {
    fun captured() = CapturedNotice(source, packageName, sender, text, receivedAt, title = title)
}

fun CapturedNotice.queued() = OutboxNotice(externalId = ExternalId.of(this), source = source,
    packageName = packageName, sender = sender, title = title, text = text, receivedAt = postedAt)


fun interface NoticeProcessor { fun enqueue() }

@Dao
abstract class QueueDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insert(notice: OutboxNotice): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun discard(notice: DiscardedNotice): Long
    @Update abstract suspend fun update(item: OutboxNotice)
    @Query("SELECT * FROM outbox WHERE (owner IS NULL OR owner=:owner) AND status IN ('PENDING','ERROR') AND id>:afterId ORDER BY id LIMIT 25")
    abstract suspend fun batch(owner: String, afterId: Long): List<OutboxNotice>
    @Query("SELECT * FROM outbox WHERE (owner IS NULL OR owner=:owner) AND status IN (:states) AND id<:before ORDER BY id DESC LIMIT :limit")
    abstract suspend fun page(owner: String, states: List<OutboxStatus>, before: Long, limit: Int): List<OutboxNotice>
    @Query("SELECT * FROM discarded WHERE (owner IS NULL OR owner=:owner) AND id<:before ORDER BY id DESC LIMIT :limit")
    abstract suspend fun discarded(owner: String, before: Long, limit: Int): List<DiscardedNotice>
    @Query("SELECT count(*) FROM outbox WHERE (owner IS NULL OR owner=:owner) AND status IN (:states)")
    abstract suspend fun count(owner: String, states: List<OutboxStatus>): Int
    @Query("SELECT EXISTS(SELECT 1 FROM discarded WHERE externalId=:key UNION ALL SELECT 1 FROM outbox WHERE externalId=:key)")
    abstract suspend fun seen(key: String): Boolean
    @Query("UPDATE outbox SET status='PENDING' WHERE status='SENDING'")
    abstract suspend fun resetStuckSending()
    @Query("SELECT * FROM outbox WHERE id=:id AND (owner IS NULL OR owner=:owner)")
    abstract suspend fun find(id: Long, owner: String): OutboxNotice?
    @Query("SELECT * FROM discarded WHERE id=:id AND (owner IS NULL OR owner=:owner)")
    abstract suspend fun findDiscarded(id: Long, owner: String): DiscardedNotice?
    @Query("DELETE FROM outbox WHERE id=:id") abstract suspend fun delete(id: Long)
    @Query("DELETE FROM discarded WHERE id=:id") abstract suspend fun deleteDiscarded(id: Long)
    @Transaction open suspend fun move(item: OutboxNotice, reason: Decision) {
        discard(DiscardedNotice(decision = reason, externalId = item.externalId, owner = item.owner,
            source = item.source, packageName = item.packageName, appLabel = null, sender = item.sender,
            title = item.title, text = item.text, receivedAt = item.receivedAt))
        delete(item.id)
    }
    @Query("DELETE FROM outbox WHERE status = 'REGISTERED' AND sentAt < :before") abstract suspend fun deleteSentBefore(before: Long)
    @Query("DELETE FROM discarded WHERE receivedAt < :before") abstract suspend fun deleteDiscardedBefore(before: Long)
}

object Retention {
    const val CLEANUP_INTERVAL_DAYS = 1L
    const val DAY_MS = 24 * 60 * 60 * 1000L
    const val SENT_MS = 30 * DAY_MS
    const val DISCARDED_MS = 7 * DAY_MS
}
