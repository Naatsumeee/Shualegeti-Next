package top.naatsumeee.shua.next.llm

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import top.naatsumeee.shua.next.contract.AiMessage
import top.naatsumeee.shua.next.contract.AiStreamChunk
import top.naatsumeee.shua.next.contract.AiTaskRole
import top.naatsumeee.shua.next.contract.rpc.RpcErrorCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DefaultAiGatewayTest {
    @Test
    fun returnsAiNotConfiguredWhenNoProvider() = runBlocking {
        val gateway = DefaultAiGateway(LlmClient()) { null }
        val chunks = gateway.streamChat(
            callerId = "plugin:top.naatsumeee.demo",
            role = AiTaskRole.TEXT_DEFAULT,
            messages = listOf(AiMessage("user", "hi"))
        ).toList()
        assertEquals(1, chunks.size)
        val err = chunks.first() as? AiStreamChunk.Failed
        assertNotNull(err)
        assertEquals(RpcErrorCodes.AI_NOT_CONFIGURED, err.code)
    }

    @Test
    fun returnsCapabilityMissingForUnsupportedRole() = runBlocking {
        val gateway = DefaultAiGateway(LlmClient()) { null }
        val chunks = gateway.streamChat(
            callerId = "plugin:top.naatsumeee.demo",
            role = AiTaskRole.VISION,
            messages = listOf(AiMessage("user", "describe"))
        ).toList()
        val err = chunks.first() as? AiStreamChunk.Failed
        assertNotNull(err)
        assertEquals(RpcErrorCodes.CAPABILITY_MISSING, err.code)
        assertTrue(gateway.embed("plugin:demo", listOf("a")).isFailure)
    }
}
