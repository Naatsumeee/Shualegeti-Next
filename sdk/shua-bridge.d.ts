/**
 * Shualegeti-Next HostBridge TypeScript SDK Declarations (API v1)
 * Matches HostBridgeDispatcher.kt JSON-RPC 2.0 protocol.
 */

export interface JsonRpcRequest<P = Record<string, unknown>> {
  jsonrpc: '2.0';
  id: string;
  method: HostBridgeMethod;
  params?: P;
}

export interface JsonRpcError {
  code: number;
  message: string;
  data?: unknown;
}

export interface JsonRpcResponse<R = unknown> {
  jsonrpc: '2.0';
  id: string;
  result?: R;
  error?: JsonRpcError;
}

export const RpcErrorCodes = {
  PARSE_ERROR: -32700,
  INVALID_REQUEST: -32600,
  METHOD_NOT_FOUND: -32601,
  INVALID_PARAMS: -32602,
  INTERNAL_ERROR: -32603,
  PERMISSION_DENIED: -32001,
  CAPABILITY_MISSING: -32002,
  QUOTA_EXCEEDED: -32003,
  NOT_FOUND: -32004,
} as const;

export interface ThemeTokens {
  styleId: string;
  isDark: boolean;
  background: string;
  surface: string;
  surfaceVariant: string;
  primary: string;
  onPrimary: string;
  onBackground: string;
  onSurface: string;
  onSurfaceVariant: string;
  outline: string;
  accent: string;
  danger: string;
  success: string;
  cardRadiusDp: number;
}

export interface HostInfo {
  appVersionName: string;
  appVersionCode: number;
  hostApiVersion: number;
  pluginId: string;
  capabilities: string[];
}

export interface BankSummary {
  id: number;
  uuid: string;
  name: string;
  questionCount: number;
}

export interface QuestionSummary {
  id: number;
  uuid: string;
  bankId: number;
  chapter: string | null;
  type: string;
  stem: string;
  optionsJson: string | null;
  answer: string | null;
  analysis: string | null;
}

export interface KnowledgeBaseSummary {
  id: number;
  uuid: string;
  name: string;
  nodeCount: number;
  status: string;
}

export interface KnowledgeNodeSummary {
  id: number;
  uuid: string;
  kbId: number;
  parentId: number | null;
  title: string;
  summary: string | null;
  contentMarkdown: string;
}

export interface AiChatMessage {
  role: 'system' | 'user' | 'assistant';
  content: string;
}

export interface AiChatResult {
  content: string;
  promptTokens: number;
  completionTokens: number;
}

export type HostBridgeMethod =
  | 'host.getInfo'
  | 'host.getCapabilities'
  | 'host.getThemeTokens'
  | 'host.haptic'
  | 'host.toast'
  | 'host.openUri'
  | 'host.close'
  | 'host.pickFileText'
  | 'host.pickFileBase64'
  | 'host.exportBinaryFile'
  | 'bank.list'
  | 'bank.getQuestions'
  | 'bank.getQuestionsFull'
  | 'bank.upsertQuestion'
  | 'bank.createAiBank'
  | 'bank.listAiBanks'
  | 'study.getWrongQuestions'
  | 'study.getStats'
  | 'knowledge.listBases'
  | 'knowledge.createBase'
  | 'knowledge.updateBase'
  | 'knowledge.deleteBase'
  | 'knowledge.getNodes'
  | 'knowledge.getLinks'
  | 'knowledge.addNode'
  | 'knowledge.updateNode'
  | 'knowledge.deleteNode'
  | 'knowledge.replaceTree'
  | 'knowledge.addLink'
  | 'knowledge.deleteLink'
  | 'knowledge.listStylePresets'
  | 'knowledge.saveStylePreset'
  | 'knowledge.deleteStylePreset'
  | 'knowledge.exportKbkBase64'
  | 'knowledge.importKbkBase64'
  | 'knowledge.getGraphSettings'
  | 'knowledge.setGraphSettings'
  | 'ai.chat'
  | 'ai.chatStream'
  | 'ai.cancelStream'
  | 'ai.startBatchJob'
  | 'ai.getBatchJob'
  | 'ai.cancelBatchJob'
  | 'ai.listBatchJobs'
  | 'asset.save'
  | 'asset.getMeta'
  | 'asset.getLocalUrl'
  | 'asset.attach'
  | 'asset.detach'
  | 'asset.listByOwner'
  | 'storage.kvGet'
  | 'storage.kvSet'
  | 'storage.kvDelete'
  | 'storage.kvKeys'
  | 'storage.fileRead'
  | 'storage.fileWrite'
  | 'storage.fileDelete';

declare global {
  interface Window {
    ShuaBridge?: {
      postMessage(jsonRpcPayload: string): void;
    };
    __shuaOnMessage?: (responseJson: string) => void;
    __shuaOnThemeChange?: (tokens: ThemeTokens) => void;
  }
}
