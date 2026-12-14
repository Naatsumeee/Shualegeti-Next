# 刷了个题 Next (Shualegeti-Next)

> 模块化、可插件扩展的 Android 离线刷题与 AI 学习工作台（包名 `top.naatsumeee.shua.next`，可与正式版「刷了个题」共存）。

## 核心特性

- **极简轻量底座（v1.0.0，8 + 1 模块架构）**：
  - 完整保留正式版 `v1.7.0` 核心体验：四种刷题模式、测试模式、错题本、斩题、热力图与每日时长统计、带图题目全链路（`.qbk` 图文包 / `.shua` 备份恢复）、内置连拍扫描与 OpenCV 四角透视纠偏、6 套日夜主题、LaTeX/Markdown 自研渲染与三省六部多模型交叉验证。
  - 内置轻量 **Google ML Kit 中文离线 OCR**，装上即可导入与刷题。
  - 将大体积原生 OCR 模型、中文字库与知识库/AI 出题模块剥离底座，通过「扩展中心」按需下载与热更新。
- **首批官方扩展与资源包（L1 官方 Ed25519 签名）**：
  - `top.naatsumeee.pack.pdf-fonts-cn`（`4.0 MB`）：思源黑体 Bold + 思源宋体 Regular，解锁高质量中文 PDF 导出。
  - `top.naatsumeee.pack.rapidocr-ppv5`（`22.5 MB`）：PP-OCRv5 + PP-DocLayout-S 版面分析模型，解锁高精度双栏离线 OCR。
  - `top.naatsumeee.plugin.knowledge-studio`（`404 KB`，`v1.2.7`）：知识库大纲（含导航滑块、树状引导线与序号）、Obsidian 神经图谱、AI SVG/HTML 原理图、`.kbk` 导入导出、定制 AI 出题与离线 KaTeX 渲染，支持独立热更新。
- **扩展中心与双源容灾**：
  - 设置页顶部常驻 **「扩展与插件」** 分组：可随时开关主页底部「扩展」Tab、控制第三方扩展准入，并选择 **Gitee / GitHub** 首选更新与下载源（单源不可用时自动故障切换）。
  - 扩展下载运行于应用级常驻作用域，切换页面不断流；支持单扩展 **Switch 启用/禁用**、重装、删除与本地导入。
- **混合插件沙箱与同步就绪模型**：
  - **`.shua-plugin`（WebView + JSON-RPC 2.0）**：通过 `WebViewAssetLoader` 安全加载本地静态资源，自动注入宿主 6 套主题 CSS 变量，经 `HostBridge` 7 大命名空间与宿主题库、学习记录、AI 网关及知识库交互。
  - **三层信任模型**：L1 官方签名、L2 社区认证、L3 第三方自签名 TOFU（首次使用信任）+ `revokedPluginIds` 远程吊销。
  - **Room v1 `SyncMeta`**：全核心表内置 UUIDv7、软删除与同步版本号，统一 `assets` 媒体仓库，兼容无损导入正式版 `.shua` 与 `.qbk` 备份。

## 目录结构

```
Shualegeti-Next/
├── core-contract/     # 纯 Kotlin 跨模块契约与 JSON-RPC 协议
├── core-llm/          # OpenAI 兼容客户端、前缀缓存与 AiGateway
├── core-data/         # Room v1、AssetStore、.shua/.qbk 导入导出
├── core-ui/           # 6 套主题、LaTeX/Markdown 渲染、UiSlotBar
├── pack-ocr/          # ML Kit OCR、解析管线、PDF 渲染、AssetPackManager
├── plugin-runtime/    # WebView 沙箱、HostBridge、Ed25519 校验、AutomationWorker
├── feature-study/     # 题库、刷题、测试、错题本、连拍扫描、统计、设置
├── plugins/           # 官方可热更新 .shua-plugin 源码（如 knowledge-studio）
├── app/               # 宿主组装、AppRoot 路由、扩展中心
├── rapidocr-src/      # 16KB 页对齐 RapidOCR + OpenCV JNI 源码模块 (:ocrlibrary)
├── sdk/               # TypeScript HostBridge 类型声明 (shua-bridge.d.ts)
├── scripts/           # Ed25519 打包签名与发布脚本
└── docs/              # 系统架构说明与插件开发指南
```

## 参与社区开发

1. **开发 `.shua-plugin` 或 `.pack.zip`**：阅读 [系统架构说明](docs/ARCHITECTURE.md) 与 [插件与资源包开发指南](docs/PLUGIN_DEV_GUIDE.md)，接入 `window.ShuaBridge`（见 [HostBridge TypeScript SDK](sdk/shua-bridge.d.ts)），使用 `scripts/sign-plugin.ps1` 自签名后在手机端开启「允许第三方扩展」即可本地导入调试。
2. **申请 L2 社区认证收录**：将开源插件仓库或构建产物提交至 [`Naatsumeee/Shualegeti-Next-Release`](https://github.com/Naatsumeee/Shualegeti-Next-Release)，审核后由维护者合入 `plugins-index.json`。
3. **参与宿主底座开发**：环境要求 JDK 17 + Android SDK 35 + Gradle 8.9：

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot"
.\gradlew.bat :core-contract:test :plugin-runtime:testDebugUnitTest :pack-ocr:testDebugUnitTest --no-daemon
.\gradlew.bat :app:assembleDebug --no-daemon
```

## 文档

- [系统架构说明](docs/ARCHITECTURE.md)
- [插件与资源包开发指南](docs/PLUGIN_DEV_GUIDE.md)
- [HostBridge TypeScript SDK](sdk/shua-bridge.d.ts)
