package top.naatsumeee.shua.next

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import top.naatsumeee.shua.next.contract.AiGateway
import top.naatsumeee.shua.next.contract.AssetPackManager
import top.naatsumeee.shua.next.contract.BackupContributor
import top.naatsumeee.shua.next.contract.DomainEventBus
import top.naatsumeee.shua.next.contract.UiSlotRegistry
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.DataBuildConfig
import top.naatsumeee.shua.next.data.NextAppContainer
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.AppDatabase
import top.naatsumeee.shua.next.data.knowledge.KnowledgeBuildWorker
import top.naatsumeee.shua.next.data.repo.AiPracticeRepository
import top.naatsumeee.shua.next.data.repo.BankRepository
import top.naatsumeee.shua.next.data.repo.KnowledgeRepository
import top.naatsumeee.shua.next.data.repo.LocalDataRepository
import top.naatsumeee.shua.next.data.repo.StudyRepository
import top.naatsumeee.shua.next.data.settings.SettingsStore
import top.naatsumeee.shua.next.data.llm.AiUsageRecorder
import top.naatsumeee.shua.next.data.storage.AssetStore
import top.naatsumeee.shua.next.llm.BalanceClient
import top.naatsumeee.shua.next.llm.DefaultAiGateway
import top.naatsumeee.shua.next.llm.LlmClient
import top.naatsumeee.shua.next.ocr.pack.DefaultAssetPackManager
import top.naatsumeee.shua.next.plugin.AutomationWorker
import top.naatsumeee.shua.next.plugin.DefaultBackupContributor
import top.naatsumeee.shua.next.plugin.DefaultDomainEventBus
import top.naatsumeee.shua.next.plugin.DefaultUiSlotRegistry
import top.naatsumeee.shua.next.plugin.HostBridgeDispatcher
import top.naatsumeee.shua.next.plugin.PluginManager
import top.naatsumeee.shua.next.ui.sound.Haptics

class ShuaNextApp : Application(), NextAppContainer {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var deepLinkHandler: ((ShuaUri) -> Unit)? = null

    override val appContext: Context get() = this
    override val appVersionName: String get() = BuildConfig.VERSION_NAME
    override val appVersionCode: Int get() = BuildConfig.VERSION_CODE

    override val database: AppDatabase by lazy { AppDatabase.get(this) }
    override val settings: SettingsStore by lazy { SettingsStore(this) }
    override val llmClient: LlmClient by lazy {
        val recorder = AiUsageRecorder(database.aiUsageDao())
        LlmClient(usageRecorder = { p, ctx, u -> recorder.record(p, ctx, u) })
    }
    override val balanceClient: BalanceClient by lazy { BalanceClient() }
    override val aiGateway: AiGateway by lazy {
        DefaultAiGateway(llmClient) {
            val dao = database.providerDao()
            (dao.getPrimary()?.takeIf { it.enabled }
                ?: dao.observeEnabled().first().firstOrNull())?.toConfig()
        }
    }
    override val assetStore: AssetStore by lazy { AssetStore(this, database.assetDao()) }
    override val assetPackManager: AssetPackManager by lazy { DefaultAssetPackManager(this) }
    override val bankRepo: BankRepository by lazy { BankRepository(database, assetStore) }
    override val studyRepo: StudyRepository by lazy { StudyRepository(database) }
    override val backupContributor: BackupContributor by lazy {
        DefaultBackupContributor(this, database.pluginDao())
    }
    override val localDataRepo: LocalDataRepository by lazy {
        LocalDataRepository(database, bankRepo, assetStore, backupContributor)
    }
    override val knowledgeRepo: KnowledgeRepository by lazy { KnowledgeRepository(database) }
    override val aiPracticeRepo: AiPracticeRepository by lazy { AiPracticeRepository(database) }
    override val uiSlotRegistry: UiSlotRegistry by lazy { DefaultUiSlotRegistry(database.pluginDao()) }
    override val domainEventBus: DomainEventBus by lazy { DefaultDomainEventBus() }

    val pluginManager: PluginManager by lazy {
        PluginManager(this, database, settings)
    }

    val extensionController: top.naatsumeee.shua.next.ui.extension.ExtensionCenterController by lazy {
        top.naatsumeee.shua.next.ui.extension.ExtensionCenterController(
            context = this,
            pluginManager = pluginManager,
            assetPackManager = assetPackManager,
            settingsStore = settings
        )
    }

    val hostBridgeDispatcher: HostBridgeDispatcher by lazy {
        HostBridgeDispatcher(
            context = this,
            db = database,
            settingsStore = settings,
            assetStore = assetStore,
            assetPackManager = assetPackManager,
            aiGateway = aiGateway,
            scope = appScope,
            onOpenUri = { uri ->
                mainHandler.post { deepLinkHandler?.invoke(uri) }
            },
            onToast = { msg ->
                mainHandler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
            }
        )
    }

    override fun onCreate() {
        super.onCreate()
        DataBuildConfig.versionName = BuildConfig.VERSION_NAME
        DataBuildConfig.versionCode = BuildConfig.VERSION_CODE
        NextHost.init(this)
        Haptics.init(this)
        AutomationWorker.schedulePeriodic(this)
        appScope.launch(Dispatchers.IO) {
            runCatching { KnowledgeBuildWorker.reconcileStaleBuilds(this@ShuaNextApp) }
        }
    }
}
