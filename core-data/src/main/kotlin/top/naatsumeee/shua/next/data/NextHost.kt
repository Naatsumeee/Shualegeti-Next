package top.naatsumeee.shua.next.data

import top.naatsumeee.shua.next.contract.AiGateway
import top.naatsumeee.shua.next.contract.AssetPackManager
import top.naatsumeee.shua.next.contract.BackupContributor
import top.naatsumeee.shua.next.contract.DomainEventBus
import top.naatsumeee.shua.next.contract.UiSlotRegistry
import top.naatsumeee.shua.next.data.db.AppDatabase
import top.naatsumeee.shua.next.data.repo.AiPracticeRepository
import top.naatsumeee.shua.next.data.repo.BankRepository
import top.naatsumeee.shua.next.data.repo.KnowledgeRepository
import top.naatsumeee.shua.next.data.repo.LocalDataRepository
import top.naatsumeee.shua.next.data.repo.StudyRepository
import top.naatsumeee.shua.next.data.settings.SettingsStore
import top.naatsumeee.shua.next.data.storage.AssetStore
import top.naatsumeee.shua.next.llm.BalanceClient
import top.naatsumeee.shua.next.llm.LlmClient

/**
 * 宿主容器契约：由 :app 在 Application.onCreate() 初始化并注入，供 :feature-* 与 :pack-ocr 解耦获取核心服务。
 */
interface NextAppContainer {
    val appContext: android.content.Context
    val database: AppDatabase
    val settings: SettingsStore
    val llmClient: LlmClient
    val balanceClient: BalanceClient
    val aiGateway: AiGateway
    val assetStore: AssetStore
    val assetPackManager: AssetPackManager
    val bankRepo: BankRepository
    val studyRepo: StudyRepository
    val localDataRepo: LocalDataRepository
    val knowledgeRepo: KnowledgeRepository
    val aiPracticeRepo: AiPracticeRepository
    val uiSlotRegistry: UiSlotRegistry
    val domainEventBus: DomainEventBus
    val backupContributor: BackupContributor
    val appVersionName: String
    val appVersionCode: Int
}

object NextHost {
    @Volatile
    private var _container: NextAppContainer? = null

    val container: NextAppContainer
        get() = checkNotNull(_container) { "NextHost has not been initialized" }

    val isInitialized: Boolean
        get() = _container != null

    fun init(container: NextAppContainer) {
        _container = container
    }
}
