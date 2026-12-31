package app.finanzas.data

import android.content.Context
import androidx.room.*
import app.finanzas.capture.Source
import app.finanzas.config.KeystoreCipher
import kotlinx.coroutines.flow.Flow
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Entity(tableName = "exploration_notices", indices = [Index("packageName"), Index("sender")])
data class ExplorationNotice(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: Source,
    val packageName: String?,
    val appLabel: String?,
    val sender: String,
    val text: String,
    val postedAt: Long,
    val hasAmount: Boolean,
    val notificationKey: String? = null,
    val title: String? = null,
)

enum class RuleType { APP, SMS_PREFIX, ALERT_PATTERN, EXPLORATION_EXCLUDED }

@Entity(tableName = "allowed_rules", indices = [Index(value = ["type", "value"], unique = true)])
data class AllowedRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: RuleType,
    val value: String,
    val createdAt: Long = System.currentTimeMillis(),
)

data class NoticeGroup(val groupKey: String, val displayName: String, val count: Int,
    val amountCount: Int, val lastPostedAt: Long)

@Dao
interface ExplorationDao {
    @Query("SELECT * FROM exploration_notices ORDER BY id DESC LIMIT 500") suspend fun recent(): List<ExplorationNotice>
    @Insert suspend fun insert(notice: ExplorationNotice)
    @Query("DELETE FROM exploration_notices") suspend fun deleteAll()
    @Query("DELETE FROM exploration_notices WHERE packageName = :packageName") suspend fun deleteApp(packageName: String)
    @Query("SELECT COUNT(*) FROM exploration_notices") fun count(): Flow<Int>
    @Query("""SELECT packageName AS groupKey, COALESCE(MAX(appLabel), packageName) AS displayName,
        COUNT(*) AS count, SUM(hasAmount) AS amountCount, MAX(postedAt) AS lastPostedAt
        FROM exploration_notices WHERE source = 'NOTIFICATION' AND packageName IS NOT NULL
        GROUP BY packageName ORDER BY lastPostedAt DESC""")
    fun apps(): Flow<List<NoticeGroup>>
    @Query("""SELECT sender AS groupKey, sender AS displayName, COUNT(*) AS count,
        SUM(hasAmount) AS amountCount, MAX(postedAt) AS lastPostedAt
        FROM exploration_notices WHERE source = 'SMS' GROUP BY sender ORDER BY lastPostedAt DESC""")
    fun sms(): Flow<List<NoticeGroup>>
    @Query("""SELECT * FROM exploration_notices WHERE source = :source AND
        ((:source = 'SMS' AND sender = :key) OR (:source = 'NOTIFICATION' AND packageName = :key))
        ORDER BY postedAt DESC, id DESC""")
    fun notices(source: Source, key: String): Flow<List<ExplorationNotice>>
}

@Dao
interface AllowedRulesDao {
    @Query("DELETE FROM allowed_rules") suspend fun clear()
    @Query("SELECT * FROM allowed_rules ORDER BY createdAt DESC") fun all(): Flow<List<AllowedRule>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(rule: AllowedRule)
    @Query("DELETE FROM allowed_rules WHERE type = :type AND value = :value")
    suspend fun remove(type: RuleType, value: String)
}

@Database(entities = [ExplorationNotice::class, AllowedRule::class, OutboxNotice::class, DiscardedNotice::class], version = 2, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun exploration(): ExplorationDao
    abstract fun allowedRules(): AllowedRulesDao
    abstract fun queue(): QueueDao

    companion object {
        fun open(context: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val key = DatabaseKey(context.filesDir, KeystoreCipher()).load()
            return Room.databaseBuilder(context, AppDatabase::class.java, "finanzas.db")
                .openHelperFactory(SupportOpenHelperFactory(key))
                .addMigrations(object : androidx.room.migration.Migration(1, 2) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        for (column in listOf("owner", "transactionId", "description", "parsed", "choice", "type"))
                            db.execSQL("ALTER TABLE outbox ADD COLUMN $column TEXT")
                        db.execSQL("ALTER TABLE outbox ADD COLUMN amount REAL")
                        db.execSQL("ALTER TABLE discarded ADD COLUMN externalId TEXT")
                        db.execSQL("ALTER TABLE discarded ADD COLUMN owner TEXT")
                        db.execSQL("UPDATE outbox SET status='REGISTERED' WHERE status='SENT'")
                    }
                }).build()
        }
    }
}
