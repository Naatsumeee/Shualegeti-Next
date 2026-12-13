package top.naatsumeee.shua.next.ocr.pack

import top.naatsumeee.shua.next.contract.LocalModelRuntime
import top.naatsumeee.shua.next.contract.rpc.RpcErrorCodes

/**
 * 预留的本地 ONNX 推理运行时占位实现（后续接入具体 ONNX Runtime 模型包时替换）。
 */
class StubLocalModelRuntime : LocalModelRuntime {
    override suspend fun infer(
        packId: String,
        modelName: String,
        input: ByteArray,
        params: Map<String, String>
    ): Result<ByteArray> = Result.failure(
        UnsupportedOperationException("LocalModelRuntime capability missing (${RpcErrorCodes.CAPABILITY_MISSING}): $packId/$modelName")
    )
}
