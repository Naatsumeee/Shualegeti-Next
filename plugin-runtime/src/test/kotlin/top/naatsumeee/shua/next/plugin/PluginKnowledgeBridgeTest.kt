package top.naatsumeee.shua.next.plugin

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.naatsumeee.shua.next.contract.plugin.OfficialPluginIds
import top.naatsumeee.shua.next.contract.plugin.PermissionScope
import top.naatsumeee.shua.next.contract.plugin.PluginManifest
import top.naatsumeee.shua.next.contract.plugin.PluginType
import java.io.File

class PluginKnowledgeBridgeTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `official knowledge plugin id and write permissions exist`() {
        assertEquals("top.naatsumeee.plugin.knowledge-studio", OfficialPluginIds.KNOWLEDGE_STUDIO)
        assertEquals(PermissionScope.BANK_WRITE, PermissionScope.fromId("bank.write"))
        assertEquals(PermissionScope.KNOWLEDGE_WRITE, PermissionScope.fromId("knowledge.write"))
    }

    @Test
    fun `knowledge studio plugin manifest parses cleanly`() {
        val candidates = listOf(
            File("../plugins/knowledge-studio/plugin.json"),
            File("plugins/knowledge-studio/plugin.json")
        )
        val manifestFile = candidates.firstOrNull { it.isFile }
        assertNotNull("plugin.json should exist", manifestFile)
        val manifest = json.decodeFromString(PluginManifest.serializer(), manifestFile!!.readText())
        assertEquals(OfficialPluginIds.KNOWLEDGE_STUDIO, manifest.id)
        assertEquals(PluginType.MINIAPP, manifest.type)
        assertTrue(manifest.minHostApi <= PluginManager.HOST_API_VERSION)
        assertTrue("bank.write" in manifest.permissions)
        assertTrue("knowledge.write" in manifest.permissions)
        assertTrue("ai.chat" in manifest.permissions)
    }

    @Test
    fun `batch job status and results jsonl roundtrip`() {
        val tmpDir = kotlin.io.path.createTempDirectory("plugin_batch_test").toFile()
        try {
            val status = PluginAiBatchWorker.BatchStatus(
                jobId = "job-1",
                pluginId = OfficialPluginIds.KNOWLEDGE_STUDIO,
                title = "Test Job",
                status = "DONE",
                done = 2,
                total = 2,
                failedCount = 0,
                message = "完成",
                updatedAt = 123456L
            )
            val statusFile = File(tmpDir, "status.json")
            statusFile.writeText(json.encodeToString(PluginAiBatchWorker.BatchStatus.serializer(), status))
            val decoded = json.decodeFromString(PluginAiBatchWorker.BatchStatus.serializer(), statusFile.readText())
            assertEquals("job-1", decoded.jobId)
            assertEquals(2, decoded.done)
            assertEquals("DONE", decoded.status)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
