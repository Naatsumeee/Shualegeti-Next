# Shualegeti-Next 插件与资源包开发指南

## 1. 扩展包格式

Shualegeti-Next 支持两种标准 ZIP 扩展包格式：

1. **`.shua-plugin`（功能插件）**：包含前端页面、脚本或自动化规则，解压后由 `PluginWebViewScreen` 沙箱运行。
   ```
   my-plugin.shua-plugin (ZIP)
   ├── plugin.json        # 插件清单 (PluginManifest)
   ├── manifest.sha256    # 包内文件逐行 SHA-256 校验表
   ├── SIGNATURE          # (可选) Base64 编码的 Ed25519 签名（对 manifest.sha256 签名）
   ├── assets/icon.svg    # 图标
   └── dist/index.html    # WebView 入口 (entry = "dist/index.html")
   ```
2. **`.pack.zip`（按需资源包）**：用于分发字体、离线模型等大体积只读资源。
   ```
   my-pack.pack.zip (ZIP)
   ├── pack.json          # 资源包清单 (AssetPackManifest)
   ├── manifest.sha256
   ├── SIGNATURE
   └── ...                # 资源文件（如 NotoSansSC-Bold.ttf）
   ```

## 2. `plugin.json` 清单示例

参考仓库内置示例 `plugin-runtime/src/test/resources/examples/echo-test/plugin.json`（或在开发时遵循如下字段）：

```json
{
  "schemaVersion": 1,
  "id": "com.example.mindmap",
  "name": "SVG 思维导图工具",
  "version": "1.0.0",
  "versionCode": 100,
  "type": "MINIAPP",
  "description": "将知识库节点导出为可编辑 SVG 思维导图",
  "author": "YourName",
  "authorPublicKey": "<Base64 Ed25519 Public Key>",
  "minHostApi": 1,
  "permissions": ["bank.read", "knowledge.read", "ai.chat", "storage.private"],
  "networkAllowlist": [],
  "entry": "dist/index.html",
  "extensionPoints": [
    {
      "slot": "knowledge.nodeAction",
      "title": "生成思维导图",
      "route": "/mindmap"
    }
  ]
}
```

> 注意：`top.naatsumeee.*` 为官方保留命名空间，第三方插件请勿使用该前缀。

## 3. 三层信任模型与签名

| 级别 | 名称 | 验证机制 | 适用范围 |
|---|---|---|---|
| **L1** | 官方签名 (`OFFICIAL`) | 宿主内置官方 Ed25519 公钥校验 `manifest.sha256` | 官方插件、官方资源包（默认信任） |
| **L2** | 社区认证 (`COMMUNITY_VERIFIED`) | 通过官方索引 `plugins-index.json` 收录并校验 SHA-256 / 社区公钥 | 社区共建插件 |
| **L3** | 第三方自签名 (`THIRD_PARTY_SIGNED` / `TOFU`) | 首次安装时记录 `authorPublicKey` 指纹（TOFU）；需用户开启「允许第三方扩展」并确认 | 本地调试、独立分发 |

使用仓库内脚本打包并签名：

```powershell
.\scripts\sign-plugin.ps1 `
  -SourceDir .\my-plugin `
  -OutFile .\my-plugin-1.0.0.shua-plugin `
  -KeyPath .\.keys\plugin-ed25519.key
```

## 4. `HostBridge` JSON-RPC 2.0 通信

WebView 页面可通过 `window.ShuaBridge.postMessage(JSON.stringify({ jsonrpc: "2.0", id: "1", method: "host.getInfo", params: {} }))`（或异步封装，详见 [sdk/shua-bridge.d.ts](../sdk/shua-bridge.d.ts)）调用宿主能力：

- `host.*`：`getInfo`、`getThemeTokens`、`toast`、`openUri`
- `bank.*`：`list`、`getQuestions`（需 `bank.read`）；`upsertQuestion`（需 `bank.write`）
- `study.*`：`getWrongQuestions`、`getStats`（需 `study.read`）
- `knowledge.*`：`listBases`、`getNodes`（需 `knowledge.read`）；`upsertNode`（需 `knowledge.write`）
- `ai.*`：`chat`、`chatStream`（需 `ai.chat`，走宿主配置模型并受每日配额约束）
- `asset.*`：`listByOwner`、`readAsDataUrl`（需 `asset.read`）
- `storage.*`：`get`、`set`、`delete`（需 `storage.private`，按插件 ID 隔离存储）

## 5. 主题 CSS 变量自动注入

宿主在页面加载完成时自动向 `:root` 注入以下 CSS 变量，插件无需硬编码颜色即可完美适配 6 套日/夜主题：
`--shua-bg`、`--shua-surface`、`--shua-surface-variant`、`--shua-primary`、`--shua-on-primary`、`--shua-text`、`--shua-text-muted`、`--shua-border`、`--shua-accent`、`--shua-danger`、`--shua-success`、`--shua-radius-card`、`--shua-is-dark`。
