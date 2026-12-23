package com.novaai.app.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "messages", indices = [Index("conversationId")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String, // "user" | "model"
    val content: String,
    val timestamp: Long,
    val isError: Boolean = false,
    val imagePath: String? = null,
    val thinkContent: String? = null
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    val updatedAt: Long
)

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    val createdAt: Long,
    val isActive: Boolean = true,
    val priority: Int = 1,
    val source: String = "explicit",
    val category: String = "fact",
    val key: String = ""
)

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val done: Boolean = false,
    val createdAt: Long,
    val completedAt: Long? = null
)

/** পুরোনো কথোপকথনের সারসংক্ষেপ: [upToMessageId] পর্যন্ত মেসেজ এতে ঢুকে গেছে। */
@Entity(tableName = "summaries")
data class SummaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val content: String,
    val upToMessageId: Long,
    val createdAt: Long
)

/** "আম্মু" → ফোনবইয়ের "Rahima Begum" (বা সরাসরি নম্বর)। */
@Entity(tableName = "contact_aliases")
data class ContactAliasEntity(
    @PrimaryKey val alias: String,
    val contactName: String
)

/**
 * Routine: নির্দিষ্ট সময়ে ধাপ-ভিত্তিক কাজ। [steps] = JSON array, প্রতিটি {action,target,value,text}।
 * [days] = bitmask (bit0=রবি … bit6=শনি), 127 = প্রতিদিন।
 */
@Entity(tableName = "routines")
data class RoutineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val steps: String,
    val hour: Int,
    val minute: Int,
    val days: Int,
    val enabled: Boolean,
    val lastRunAt: Long
)

// Full-text search (FTS4): মেসেজ ও মেমরি খোঁজার জন্য।
@Entity(tableName = "messages_fts")
@Fts4(contentEntity = MessageEntity::class)
data class MessageFts(val content: String)

@Entity(tableName = "memories_fts")
@Fts4(contentEntity = MemoryEntity::class)
data class MemoryFts(val content: String)

@Dao
interface ChatDao {
    @Insert suspend fun insertConversation(c: ConversationEntity): Long
    @Insert suspend fun insertMessage(m: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY timestamp, id")
    fun messages(cid: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY timestamp DESC, id DESC LIMIT :n")
    suspend fun lastMessages(cid: Long, n: Int): List<MessageEntity>

    @Query("SELECT id FROM conversations ORDER BY updatedAt DESC LIMIT 1")
    suspend fun latestConversationId(): Long?

    @Query("UPDATE messages SET content = :c, isError = :e WHERE id = :id")
    suspend fun updateMessage(id: Long, c: String, e: Boolean)

    @Query("UPDATE conversations SET updatedAt = :t WHERE id = :id")
    suspend fun touch(id: Long, t: Long)

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun conversations(): Flow<List<ConversationEntity>>
    @Query("DELETE FROM messages WHERE conversationId = :cid")
    suspend fun deleteMessages(cid: Long)
    @Query("DELETE FROM conversations WHERE id = :cid")
    suspend fun deleteConversation(cid: Long)

    // ---- খোঁজা ----
    @Query("SELECT messages.* FROM messages JOIN messages_fts ON messages.id = messages_fts.docid " +
        "WHERE messages_fts MATCH :q ORDER BY messages.timestamp DESC LIMIT :n")
    suspend fun searchFts(q: String, n: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE content LIKE '%' || :q || '%' ORDER BY timestamp DESC LIMIT :n")
    suspend fun searchLike(q: String, n: Int): List<MessageEntity>

    // ---- সারসংক্ষেপ ----
    @Insert suspend fun insertSummary(s: SummaryEntity): Long

    @Query("SELECT * FROM summaries WHERE conversationId = :cid ORDER BY upToMessageId DESC LIMIT 1")
    suspend fun latestSummary(cid: Long): SummaryEntity?

    @Query("SELECT * FROM summaries WHERE conversationId != :cid ORDER BY id DESC LIMIT :n")
    suspend fun recentSummaries(cid: Long, n: Int): List<SummaryEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :cid AND id > :afterId AND isError = 0 ORDER BY id")
    suspend fun messagesAfter(cid: Long, afterId: Long): List<MessageEntity>
}

@Dao
interface AliasDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(a: ContactAliasEntity)

    @Query("SELECT * FROM contact_aliases ORDER BY alias")
    fun all(): Flow<List<ContactAliasEntity>>

    @Query("SELECT contactName FROM contact_aliases WHERE alias = :alias COLLATE NOCASE LIMIT 1")
    suspend fun resolve(alias: String): String?

    @Query("DELETE FROM contact_aliases WHERE alias = :alias")
    suspend fun delete(alias: String)
}

@Dao
interface RoutineDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(r: RoutineEntity): Long

    @Query("SELECT * FROM routines ORDER BY hour, minute")
    fun all(): Flow<List<RoutineEntity>>

    @Query("SELECT * FROM routines WHERE enabled = 1")
    suspend fun enabled(): List<RoutineEntity>

    @Query("SELECT * FROM routines WHERE id = :id")
    suspend fun get(id: Long): RoutineEntity?
    @Query("SELECT * FROM routines ORDER BY hour, minute")
    suspend fun allOnce(): List<RoutineEntity>

    @Query("UPDATE routines SET lastRunAt = :t WHERE id = :id")
    suspend fun setLastRun(id: Long, t: Long)

    @Query("DELETE FROM routines WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface MemoryDao {
    @Insert suspend fun insert(m: MemoryEntity): Long

    @Query("SELECT * FROM memories WHERE isActive = 1 ORDER BY createdAt DESC")
    fun all(): Flow<List<MemoryEntity>>

    @Query("SELECT content FROM memories WHERE isActive = 1 ORDER BY priority DESC, createdAt DESC LIMIT 30")
    suspend fun top(): List<String>

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)
    @Query("UPDATE memories SET content = :c WHERE id = :id")
    suspend fun updateContent(id: Long, c: String)

    @Query("SELECT * FROM memories WHERE isActive = 1 AND (content LIKE '%' || :q || '%' OR key LIKE '%' || :q || '%') ORDER BY priority DESC, createdAt DESC LIMIT 20")
    suspend fun search(q: String): List<MemoryEntity>

    @Query("DELETE FROM memories WHERE key = :key AND key != ''")
    suspend fun deleteByKey(key: String)

    @Query("UPDATE memories SET content = :c, category = :cat, priority = :p, source = :s, createdAt = :t WHERE key = :k AND key != '' AND isActive = 1")
    suspend fun updateByKey(k: String, c: String, cat: String, p: Int, s: String, t: Long): Int

    @Query("SELECT * FROM memories WHERE isActive = 1 AND priority >= 2 ORDER BY createdAt DESC LIMIT :n")
    suspend fun identity(n: Int): List<MemoryEntity>

    @Query("SELECT memories.* FROM memories JOIN memories_fts ON memories.id = memories_fts.docid WHERE memories_fts MATCH :q AND memories.isActive = 1 LIMIT :n")
    suspend fun searchFtsFull(q: String, n: Int): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE isActive = 1 AND (:q = '' OR content LIKE '%' || :q || '%' OR key LIKE '%' || :q || '%' OR category LIKE '%' || :q || '%') ORDER BY priority DESC, createdAt DESC LIMIT :n OFFSET :o")
    suspend fun searchPage(q: String, n: Int, o: Int): List<MemoryEntity>

    @Query("SELECT COUNT(*) FROM memories WHERE isActive = 1 AND (:q = '' OR content LIKE '%' || :q || '%' OR key LIKE '%' || :q || '%' OR category LIKE '%' || :q || '%')")
    suspend fun countMatching(q: String): Int

    @Query("DELETE FROM memories WHERE content = :content")
    suspend fun deleteByContent(content: String)

    @Query("SELECT * FROM memories ORDER BY priority DESC, createdAt DESC")
    suspend fun allOnce(): List<MemoryEntity>

    @Query("UPDATE memories SET isActive = :active WHERE id = :id")
    suspend fun setActive(id: Long, active: Boolean)

    @Query("SELECT memories.content FROM memories JOIN memories_fts ON memories.id = memories_fts.docid " +
        "WHERE memories_fts MATCH :q AND memories.isActive = 1 LIMIT :n")
    suspend fun searchFts(q: String, n: Int): List<String>

    @Query("SELECT content FROM memories WHERE isActive = 1 AND content LIKE '%' || :q || '%' LIMIT :n")
    suspend fun searchLike(q: String, n: Int): List<String>
}

@Dao
interface TaskDao {
    @Insert suspend fun insert(t: TaskEntity): Long

    @Query("SELECT * FROM tasks ORDER BY done, createdAt DESC")
    fun all(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    suspend fun allOnce(): List<TaskEntity>

    @Query("UPDATE tasks SET done = :done, completedAt = :t WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean, t: Long?)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface NoteDao {
    @Insert suspend fun insert(n: NoteEntity): Long

    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    fun all(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    suspend fun allOnce(): List<NoteEntity>

    @Query("UPDATE notes SET title = :title, body = :body, updatedAt = :t WHERE id = :id")
    suspend fun update(id: Long, title: String, body: String, t: Long)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun delete(id: Long)
}

@Entity(tableName = "ledger_entries")
data class LedgerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val amount: Double,
    val at: Long,
    val clientOrVendor: String = "",
    val type: String = "expense",
    val currency: String = "BDT",
    val note: String = "",
    val dueAt: Long? = null,
    val settled: Boolean = true
)

@Dao
interface LedgerDao {
    @Insert suspend fun insert(e: LedgerEntity): Long
    @Query("SELECT * FROM ledger_entries ORDER BY at DESC LIMIT 10")
    suspend fun recent(): List<LedgerEntity>
    @Query("SELECT COALESCE(SUM(amount),0) FROM ledger_entries")
    suspend fun total(): Double
    @Query("SELECT COUNT(*) FROM ledger_entries")
    suspend fun count(): Int
    @Query("SELECT * FROM ledger_entries ORDER BY at DESC")
    fun allFlow(): kotlinx.coroutines.flow.Flow<List<LedgerEntity>>
    @Query("DELETE FROM ledger_entries WHERE id = :id")
    suspend fun delete(id: Long)
    @Query("UPDATE ledger_entries SET settled = :settled WHERE id = :id")
    suspend fun setSettled(id: Long, settled: Boolean)
    @Query("UPDATE ledger_entries SET title = :title, amount = :amount, dueAt = :dueAt WHERE id = :id")
    suspend fun update(id: Long, title: String, amount: Double, dueAt: Long?)
}

@Entity(tableName = "headlines", indices = [Index(value = ["link"], unique = true)])
data class HeadlineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val link: String,
    val source: String = "RSS",
    val category: String = "general",
    val fetchedAt: Long,
    val saved: Boolean = false,
    val read: Boolean = false,
    val imageUrl: String = ""
)

@Dao
interface HeadlineDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(h: HeadlineEntity): Long
    @Query("SELECT * FROM headlines ORDER BY fetchedAt DESC LIMIT 30")
    suspend fun recent(): List<HeadlineEntity>
    @Query("UPDATE headlines SET saved = :saved WHERE id = :id")
    suspend fun setSaved(id: Long, saved: Boolean)
    @Query("UPDATE headlines SET `read` = 1 WHERE id = :id")
    suspend fun markRead(id: Long)
    @Query("SELECT * FROM headlines ORDER BY saved DESC, fetchedAt DESC LIMIT 120")
    fun allFlow(): kotlinx.coroutines.flow.Flow<List<HeadlineEntity>>
    @Query("SELECT COUNT(*) FROM headlines WHERE title = :t")
    suspend fun countTitle(t: String): Int
    @Query("DELETE FROM headlines WHERE title = :t")
    suspend fun deleteByTitle(t: String)
}

@Entity(tableName = "voice_messages_fts")
@Fts4(contentEntity = VoiceMessageEntity::class)
data class VoiceMessageFts(val content: String)

@Entity(tableName = "voice_sessions")
data class VoiceSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long
)

@Entity(tableName = "voice_messages", indices = [Index("sessionId")])
data class VoiceMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val role: String,
    val content: String,
    val timestamp: Long
)

@Dao
interface VoiceDao {
    @Insert suspend fun insertSession(s: VoiceSessionEntity): Long
    @Insert suspend fun insertMessage(m: VoiceMessageEntity): Long
    @Query("SELECT * FROM voice_messages ORDER BY timestamp DESC LIMIT 100")
    suspend fun history(): List<VoiceMessageEntity>
    @Query("SELECT * FROM voice_messages ORDER BY timestamp DESC LIMIT 200")
    fun historyFlow(): kotlinx.coroutines.flow.Flow<List<VoiceMessageEntity>>
    @Query("SELECT * FROM voice_sessions ORDER BY startedAt DESC LIMIT 50")
    fun sessionsFlow(): kotlinx.coroutines.flow.Flow<List<VoiceSessionEntity>>
    @Query("SELECT content FROM voice_messages WHERE content LIKE '%' || :q || '%' ORDER BY timestamp DESC LIMIT :n")
    suspend fun search(q: String, n: Int): List<String>
    @Query("DELETE FROM voice_messages WHERE sessionId = :sid") suspend fun deleteSessionMessages(sid: Long)
    @Query("DELETE FROM voice_sessions WHERE id = :sid") suspend fun deleteSession(sid: Long)
}

@Entity(tableName = "headline_skills")
data class HeadlineSkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val enabled: Boolean = true,
    val frequency: String = "daily",
    val scheduledMinuteOfDay: Int = 480,
    val categories: String = "general",
    val customQuery: String = "",
    val lastRunAt: Long = 0,
    val nextRunAt: Long = 0
)

@Dao
interface HeadlineSkillDao {
    @Insert suspend fun insert(s: HeadlineSkillEntity): Long
    @Query("SELECT * FROM headline_skills ORDER BY scheduledMinuteOfDay")
    suspend fun allOnce(): List<HeadlineSkillEntity>
    @Query("UPDATE headline_skills SET lastRunAt = :t WHERE id = :id")
    suspend fun markRun(id: Long, t: Long)
    @Query("SELECT COUNT(*) FROM headline_skills")
    suspend fun count(): Int
}

@Entity(tableName = "working_memory")
data class WorkingMemoryEntity(
    @PrimaryKey val id: Int = 1,
    val content: String = "",
    val updatedAt: Long = 0
)

@Entity(tableName = "episodic_memory")
data class EpisodicMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episode: String,
    val timestamp: Long
)

@Dao
interface MemoryLayersDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun setWorking(w: WorkingMemoryEntity)
    @Query("SELECT * FROM working_memory WHERE id = 1")
    suspend fun working(): WorkingMemoryEntity?
    @Insert suspend fun insertEpisode(e: EpisodicMemoryEntity): Long
    @Query("SELECT * FROM episodic_memory ORDER BY timestamp DESC LIMIT 20")
    suspend fun episodes(): List<EpisodicMemoryEntity>
}

@Database(
    entities = [
        ConversationEntity::class, MessageEntity::class, MemoryEntity::class, TaskEntity::class, NoteEntity::class,
        SummaryEntity::class, ContactAliasEntity::class, RoutineEntity::class, MessageFts::class, MemoryFts::class, LedgerEntity::class, HeadlineEntity::class, VoiceSessionEntity::class, VoiceMessageEntity::class, VoiceMessageFts::class, HeadlineSkillEntity::class, WorkingMemoryEntity::class, EpisodicMemoryEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class AppDb : RoomDatabase() {
    abstract fun chat(): ChatDao
    abstract fun memories(): MemoryDao
    abstract fun tasks(): TaskDao
    abstract fun notes(): NoteDao
    abstract fun aliases(): AliasDao
    abstract fun routines(): RoutineDao
    abstract fun ledger(): LedgerDao
    abstract fun headlines(): HeadlineDao
    abstract fun voice(): VoiceDao
    abstract fun headlineSkills(): HeadlineSkillDao
    abstract fun memoryLayers(): MemoryLayersDao
}

val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN imagePath TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "title TEXT NOT NULL, body TEXT NOT NULL, updatedAt INTEGER NOT NULL)"
        )
    }
}

/** FTS4 টেবিল + Room-এর নিজস্ব content-sync trigger (Room যেমন বানায় ঠিক তেমন)। */
private fun androidx.sqlite.db.SupportSQLiteDatabase.createFts(table: String, content: String) {
    val fts = "${table}_fts"
    execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `$fts` USING FTS4(`content` TEXT NOT NULL, content=`$table`)")
    execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_${fts}_BEFORE_UPDATE BEFORE UPDATE ON `$table` BEGIN DELETE FROM `$fts` WHERE `docid`=OLD.`rowid`; END")
    execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_${fts}_BEFORE_DELETE BEFORE DELETE ON `$table` BEGIN DELETE FROM `$fts` WHERE `docid`=OLD.`rowid`; END")
    execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_${fts}_AFTER_UPDATE AFTER UPDATE ON `$table` BEGIN INSERT INTO `$fts`(`docid`, `$content`) VALUES (NEW.`rowid`, NEW.`$content`); END")
    execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_${fts}_AFTER_INSERT AFTER INSERT ON `$table` BEGIN INSERT INTO `$fts`(`docid`, `$content`) VALUES (NEW.`rowid`, NEW.`$content`); END")
    execSQL("INSERT INTO `$fts`(`$fts`) VALUES('rebuild')") // পুরোনো ডাটাও খোঁজার আওতায়
}

val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `summaries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`conversationId` INTEGER NOT NULL, `content` TEXT NOT NULL, `upToMessageId` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `contact_aliases` (`alias` TEXT NOT NULL, `contactName` TEXT NOT NULL, PRIMARY KEY(`alias`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `routines` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
            "`steps` TEXT NOT NULL, `hour` INTEGER NOT NULL, `minute` INTEGER NOT NULL, `days` INTEGER NOT NULL, " +
            "`enabled` INTEGER NOT NULL, `lastRunAt` INTEGER NOT NULL)")
        db.createFts("messages", "content")
        db.createFts("memories", "content")
    }
}

val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `ledger_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`title` TEXT NOT NULL, `amount` REAL NOT NULL, `at` INTEGER NOT NULL)")
    }
}

val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE memories ADD COLUMN priority INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE memories ADD COLUMN source TEXT NOT NULL DEFAULT 'explicit'")
        db.execSQL("ALTER TABLE memories ADD COLUMN category TEXT NOT NULL DEFAULT 'fact'")
        db.execSQL("CREATE TABLE IF NOT EXISTS `headlines` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`title` TEXT NOT NULL, `link` TEXT NOT NULL, `source` TEXT NOT NULL, `category` TEXT NOT NULL, " +
            "`fetchedAt` INTEGER NOT NULL, `saved` INTEGER NOT NULL, `read` INTEGER NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_headlines_link` ON `headlines` (`link`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `voice_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startedAt` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `voice_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`sessionId` INTEGER NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `timestamp` INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_voice_messages_sessionId` ON `voice_messages` (`sessionId`)")
    }
}

val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN thinkContent TEXT")
        db.execSQL("ALTER TABLE memories ADD COLUMN `key` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE ledger_entries ADD COLUMN clientOrVendor TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE ledger_entries ADD COLUMN type TEXT NOT NULL DEFAULT 'expense'")
        db.execSQL("ALTER TABLE ledger_entries ADD COLUMN currency TEXT NOT NULL DEFAULT 'BDT'")
        db.execSQL("ALTER TABLE ledger_entries ADD COLUMN note TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE ledger_entries ADD COLUMN dueAt INTEGER")
        db.execSQL("ALTER TABLE ledger_entries ADD COLUMN settled INTEGER NOT NULL DEFAULT 1")
        db.execSQL("CREATE TABLE IF NOT EXISTS `headline_skills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`name` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `frequency` TEXT NOT NULL, " +
            "`scheduledMinuteOfDay` INTEGER NOT NULL, `categories` TEXT NOT NULL, `customQuery` TEXT NOT NULL, " +
            "`lastRunAt` INTEGER NOT NULL, `nextRunAt` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `working_memory` (`id` INTEGER NOT NULL, `content` TEXT NOT NULL, " +
            "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `episodic_memory` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`episode` TEXT NOT NULL, `timestamp` INTEGER NOT NULL)")
    }
}

val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE headlines ADD COLUMN imageUrl TEXT NOT NULL DEFAULT ''")
        db.createFts("voice_messages", "content")
    }
}
