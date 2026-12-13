package top.naatsumeee.shua.next.ui

import android.net.Uri
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.naatsumeee.shua.next.ShuaNextApp
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.StudyMode
import top.naatsumeee.shua.next.data.model.PdfExportSource
import top.naatsumeee.shua.next.data.settings.AppSettings
import top.naatsumeee.shua.next.plugin.PluginWebViewScreen
import top.naatsumeee.shua.next.ui.bank.AiBankFolderScreen
import top.naatsumeee.shua.next.ui.bank.BankDetailScreen
import top.naatsumeee.shua.next.ui.bank.BankListScreen
import top.naatsumeee.shua.next.ui.bank.ImportTextScreen
import top.naatsumeee.shua.next.ui.editor.EditorScreen
import top.naatsumeee.shua.next.ui.exam.ExamReportScreen
import top.naatsumeee.shua.next.ui.exam.ExamScreen
import top.naatsumeee.shua.next.ui.extension.ExtensionCenterScreen
import top.naatsumeee.shua.next.ui.generate.GenerateScreen
import top.naatsumeee.shua.next.ui.import_.ImportScreen
import top.naatsumeee.shua.next.ui.knowledge.KnowledgeDetailScreen
import top.naatsumeee.shua.next.ui.knowledge.KnowledgeListScreen
import top.naatsumeee.shua.next.ui.maintenance.MaintenanceSetupScreen
import top.naatsumeee.shua.next.ui.practice.AiPracticeReportScreen
import top.naatsumeee.shua.next.ui.practice.AiPracticeSessionScreen
import top.naatsumeee.shua.next.ui.practice.AiPracticeSetupScreen
import top.naatsumeee.shua.next.ui.question.SingleQuestionScreen
import top.naatsumeee.shua.next.ui.search.SearchScreen
import top.naatsumeee.shua.next.ui.settings.SettingsScreen
import top.naatsumeee.shua.next.ui.stats.StatsScreen
import top.naatsumeee.shua.next.ui.study.StudyScreen
import top.naatsumeee.shua.next.ui.study.StudySetupScreen
import top.naatsumeee.shua.next.ui.theme.DockTab
import top.naatsumeee.shua.next.ui.theme.LiquidDock
import top.naatsumeee.shua.next.ui.theme.shuaColors
import top.naatsumeee.shua.next.ui.wrongbook.WrongBookPdfExportScreen
import top.naatsumeee.shua.next.ui.wrongbook.WrongBookScreen

object Routes {
    const val BANKS = "banks"
    const val WRONGBOOK = "wrongbook"
    const val STATS = "stats"
    const val EXTENSIONS = "extensions"
    const val SETTINGS = "settings"
    const val IMPORT_TEXT = "import_text"
    const val IMPORT_FILE = "import_file?jobId={jobId}&targetBankId={targetBankId}"
    const val GENERATE = "generate/{bankId}"
    const val SEARCH = "search"
    const val BANK_DETAIL = "bank/{bankId}?allGroup={allGroup}"
    const val STUDY_SETUP = "study_setup/{bankId}/{mode}?allGroup={allGroup}"
    const val STUDY = "study/{bankId}/{mode}?filter={filter}"
    const val EXAM = "exam/{bankId}?filter={filter}&count={count}"
    const val EXAM_REPORT = "exam_report/{runId}"
    const val SINGLE_QUESTION = "single_question/{questionId}?runId={runId}"
    const val EDITOR = "editor/{bankId}?queueIds={queueIds}&queueIndex={queueIndex}"
    const val MAINTENANCE = "maintenance/{kind}?ids={ids}"
    const val PDF_EXPORT = "pdf_export/{source}"
    const val KNOWLEDGE_TAB = "knowledge_tab"
    const val KNOWLEDGE_LIST = "knowledge_list?bankId={bankId}"
    const val KNOWLEDGE_DETAIL = "knowledge/{kbId}?graph={graph}&highlight={highlight}"
    const val AI_PRACTICE_SETUP = "ai_practice_setup?kbId={kbId}&nodeIds={nodeIds}"
    const val AI_PRACTICE_SESSION = "ai_practice_session/{sessionId}"
    const val AI_PRACTICE_REPORT = "ai_practice_report/{sessionId}"
    const val AI_BANK_FOLDER = "ai_bank_folder?category={category}"
    const val PLUGIN_WEBVIEW = "plugin/{pluginId}?route={route}"

    fun importFile(jobId: String? = null, targetBankId: Long? = null): String {
        val query = buildList {
            jobId?.let { add("jobId=$it") }
            targetBankId?.let { add("targetBankId=$it") }
        }
        return "import_file" + query.takeIf { it.isNotEmpty() }?.joinToString("&", prefix = "?").orEmpty()
    }

    fun bankDetail(bankId: Long, allGroup: Boolean = false) =
        "bank/$bankId" + (if (allGroup) "?allGroup=true" else "")

    fun generate(bankId: Long) = "generate/$bankId"
    fun maintenance(kind: String, ids: List<Long>) = "maintenance/$kind?ids=${ids.joinToString(",")}"
    fun pdfExport(source: PdfExportSource) = "pdf_export/${source.name}"
    fun editor(bankId: Long, queueIds: List<Long> = emptyList(), queueIndex: Int = -1) =
        "editor/$bankId" + (if (queueIds.isEmpty()) "" else "?queueIds=${queueIds.joinToString(",")}&queueIndex=$queueIndex")

    fun studySetup(bankId: Long, mode: StudyMode, allGroup: Boolean = false) =
        "study_setup/$bankId/${mode.name}" + (if (allGroup) "?allGroup=true" else "")

    fun study(bankId: Long, mode: StudyMode, filterJson: String? = null) =
        "study/$bankId/${mode.name}" + (filterJson?.let { "?filter=${Uri.encode(it)}" } ?: "")

    fun exam(bankId: Long, filterJson: String? = null, count: Int) =
        "exam/$bankId?count=$count" + (filterJson?.let { "&filter=${Uri.encode(it)}" } ?: "")

    fun singleQuestion(questionId: Long, runId: String? = null) =
        "single_question/$questionId" + (runId?.let { "?runId=${Uri.encode(it)}" } ?: "")

    fun knowledgeList(bankId: Long? = null) =
        "knowledge_list" + (bankId?.let { "?bankId=$it" } ?: "")

    fun knowledgeDetail(kbId: Long, graph: Boolean = false, highlightIds: List<Long> = emptyList()): String {
        val parts = buildList {
            if (graph) add("graph=true")
            if (highlightIds.isNotEmpty()) add("highlight=${highlightIds.joinToString(",")}")
        }
        return "knowledge/$kbId" + parts.takeIf { it.isNotEmpty() }?.joinToString("&", prefix = "?").orEmpty()
    }

    fun aiPracticeSetup(kbId: Long? = null, nodeIds: List<Long> = emptyList()): String {
        val parts = buildList {
            kbId?.let { add("kbId=$it") }
            if (nodeIds.isNotEmpty()) add("nodeIds=${nodeIds.joinToString(",")}")
        }
        return "ai_practice_setup" + parts.takeIf { it.isNotEmpty() }?.joinToString("&", prefix = "?").orEmpty()
    }

    fun aiPracticeSession(sessionId: String) = "ai_practice_session/$sessionId"
    fun aiPracticeReport(sessionId: String) = "ai_practice_report/$sessionId"
    fun aiBankFolder(category: String? = null) =
        "ai_bank_folder" + (category?.let { "?category=${Uri.encode(it)}" } ?: "")

    fun plugin(pluginId: String, route: String = "/") =
        "plugin/$pluginId?route=${Uri.encode(route)}"
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private fun buildHomeTabs(showKnowledge: Boolean, showExtensions: Boolean): List<Tab> = buildList {
    add(Tab(Routes.BANKS, "题库", Icons.Filled.Folder))
    if (showKnowledge) add(Tab(Routes.KNOWLEDGE_TAB, "知识库", Icons.Filled.Hub))
    add(Tab(Routes.WRONGBOOK, "错题本", Icons.Filled.Warning))
    add(Tab(Routes.STATS, "统计", Icons.Filled.BarChart))
    if (showExtensions) add(Tab(Routes.EXTENSIONS, "扩展", Icons.Filled.Extension))
    add(Tab(Routes.SETTINGS, "设置", Icons.Filled.Settings))
}

@Composable
private fun FloatingDock(tabs: List<DockTab>, currentRoute: String?, onSelect: (String) -> Unit) {
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LiquidDock(
        tabs = tabs,
        currentRoute = currentRoute,
        bottomInset = navInset,
        onSelect = onSelect
    )
}

@Composable
fun AppRoot(
    pendingDeepLink: ShuaUri? = null,
    onConsumeDeepLink: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as ShuaNextApp
    val scope = rememberCoroutineScope()
    val settings by remember { NextHost.container.settings.settings }
        .collectAsState(initial = AppSettings())
    val activeTabs = remember(settings.showKnowledgeTab, settings.showExtensionsTab) {
        buildHomeTabs(settings.showKnowledgeTab, settings.showExtensionsTab)
    }
    val activeDockTabs = remember(activeTabs) { activeTabs.map { DockTab(it.route, it.label, it.icon) } }
    val activeRoutes = remember(activeTabs) { activeTabs.map { it.route } }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in activeRoutes
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    fun openPlugin(pluginId: String, route: String) {
        navController.navigate(Routes.plugin(pluginId, route))
    }

    fun handleShuaUri(uri: ShuaUri) {
        scope.launch {
            when (uri.kind) {
                "bank" -> {
                    val bank = withContext(Dispatchers.IO) { NextHost.container.database.bankDao().getByUuid(uri.id) }
                    if (bank != null) navController.navigate(Routes.bankDetail(bank.id))
                }
                "question" -> {
                    val q = withContext(Dispatchers.IO) { NextHost.container.database.questionDao().getByUuid(uri.id) }
                    if (q != null) navController.navigate(Routes.singleQuestion(q.id))
                }
                "knowledge_node" -> {
                    val node = withContext(Dispatchers.IO) { NextHost.container.database.knowledgeDao().getNodeByUuid(uri.id) }
                    if (node != null) navController.navigate(Routes.knowledgeDetail(node.kbId, highlightIds = listOf(node.id)))
                }
                "knowledge_base" -> {
                    val kb = withContext(Dispatchers.IO) { NextHost.container.database.knowledgeDao().getBaseByUuid(uri.id) }
                    if (kb != null) navController.navigate(Routes.knowledgeDetail(kb.id))
                }
                "plugin" -> openPlugin(uri.id, uri.subPath ?: "/")
                "extensions" -> navController.navigate(Routes.EXTENSIONS)
                else -> Unit
            }
        }
    }

    DisposableEffect(app) {
        app.deepLinkHandler = ::handleShuaUri
        onDispose { app.deepLinkHandler = null }
    }

    LaunchedEffect(pendingDeepLink) {
        val uri = pendingDeepLink ?: return@LaunchedEffect
        handleShuaUri(uri)
        onConsumeDeepLink()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (shuaColors.topGlowAlpha > 0f) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = shuaColors.topGlowAlpha),
                                Color.Transparent
                            )
                        )
                    )
            )
        }

        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (showBottomBar) {
                    FloatingDock(
                        tabs = activeDockTabs,
                        currentRoute = currentRoute,
                        onSelect = { route ->
                            val popped = navController.popBackStack(route, inclusive = false)
                            if (!popped) {
                                navController.navigate(route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }
                    )
                }
            }
        ) { _ ->
            NavHost(
                navController = navController,
                startDestination = Routes.BANKS,
                enterTransition = {
                    if (!isTabToTab(initialState.destination.route, targetState.destination.route, activeRoutes)) {
                        slideInHorizontally(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            initialOffsetX = { full -> full / 7 }
                        ) + fadeIn(tween(110))
                    } else {
                        val from = tabIndex(initialState.destination.route.orEmpty(), activeRoutes)
                        val to = tabIndex(targetState.destination.route.orEmpty(), activeRoutes)
                        val dir = if (to >= from) 1 else -1
                        slideInHorizontally(
                            animationSpec = tween(
                                durationMillis = 155,
                                easing = androidx.compose.animation.core.FastOutSlowInEasing
                            ),
                            initialOffsetX = { full -> dir * full / 12 }
                        ) + fadeIn(tween(110))
                    }
                },
                exitTransition = {
                    if (!isTabToTab(initialState.destination.route, targetState.destination.route, activeRoutes)) {
                        slideOutHorizontally(
                            animationSpec = tween(140, easing = androidx.compose.animation.core.FastOutLinearInEasing),
                            targetOffsetX = { full -> -full / 10 }
                        ) + fadeOut(tween(100))
                    } else {
                        val from = tabIndex(initialState.destination.route.orEmpty(), activeRoutes)
                        val to = tabIndex(targetState.destination.route.orEmpty(), activeRoutes)
                        val dir = if (to >= from) 1 else -1
                        slideOutHorizontally(
                            animationSpec = tween(
                                durationMillis = 140,
                                easing = androidx.compose.animation.core.FastOutLinearInEasing
                            ),
                            targetOffsetX = { full -> -dir * full / 12 }
                        ) + fadeOut(tween(95))
                    }
                },
                popEnterTransition = {
                    if (isTabToTab(initialState.destination.route, targetState.destination.route, activeRoutes)) {
                        val from = tabIndex(initialState.destination.route.orEmpty(), activeRoutes)
                        val to = tabIndex(targetState.destination.route.orEmpty(), activeRoutes)
                        val dir = if (to >= from) 1 else -1
                        slideInHorizontally(
                            animationSpec = tween(
                                durationMillis = 155,
                                easing = androidx.compose.animation.core.FastOutSlowInEasing
                            ),
                            initialOffsetX = { full -> dir * full / 12 }
                        ) + fadeIn(tween(110))
                    } else {
                        slideInHorizontally(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            initialOffsetX = { full -> -full / 7 }
                        ) + fadeIn(tween(100))
                    }
                },
                popExitTransition = {
                    if (isTabToTab(initialState.destination.route, targetState.destination.route, activeRoutes)) {
                        val from = tabIndex(initialState.destination.route.orEmpty(), activeRoutes)
                        val to = tabIndex(targetState.destination.route.orEmpty(), activeRoutes)
                        val dir = if (to >= from) 1 else -1
                        slideOutHorizontally(
                            animationSpec = tween(
                                durationMillis = 140,
                                easing = androidx.compose.animation.core.FastOutLinearInEasing
                            ),
                            targetOffsetX = { full -> -dir * full / 12 }
                        ) + fadeOut(tween(95))
                    } else {
                        slideOutHorizontally(
                            animationSpec = tween(140, easing = androidx.compose.animation.core.FastOutLinearInEasing),
                            targetOffsetX = { full -> full / 10 }
                        ) + fadeOut(tween(100))
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {
                composable(Routes.BANKS) {
                    BankListScreen(
                        contentPadding = PaddingValues(top = topInset, bottom = 8.dp),
                        onOpenBank = { navController.navigate(Routes.bankDetail(it)) },
                        onImportText = { navController.navigate(Routes.IMPORT_TEXT) },
                        onImportFile = { jobId -> navController.navigate(Routes.importFile(jobId)) },
                        onContinueAdd = { bankId -> navController.navigate(Routes.importFile(targetBankId = bankId)) },
                        onSearch = { navController.navigate(Routes.SEARCH) },
                        onOpenKnowledge = { navController.navigate(Routes.knowledgeList()) },
                        onOpenAiFolder = { navController.navigate(Routes.aiBankFolder()) }
                    )
                }
                composable(Routes.AI_BANK_FOLDER) { entry ->
                    val category = entry.arguments?.getString("category")?.takeIf { it.isNotBlank() }
                    AiBankFolderScreen(
                        category = category,
                        onBack = { navController.popBackStack() },
                        onOpenCategory = { cat -> navController.navigate(Routes.aiBankFolder(cat)) },
                        onOpenBank = { bankId -> navController.navigate(Routes.bankDetail(bankId)) },
                        onOpenSession = { sid -> navController.navigate(Routes.aiPracticeSession(sid)) },
                        onStartAiPractice = { kbId -> navController.navigate(Routes.aiPracticeSetup(kbId)) }
                    )
                }
                composable(Routes.KNOWLEDGE_TAB) {
                    KnowledgeListScreen(
                        contentPadding = PaddingValues(top = topInset),
                        onBack = null,
                        onOpenKb = { kbId -> navController.navigate(Routes.knowledgeDetail(kbId)) },
                        onOpenPracticeSetup = { kbId -> navController.navigate(Routes.aiPracticeSetup(kbId)) }
                    )
                }
                composable(Routes.WRONGBOOK) {
                    WrongBookScreen(
                        contentPadding = PaddingValues(top = topInset),
                        onOpenBank = { navController.navigate(Routes.bankDetail(it)) },
                        onStartStudy = { bankId, mode, filterJson ->
                            navController.navigate(Routes.study(bankId, mode, filterJson))
                        },
                        onOpenQuestion = { qid -> navController.navigate(Routes.singleQuestion(qid, null)) },
                        onExportPdf = { source -> navController.navigate(Routes.pdfExport(source)) }
                    )
                }
                composable(Routes.STATS) {
                    StatsScreen(
                        contentPadding = PaddingValues(top = topInset),
                        onStartStudy = { bankId, mode, filterJson ->
                            navController.navigate(Routes.study(bankId, mode, filterJson))
                        },
                        onOpenQuestion = { qid -> navController.navigate(Routes.singleQuestion(qid, null)) },
                        onOpenPlugin = ::openPlugin
                    )
                }
                composable(Routes.EXTENSIONS) {
                    ExtensionCenterScreen(
                        contentPadding = PaddingValues(top = topInset),
                        onBack = if (settings.showExtensionsTab) null else { { navController.popBackStack() } },
                        onOpenPlugin = ::openPlugin
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        contentPadding = PaddingValues(top = topInset),
                        onOpenExtensions = {
                            navController.navigate(Routes.EXTENSIONS) {
                                launchSingleTop = true
                            }
                        }
                    )
                }
                composable(Routes.SEARCH) {
                    SearchScreen(onBack = { navController.popBackStack() })
                }
                composable(Routes.IMPORT_TEXT) {
                    ImportTextScreen(onDone = { navController.popBackStack() })
                }
                composable(Routes.IMPORT_FILE) { entry ->
                    val jobId = entry.arguments?.getString("jobId")
                    val targetBankId = entry.arguments?.getString("targetBankId")?.toLongOrNull()
                    ImportScreen(
                        jobId = jobId,
                        targetBankId = targetBankId,
                        onDone = { navController.popBackStack() },
                        onOpenPlugin = ::openPlugin
                    )
                }
                composable(Routes.GENERATE) { entry ->
                    val bankId = entry.arguments?.getString("bankId")?.toLongOrNull() ?: return@composable
                    GenerateScreen(bankId = bankId, onBack = { navController.popBackStack() })
                }
                composable(Routes.BANK_DETAIL) { entry ->
                    val bankId = entry.arguments?.getString("bankId")?.toLongOrNull() ?: return@composable
                    BankDetailScreen(
                        bankId = bankId,
                        allGroup = entry.arguments?.getString("allGroup") == "true",
                        onBack = { navController.popBackStack() },
                        onStartStudy = { mode, allGroupMode ->
                            navController.navigate(Routes.studySetup(bankId, mode, allGroupMode))
                        },
                        onGenerate = { ids ->
                            if (ids.size == 1) navController.navigate(Routes.generate(ids.first()))
                            else navController.navigate(Routes.maintenance("generate", ids))
                        },
                        onEdit = { ids ->
                            if (ids.size == 1) navController.navigate(Routes.editor(ids.first()))
                            else navController.navigate(Routes.maintenance("edit", ids))
                        },
                        onOpenKnowledge = { bId -> navController.navigate(Routes.knowledgeList(bId)) },
                        onOpenAiReport = { bId -> navController.navigate(Routes.aiPracticeReport("bank_$bId")) },
                        onOpenGroupChild = { childId -> navController.navigate(Routes.bankDetail(childId)) },
                        onOpenGroupAll = { navController.navigate(Routes.bankDetail(bankId, true)) }
                    )
                }
                composable(Routes.STUDY_SETUP) { entry ->
                    val bankId = entry.arguments?.getString("bankId")?.toLongOrNull() ?: return@composable
                    val mode = runCatching {
                        StudyMode.valueOf(entry.arguments?.getString("mode").orEmpty())
                    }.getOrDefault(StudyMode.SEQUENTIAL)
                    val allGroup = entry.arguments?.getString("allGroup") == "true"
                    val goStudy: (String?, Int) -> Unit = { filterJson, examCount ->
                        val route = if (mode == StudyMode.EXAM) {
                            Routes.exam(bankId, filterJson, examCount)
                        } else {
                            Routes.study(bankId, mode, filterJson)
                        }
                        navController.navigate(route)
                    }
                    StudySetupScreen(
                        bankId = bankId,
                        modeName = mode.name,
                        allGroup = allGroup,
                        onStart = goStudy,
                        onBack = { navController.popBackStack() },
                        onResumeMode = { resumeMode, filterJson ->
                            val route = if (resumeMode == StudyMode.EXAM) {
                                Routes.exam(bankId, filterJson, 0)
                            } else {
                                Routes.study(bankId, resumeMode, filterJson)
                            }
                            navController.navigate(route)
                        }
                    )
                }
                composable(Routes.MAINTENANCE) { entry ->
                    val kind = entry.arguments?.getString("kind") ?: "generate"
                    val ids = entry.arguments?.getString("ids").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
                    MaintenanceSetupScreen(
                        kind = kind,
                        bankIds = ids,
                        onBack = { navController.popBackStack() },
                        onStartOne = { id ->
                            if (kind == "generate") {
                                navController.navigate(Routes.generate(id))
                            } else {
                                navController.navigate(Routes.editor(id))
                            }
                        },
                        onStartSequence = { sequence ->
                            if (sequence.isNotEmpty() && kind != "generate") {
                                navController.navigate(Routes.editor(sequence.first(), sequence, 0))
                            }
                        }
                    )
                }
                composable(Routes.PDF_EXPORT) {
                    WrongBookPdfExportScreen(onBack = { navController.popBackStack() })
                }
                composable(Routes.STUDY) { entry ->
                    val bankId = entry.arguments?.getString("bankId")?.toLongOrNull() ?: return@composable
                    val mode = entry.arguments?.getString("mode") ?: "SEQUENTIAL"
                    StudyScreen(
                        bankId = bankId,
                        modeName = mode,
                        onBack = { navController.popBackStack() },
                        onOpenAiReport = { bId -> navController.navigate(Routes.aiPracticeReport("bank_$bId")) },
                        onOpenPlugin = ::openPlugin
                    )
                }
                composable(Routes.EXAM) { entry ->
                    val bankId = entry.arguments?.getString("bankId")?.toLongOrNull() ?: return@composable
                    ExamScreen(
                        bankId = bankId,
                        onSubmitted = { runId ->
                            navController.navigate("exam_report/$runId") {
                                popUpTo(Routes.BANK_DETAIL)
                            }
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Routes.EXAM_REPORT) { entry ->
                    val runId = entry.arguments?.getString("runId") ?: return@composable
                    ExamReportScreen(
                        runId = runId,
                        onBack = { navController.popBackStack() },
                        onOpenQuestion = { qid ->
                            navController.navigate(Routes.singleQuestion(qid, runId))
                        },
                        onOpenAiReport = { bId ->
                            navController.navigate(Routes.aiPracticeReport("bank_$bId"))
                        }
                    )
                }
                composable(Routes.SINGLE_QUESTION) { entry ->
                    val qid = entry.arguments?.getString("questionId")?.toLongOrNull() ?: return@composable
                    val runId = entry.arguments?.getString("runId")?.takeIf { it.isNotBlank() }
                    SingleQuestionScreen(
                        questionId = qid,
                        runId = runId,
                        backLabel = if (runId != null) "返回测试报告" else "返回错题本",
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Routes.EDITOR) { entry ->
                    val bankId = entry.arguments?.getString("bankId")?.toLongOrNull() ?: return@composable
                    val queueIds = entry.arguments?.getString("queueIds").orEmpty()
                        .split(',')
                        .mapNotNull { it.toLongOrNull() }
                    val queueIndex = entry.arguments?.getString("queueIndex")?.toIntOrNull() ?: -1
                    EditorScreen(
                        bankId = bankId,
                        onBack = {
                            val next = queueIndex + 1
                            if (next in queueIds.indices) {
                                navController.navigate(Routes.editor(queueIds[next], queueIds, next)) {
                                    popUpTo(entry.destination.id) { inclusive = true }
                                }
                            } else {
                                navController.popBackStack()
                            }
                        },
                        onOpenPlugin = ::openPlugin
                    )
                }
                composable(Routes.KNOWLEDGE_LIST) { entry ->
                    val bankId = entry.arguments?.getString("bankId")?.toLongOrNull()
                    KnowledgeListScreen(
                        initialBankId = bankId,
                        onBack = { navController.popBackStack() },
                        onOpenKb = { kbId -> navController.navigate(Routes.knowledgeDetail(kbId)) },
                        onOpenPracticeSetup = { kbId -> navController.navigate(Routes.aiPracticeSetup(kbId)) }
                    )
                }
                composable(Routes.KNOWLEDGE_DETAIL) { entry ->
                    val kbId = entry.arguments?.getString("kbId")?.toLongOrNull() ?: return@composable
                    val graph = entry.arguments?.getString("graph") == "true"
                    val highlight = entry.arguments?.getString("highlight").orEmpty()
                        .split(',').mapNotNull { it.toLongOrNull() }.toSet()
                    KnowledgeDetailScreen(
                        kbId = kbId,
                        initialGraphTab = graph,
                        highlightIds = highlight,
                        onBack = { navController.popBackStack() },
                        onPractice = { id, nodeIds ->
                            navController.navigate(Routes.aiPracticeSetup(id, nodeIds))
                        },
                        onOpenPlugin = ::openPlugin
                    )
                }
                composable(Routes.AI_PRACTICE_SETUP) { entry ->
                    val kbId = entry.arguments?.getString("kbId")?.toLongOrNull()
                    val nodeIds = entry.arguments?.getString("nodeIds").orEmpty()
                        .split(',').mapNotNull { it.toLongOrNull() }
                    AiPracticeSetupScreen(
                        initialKbId = kbId,
                        initialNodeIds = nodeIds,
                        onBack = { navController.popBackStack() },
                        onOpenSession = { sid -> navController.navigate(Routes.aiPracticeSession(sid)) },
                        onOpenReport = { sid -> navController.navigate(Routes.aiPracticeReport(sid)) },
                        onOpenBank = { bId -> navController.navigate(Routes.bankDetail(bId)) }
                    )
                }
                composable(Routes.AI_PRACTICE_SESSION) { entry ->
                    val sid = entry.arguments?.getString("sessionId") ?: return@composable
                    AiPracticeSessionScreen(
                        sessionId = sid,
                        onBack = { navController.popBackStack() },
                        onFinished = { finishedId ->
                            navController.navigate(Routes.aiPracticeReport(finishedId)) {
                                popUpTo(entry.destination.id) { inclusive = true }
                            }
                        },
                        onOpenBank = { bId -> navController.navigate(Routes.bankDetail(bId)) }
                    )
                }
                composable(Routes.AI_PRACTICE_REPORT) { entry ->
                    val sid = entry.arguments?.getString("sessionId") ?: return@composable
                    AiPracticeReportScreen(
                        sessionId = sid,
                        onBack = { navController.popBackStack() },
                        onPracticeWeak = { kbId, weakIds ->
                            navController.navigate(Routes.aiPracticeSetup(kbId, weakIds))
                        },
                        onOpenGraph = { kbId, weakIds ->
                            navController.navigate(Routes.knowledgeDetail(kbId, graph = true, highlightIds = weakIds))
                        }
                    )
                }
                composable(Routes.PLUGIN_WEBVIEW) { entry ->
                    val pluginId = entry.arguments?.getString("pluginId") ?: return@composable
                    val route = entry.arguments?.getString("route")?.let { Uri.decode(it) } ?: "/"
                    PluginWebViewScreen(
                        pluginId = pluginId,
                        route = route,
                        dispatcher = app.hostBridgeDispatcher,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}

private fun tabIndex(route: String, activeRoutes: List<String>): Int =
    activeRoutes.indexOf(route).coerceAtLeast(0)

private fun isTabRoute(route: String?, activeRoutes: List<String>): Boolean =
    route != null && route in activeRoutes

private fun isTabToTab(from: String?, to: String?, activeRoutes: List<String>): Boolean =
    isTabRoute(from, activeRoutes) && isTabRoute(to, activeRoutes) && from != to
