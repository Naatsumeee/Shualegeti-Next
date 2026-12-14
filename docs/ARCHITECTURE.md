# Shualegeti-Next 系统架构说明

## 1. 9 模块依赖拓扑

```mermaid
flowchart TD
    app[":app (宿主路由 / 扩展中心)"] --> featureStudy[":feature-study"]
    app --> featureKnowledge[":feature-knowledge"]
    app --> pluginRuntime[":plugin-runtime"]
    app --> packOcr[":pack-ocr"]
    app --> coreUi[":core-ui"]
    app --> coreData[":core-data"]
    app --> coreLlm[":core-llm"]
    app --> coreContract[":core-contract"]

    featureStudy --> coreUi
    featureStudy --> coreData
    featureStudy --> coreLlm
    featureStudy --> packOcr
    featureStudy --> coreContract

    featureKnowledge --> coreUi
    featureKnowledge --> coreData
    featureKnowledge --> coreLlm
    featureKnowledge --> packOcr
    featureKnowledge --> coreContract

    pluginRuntime --> coreUi
    pluginRuntime --> coreData
    pluginRuntime --> coreContract

    packOcr --> coreData
    packOcr --> coreLlm
    packOcr --> coreContract

    coreUi --> coreContract
    coreData --> coreContract
    coreLlm --> coreContract
```

## 2. Room v1 数据模型与 `SyncMeta`

- 所有核心业务表（`banks`、`questions`、`wrong_records`、`knowledge_bases`、`knowledge_nodes`、`knowledge_links`、`assets`）均嵌入 `SyncMeta`：
  - `uuid`: UUIDv7 全局唯一标识（支持未来多端增量同步与 `shua://` URI 寻址）
  - `createdAt` / `updatedAt`: 毫秒时间戳
  - `deletedAt`: 软删除时间戳（`null` 表示未删除）
  - `syncRev` / `deviceId`: 增量同步游标与设备来源
- **统一媒体模型**：废弃旧版 `questions.imagesJson`，改为 `assets`（内容寻址 SHA-256 去重）+ `entity_attachments`（支持题目配图、文档原文及插件附件）。
- **扩展与同步支撑表**：`installed_plugins`、`plugin_kv`、`memory_states`（SM-2/FSRS 预留）、`automation_rules`、`sync_cursors`。

## 3. UI 扩展槽 (`UiSlots`)

宿主在关键页面挂载 `UiSlotBar`，由 `DefaultUiSlotRegistry` 从已启用的 `installed_plugins` 中聚合声明：

| 槽位 ID | 宿主位置 |
|---|---|
| `study.topbar` | 做题页顶栏扩展动作 |
| `study.afterAnalysis` | 做题页解析区下方 |
| `study.cardRenderer` | 做题页题干/配图下方 |
| `editor.insertTool` | 题库编辑页工具条 |
| `knowledge.nodeAction` | 知识点详情弹窗底部操作区 |
| `import.menu` | 导入页扩展入口 |
| `stats.dashboardCard` | 统计页看板扩展区 |
| `home.banner` | 首页通知/快捷入口 |
| `settings.section` | 设置页扩展区 |

## 4. 插件运行时与资源包生命周期

1. **资源包 (`.pack.zip`)**：`DefaultAssetPackManager` 按用户首选源（Gitee / GitHub，不可用时自动切换）从 `plugins-index.json` 下载包体，校验 SHA-256 与 Ed25519 签名后解压至 `filesDir/packs/<packId>/`，通过 `.disabled` 标记控制启停，能力即时生效（如 `pdf.fonts.cn`、`ocr.rapidocr.ppv5`、`scan.camera.import`）。
2. **功能插件 (`.shua-plugin`)**：`PluginManager` 校验包内 `manifest.sha256`、`plugin.json` 与签名，经 `PluginTrustEvaluator` 判定 L1/L2/L3 信任级别与权限范围后落库并解压至 `filesDir/plugins/<pluginId>/`。
3. **WebView 沙箱**：`PluginWebViewScreen` 使用 `WebViewAssetLoader` 将 `https://plugin.shua.local/<pluginId>/` 映射至本地插件目录，禁止明文 File/Content 访问，拦截并校验 `networkAllowlist`，注入当前 6 套主题 CSS 变量，并绑定 `window.ShuaBridge` 到 `HostBridgeDispatcher`。
