# 刷了个题 Next (Shualegeti-Next)

> 模块化、可插件扩展的 Android 离线刷题与 AI 学习工作台（`top.naatsumeee.shua.next`）。

## 核心特性

- **极简轻量底座**：保留 ML Kit 中文离线 OCR、完整刷题/测试/错题本/知识库图谱与 6 套日夜主题；将 93MB 原生 OCR 模型与 6.9MB PDF 字体包拆出基础 APK，按需从扩展中心下载。
- **混合插件化架构**：
  - **`.shua-plugin`（WebView + JSON-RPC 2.0 扩展）**：通过 `WebViewAssetLoader` 安全加载本地静态资源，自动注入宿主 6 套主题 CSS 变量，经 `HostBridge` 7 大命名空间与宿主题库、学习记录、AI 网关及知识库交互。
  - **`.pack.zip`（按需资源包）**：首个官方资源包 `top.naatsumeee.pack.pdf-fonts-cn`（思源黑体/宋体，约 6.9 MB），支持扩展中心或错题导出页一键下载、SHA-256 与 Ed25519 签名校验。
- **三层信任模型**：L1 官方 Ed25519 签名、L2 社区认证、L3 第三方自签名 TOFU（首次使用信任 + 设置页开关控制）+ `revokedPluginIds` 远程吊销。
- **同步就绪数据模型**：Room v1 干净起点，全核心表内置 `SyncMeta`（UUIDv7 + 软删除 + 同步版本号），统一 `assets` 媒体仓库，无损导入 v1.7.0 `.shua` 与 `.qbk` 备份。

## 目录结构

```
Shualegeti-Next/
├── core-contract/     # 纯 Kotlin 跨模块契约与 JSON-RPC 协议
├── core-llm/          # OpenAI 兼容客户端、前缀缓存与 AiGateway
├── core-data/         # Room v1、AssetStore、.shua/.qbk 导入导出
├── core-ui/           # 6 套主题、LaTeX/Markdown 渲染、UiSlotBar
├── pack-ocr/          # ML Kit OCR、解析管线、PDF 渲染、AssetPackManager
├── plugin-runtime/    # WebView 沙箱、HostBridge、Ed25519 校验、AutomationWorker
├── feature-study/     # 题库、刷题、测试、错题本、统计、设置
├── feature-knowledge/ # 知识库神经图谱、AI 出题与报告
├── app/               # 宿主组装、AppRoot 路由、扩展中心
├── sdk/               # TypeScript HostBridge 类型声明 (shua-bridge.d.ts)
├── scripts/           # Ed25519 打包签名与发布脚本
└── docs/              # 架构文档与插件开发指南
```

## 快速构建

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot"
.\gradlew.bat testDebugUnitTest :core-contract:test --no-daemon
.\gradlew.bat :app:assembleDebug --no-daemon
```

## 文档

- [系统架构说明](docs/ARCHITECTURE.md)
- [插件与资源包开发指南](docs/PLUGIN_DEV_GUIDE.md)
- [HostBridge TypeScript SDK](sdk/shua-bridge.d.ts)
