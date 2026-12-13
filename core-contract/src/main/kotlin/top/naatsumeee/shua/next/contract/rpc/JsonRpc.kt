package top.naatsumeee.shua.next.contract.rpc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

object RpcErrorCodes {
    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603

    const val PERMISSION_DENIED = -32001
    const val CAPABILITY_MISSING = -32002
    const val AI_NOT_CONFIGURED = -32003
    const val NOT_FOUND = -32004
    const val CANCELLED_OR_TIMEOUT = -32005
    const val HOST_API_INCOMPATIBLE = -32006
    const val QUOTA_EXCEEDED = -32007
}

@Serializable
data class JsonRpcRequest(
    val jsonrpc: String = "2.0",
    val id: String? = null,
    val method: String,
    val params: JsonObject? = null
)

@Serializable
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: JsonElement? = null
)

@Serializable
data class JsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: String? = null,
    val result: JsonElement? = null,
    val error: JsonRpcError? = null
) {
    companion object {
        fun ok(id: String?, result: JsonElement): JsonRpcResponse =
            JsonRpcResponse(id = id, result = result)

        fun err(id: String?, code: Int, message: String, data: JsonElement? = null): JsonRpcResponse =
            JsonRpcResponse(id = id, error = JsonRpcError(code, message, data))
    }
}

@Serializable
data class JsonRpcNotification(
    val jsonrpc: String = "2.0",
    val method: String,
    val params: JsonObject
)
