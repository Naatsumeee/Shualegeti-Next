# AGENTS.md — Shualegeti-Next 公共项目记忆

> 本文件供人类开发者与 AI Agent 快速同步项目架构、契约边界与构建规范。

## 项目定位

- **应用名**：刷了个题 Next（`applicationId = top.naatsumeee.shua.next`）
- **基线来源**：从 `ShuaLeGeTi v1.7.0` 架构重塑而来，精简掉内置 RapidOCR C++/ONNX（~93MB）与 CameraX 扫描模块，保留完整刷题 / 错题 / 知识库 / AI 出题 / 6 套主题 / ML Kit 中文 OCR，并构建插件化与按需资源包底座。
- **双仓库**：
  - 主仓库（源码）：`https://github.com/Naatsumeee/Shualegeti-Next`（`main`）
  - 扩展与发布仓库（索引 + 资源包 + APK）：GitHub `Naatsumeee/Shualegeti-Next-Release`（`main`） & Gitee `Naatsumeee/Shualegeti-Next-Release`（`master`）

## 9 模块架构

1. `:core-contract`（纯 Kotlin JVM）：所有跨模块契约、JSON-RPC 2.0 模型、`SyncMeta`/`UuidV7`、`ShuaUri`、`PluginManifest`、`AssetPackManifest`、`UiSlots`、`DomainEvent`、`AiGateway`、4 阶段管线接口、`ScriptEngine` 接口（仅接口，不内置 JS 运行时）。
2. `:core-llm`：OpenAI 兼容 `LlmClient`（支持 SSE 流式与前缀缓存优化）、`BalanceClient`、`DefaultAiGateway`（插件通过 `callerId = "plugin:<id>"` 走宿主配额与账本，绝不暴露明文 API Key）。
3. `:core-data`：Room v1（干净起点，无历史迁移；全表嵌入 `SyncMeta`：`uuid` + `createdAt` + `updatedAt` + `deletedAt` + `syncRev` + `deviceId`），统一 `assets` + `entity_attachments` 媒体表，新增 `installed_plugins`、`plugin_kv`、`memory_states`、`automation_rules`、`sync_cursors`；支持无损导入 v1.7.0 `.shua`（v1/v2）与 `.qbk`。
4. `:core-ui`：6 套日/夜双色主题（`UiStyle`）+ `exportThemeTokens()`、中文排印保护、自研 `Latex`/`Markdown` 渲染、`QuestionImagesRow`、`UiSlotBar`、`LiquidDock`。
5. `:pack-ocr`：ML Kit 中文 OCR + 双栏阅读顺序重排 + 4 阶段解析/出题管线 + PDF 错题导出引擎 + `DefaultAssetPackManager`（按需下载校验 `.pack.zip`）。
6. `:plugin-runtime`：`WebViewAssetLoader` + 域名白名单 + 6 主题 CSS 变量注入 + `HostBridgeDispatcher`（JSON-RPC 2.0 七大命名空间）+ `Ed25519Verifier` + `PluginTrustEvaluator` + `AutomationWorker`（WorkManager 周期触发）。
7. `:feature-study`：题库、做题（跟手切题动画）、测试、错题本、PDF 导出（缺失字体包时引导一键下载）、编辑、搜索、统计、设置。
8. `:feature-knowledge`：知识库大纲/神经图谱、AI 定制出题与薄弱点报告。
9. `:app`：`ShuaNextApp`（实现 `NextAppContainer`）、`MainActivity`（edge-to-edge + `shua://` 深链）、`AppRoot`、`ExtensionCenterScreen`。

## 密钥与签名硬规范

- **APK 签名**：复用 `ShuaLeGeTi` release keystore（通过本地 gitignored `keystore.properties` 配置）。
- **插件 / 资源包 Ed25519 公钥**：`I60YJqwaSo8B+mZEFNtioo1FovNdPJdE506sH3pU5yY=`（硬编码在 `Ed25519Verifier.kt` 与 `DefaultAssetPackManager.kt`）。
- **Ed25519 私钥**：存放在本地 `.keys/plugin-ed25519.key`（已 `.gitignore`，严禁入库或泄露）。
- **保留命名空间**：`top.naatsumeee.*` 仅允许 L1 官方签名包使用。

## 构建与测试

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot"
.\gradlew.bat testDebugUnitTest :core-contract:test --no-daemon
.\gradlew.bat :app:assembleDebug :app:assembleRelease --no-daemon
```
