package top.naatsumeee.shua.next.ui.settings

/**
 * 版本更新日志（App 内「关于」展示）。
 *
 * 刷了个题 Next 保留自正式版 v1.7.0 演进而来的核心改动，沿用三段式（NEW / IMPROVE / FIX）。
 */
data class ReleaseNote(
    val version: String,
    val date: String,
    /** true = 当前运行版本，界面高亮 */
    val current: Boolean = false,
    val items: List<NoteItem>
)

data class NoteItem(val kind: Kind, val text: String) {
    enum class Kind { NEW, IMPROVE, FIX }
}

val RELEASE_NOTES: List<ReleaseNote> = listOf(
    ReleaseNote(
        version = "0.1.0 (Next)",
        date = "2026-12-13",
        current = true,
        items = listOf(
            NoteItem(
                NoteItem.Kind.NEW,
                "基于 v1.7.0 重构为 9 模块插件化新架构，新增「扩展中心」（支持 L1 官方 / L2 社区 / L3 第三方 Ed25519 验签与 TOFU 信任、在线安装/重装、Switch 启用禁用及本地导入）"
            ),
            NoteItem(
                NoteItem.Kind.NEW,
                "上线首批官方按需扩展包：中文 PDF 字体包、RapidOCR PP-OCRv5 高精度模型包与拍照扫描导入模块（应用内连拍 + OpenCV 边缘检测与透视纠偏），按需解锁重型能力"
            ),
            NoteItem(
                NoteItem.Kind.NEW,
                "设置页顶部常驻「扩展与插件」分组：支持主页底部「扩展」Tab 显隐、第三方扩展开关与更新/扩展下载源（Gitee / GitHub）首选配置，不可用时自动故障切换"
            ),
            NoteItem(
                NoteItem.Kind.NEW,
                "预留 9 处 UI 插槽、WebView 小程序宿主桥、shua:// 深链与后台自动化调度框架，为后续工具集与学科深度扩展打底"
            ),
            NoteItem(
                NoteItem.Kind.IMPROVE,
                "底座剥离重型 OCR 模型与字库后大幅瘦身（Release 包降至约 44 MB），内置轻量 ML Kit 开箱即用；更换「极夜霓虹蓝 NEXT」自适应桌面图标与独立包名（可与正式版共存）"
            ),
            NoteItem(
                NoteItem.Kind.IMPROVE,
                "扩展下载与安装改为应用级常驻任务（切换页面进度不重置），顶部状态提示 3 秒自动收起，目录加载与刷新配备过渡动画，禁用项在已安装列表内平滑置灰"
            ),
            NoteItem(
                NoteItem.Kind.FIX,
                "修复已安装扩展与在线目录 key 冲突闪退、下载进度百分比格式化异常崩溃，以及长扩展名挤压信任标签的问题"
            )
        )
    )
)
