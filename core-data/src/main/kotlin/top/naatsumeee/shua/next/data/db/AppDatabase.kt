package top.naatsumeee.shua.next.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
    @TypeConverter
    fun fromQuestionType(value: QuestionType): String = value.name

    @TypeConverter
    fun toQuestionType(value: String): QuestionType = QuestionType.valueOf(value)

    @TypeConverter
    fun fromStudyMode(value: StudyMode): String = value.name

    @TypeConverter
    fun toStudyMode(value: String): StudyMode = StudyMode.valueOf(value)
}

const val APP_DATABASE_VERSION = 1

@Database(
    entities = [
        QuestionBank::class,
        Question::class,
        StudyProgress::class,
        AttemptRecord::class,
        WrongRecord::class,
        FavoriteRecord::class,
        KillRecord::class,
        LlmProvider::class,
        ImportJob::class,
        GenerateJob::class,
        BalanceSnapshot::class,
        AiUsageRecord::class,
        StudyDailyDuration::class,
        KnowledgeBase::class,
        KnowledgeNode::class,
        KnowledgeLink::class,
        KnowledgeStylePreset::class,
        AiPracticeSession::class,
        AiPracticeQuestion::class,
        AssetEntity::class,
        EntityAttachmentEntity::class,
        MemoryStateEntity::class,
        InstalledPluginEntity::class,
        PluginKvEntity::class,
        AutomationRuleEntity::class,
        SyncCursorEntity::class
    ],
    version = APP_DATABASE_VERSION,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bankDao(): BankDao
    abstract fun questionDao(): QuestionDao
    abstract fun progressDao(): ProgressDao
    abstract fun recordDao(): RecordDao
    abstract fun providerDao(): ProviderDao
    abstract fun importJobDao(): ImportJobDao
    abstract fun generateJobDao(): GenerateJobDao
    abstract fun balanceSnapshotDao(): BalanceSnapshotDao
    abstract fun aiUsageDao(): AiUsageDao
    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun aiPracticeDao(): AiPracticeDao
    abstract fun assetDao(): AssetDao
    abstract fun pluginDao(): PluginDao
    abstract fun memoryStateDao(): MemoryStateDao
    abstract fun automationDao(): AutomationDao
    abstract fun syncCursorDao(): SyncCursorDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "shua_next.db"
                ).build().also { INSTANCE = it }
            }
    }
}
