package top.naatsumeee.shua.next.contract.rpc

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class JsonRpcCodecTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun serializesRequestAndErrorResponse() {
        val req = JsonRpcRequest(
            id = "req-1",
            method = "host.getThemeTokens",
            params = buildJsonObject { put("includeCss", true) }
        )
        val decoded = json.decodeFromString<JsonRpcRequest>(json.encodeToString(req))
        assertEquals("req-1", decoded.id)
        assertEquals("host.getThemeTokens", decoded.method)

        val err = JsonRpcResponse.err("req-1", RpcErrorCodes.PERMISSION_DENIED, "missing bank.read")
        val decodedErr = json.decodeFromString<JsonRpcResponse>(json.encodeToString(err))
        assertNotNull(decodedErr.error)
        assertEquals(RpcErrorCodes.PERMISSION_DENIED, decodedErr.error!!.code)
    }
}
