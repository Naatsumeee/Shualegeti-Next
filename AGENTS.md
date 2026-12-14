# AGENTS.md — Shualegeti-Next 公共项目记忆

> 本文件供人类开发者与 AI Agent 快速同步项目架构、契约边界、已踩过的坑与构建规范。

## 项目定位与多仓库拓扑

- **应用名**：刷了个题 Next（`applicationId = top.naatsumeee.shua.next`，`versionName = "0.1.0"`，`versionCode = 1000 + gitCommitCount`）
- **基线来源**：从 `ShuaLeGeTi v1.7.0` 架构重塑而来，将约 93MB 原生 RapidOCR 模型权重、6.9MB PDF 中文字体与连拍扫描模块拆出基础 APK（Release arm64 约 `46,383,989 B / 44.2 MiB`），保留完整刷题 / 测试 / 错题本 / 知识库图谱 / AI 出题 / 6 套主题 / ML Kit 中文离线 OCR，并构建插件化与按需资源包底座。可与正式版 `com.examhelper.shua` 同机共存，无损导入 `.shua`（v1/v2）与 `.qbk`。
- **多仓库拓扑**：
  - **主源码仓库**：`E:\Projects\Shualegeti-Next` → `https://github.com/Naatsumeee/Shualegeti-Next`（`main`）
  - **扩展与发布仓库（索引 + 资源包 + APK）**：GitHub `Naatsumeee/Shualegeti-Next-Release`（`main`） & Gitee `Naatsumeee/Shualegeti-Next-Release`（`master`）
  - **个人官网与文档站**：`E:\Projects\Naatsumeee.top` → `https://github.com/Naatsumeee/Naatsumeee.top`（`main`，Cloudflare Pages 自动部署，独立文档目录 `docs/`、`docs-next/`、`docs-notes/`）
  - **正式版主仓库（基线对照）**：`E:\Projects\1023-exam-helper` → `https://github.com/Naatsumeee/ShuaLeGeTi`（`v1.7.0`）
  - **抖音宣发图文工程**：`E:\Projects\Others\shualegeti-next-douyin\`（6 张 `1600×1200` 4:3 PNG 位于 `output/`）

## 9 + 1 模块架构

9 个业务/核心模块 + 1 个原生 OCR JNI 桥接模块（不含权重，权重走 `.pack.zip`）：

1. `:core-contract`（纯 Kotlin JVM）：跨模块契约、JSON-RPC 2.0 模型、`SyncMeta`/`UuidV7`、`ShuaUri`、`PluginManifest`、`AssetPackManifest`、`UiSlots`、`DomainEvent`、`AiGateway`、4 阶段管线接口、`ScriptEngine` 接口（仅接口，不内置 JS 运行时）。
2. `:core-llm`：OpenAI 兼容 `LlmClient`（支持 SSE 流式与前缀缓存优化）、`BalanceClient`、`DefaultAiGateway`（插件通过 `callerId = "plugin:<id>"` 走宿主配额与账本，绝不暴露明文 API Key）。
3. `:core-data`：Room v1（干净起点，无历史迁移；核心表嵌入 `SyncMeta`：`uuid` + `createdAt` + `updatedAt` + `deletedAt` + `syncRev` + `deviceId`），统一 `assets`（内容寻址 SHA-256 去重）+ `entity_attachments` 媒体表，新增 `installed_plugins`、`plugin_kv`、`memory_states`、`automation_rules`、`sync_cursors`；支持无损导入 v1.7.0 `.shua` 与 `.qbk`。
4. `:core-ui`：6 套日/夜双色主题（`UiStyle`）+ `exportThemeTokens()`、中文排印保护、自研 `Latex`/`Markdown` 渲染、`QuestionImagesRow`、`UiSlotBar`、`LiquidDock`。
5. `:pack-ocr`：ML Kit 中文 OCR + 双栏阅读顺序重排 + 4 阶段解析/出题管线 + PDF 错题导出引擎 + `DefaultAssetPackManager`（支持首选镜像源切换、故障回退与 `.disabled` 启停）。
6. `:plugin-runtime`：`WebViewAssetLoader` + 域名白名单 + 6 主题 CSS 变量注入 + `HostBridgeDispatcher`（JSON-RPC 2.0 七大命名空间）+ `Ed25519Verifier` + `PluginTrustEvaluator` + `AutomationWorker`（WorkManager 周期触发）。
7. `:feature-study`：题库、做题（跟手切题动画）、测试、错题本、PDF 导出（缺字体包引导一键下载）、拍照连拍与 OpenCV 透视纠偏（依赖 `:ocrlibrary` 并受 `scan.camera.import` 扩展包门控）、编辑、搜索、统计、设置。
8. `:feature-knowledge`：知识库大纲/神经图谱、AI 定制出题与薄弱点报告。
9. `:app`：`ShuaNextApp`（实现 `NextAppContainer`，持有应用级 `ExtensionCenterController`）、`MainActivity`（edge-to-edge + `shua://` 深链）、`AppRoot`、`ExtensionCenterScreen`。
10. `:ocrlibrary`（`rapidocr-src/OcrLibrary`）：NDK r27 + `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`（16KB 页对齐硬要求）+ onnxruntime 1.20 + opencv-mobile 3.4.15 JNI 桥接。

## 已上线官方 L1 资源包（`.pack.zip`）

| 扩展 ID | 版本 | 大小 | 声明能力 (`provides`) |
|---|---|---|---|
| `top.naatsumeee.pack.pdf-fonts-cn` | `v1.0.0` | `4.0 MB` | `pdf.fonts.cn` |
| `top.naatsumeee.pack.rapidocr-ppv5` | `v1.0.0` | `22.5 MB` | `ocr.rapidocr.ppv5`、`layout.doclayout` |
| `top.naatsumeee.pack.camera-scan` | `v1.0.0` | `1.1 KB` | `scan.camera.import`、`scan.opencv.enhance` |

## 扩展中心、设置与 UI 关键决策

- **应用级下载控制器**：`ExtensionCenterController` 挂载于 `ShuaNextApp`，下载任务在应用级作用域运行，切换页面/Tab 不会重置下载进度；顶部状态提示在任务结束后 3 秒自动关闭，卡片内同步显示进度条。
- **双源容灾与默认优先源**：设置页顶部常驻 **「扩展与插件」** 分组，支持开关首页底部「扩展」Tab、允许第三方 TOFU 扩展、切换首选更新与下载源（**Gitee / GitHub**），单源不可用时自动故障切换。
- **扩展管理交互**：
  - 在线目录卡片固定一行展示「版本、等级、大小、资源包/插件」，已安装条目显示「已安装」标识且不受禁用置灰影响；
  - 启用/禁用 Switch、重装与删除集中于「已安装资源包/插件」区，禁用后卡片平滑置灰，详情保存并展示包名与简介。
- **图标与关于页**：采用 **B2 Neon Rim Indigo** 自适应图标（安全区缩放 + `Segoe UI Black` `NEXT` 标签）；关于页使用真实 App 图标并保留「从 `v1.7.0` 构建到刷了个题 Next」的三段式更新说明。

## 密钥、签名与已踩过的坑

- **APK 签名**：复用 `ShuaLeGeTi` release keystore（通过本地 gitignored `keystore.properties` 配置）。
- **插件 / 资源包 Ed25519 公钥**：`I60YJqwaSo8B+mZEFNtioo1FovNdPJdE506sH3pU5yY=`（硬编码在 `Ed25519Verifier.kt` 与 `DefaultAssetPackManager.kt`）。
- **Ed25519 私钥**：存放在本地 `.keys/plugin-ed25519.key`（已 `.gitignore`，严禁入库或泄露）。
- **保留命名空间**：`top.naatsumeee.*` 仅允许 L1 官方签名包使用。
- **已解决的坑**：
  - Compose `LazyColumn` 同 ID 扩展项不能复用裸 key，需加区块前缀防重复 key 崩溃；
  - Kotlin 字符串模板在中文字符前插值需使用 `${var}` 花括号定界，避免编译期把中文拼入标识符；
  - Gitee Raw 请求与大文件下载需走流式校验与镜像回退，禁止阻塞主线程或未捕获异常；
  - `:feature-study` 使用 `ScanQuadEditorDialog` / OpenCV 纠偏需显式依赖 `:ocrlibrary`；
  - NDK 构建会改动 `rapidocr-src/OcrLibrary/.cxx/*configure_fingerprint.bin`，提交代码时不要误暂存 `.cxx` 产物。

## 构建与测试

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot"
.\gradlew.bat :core-contract:test :plugin-runtime:testDebugUnitTest :pack-ocr:testDebugUnitTest --no-daemon
.\gradlew.bat :app:assembleDebug :app:assembleRelease --no-daemon
```

打包并签名扩展包：

```powershell
.\scripts\sign-plugin.ps1 -SourceDir .\my-pack -OutFile .\my-pack-1.0.0.pack.zip -KeyPath .\.keys\plugin-ed25519.key
```
