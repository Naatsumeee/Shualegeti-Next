package top.naatsumeee.shua.next.contract.plugin

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginManifestTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun parsesPluginManifestAndIndexWithRevokedList() {
        val raw = """
            {
              "schemaVersion": 1,
              "id": "com.example.demo",
              "name": "Demo",
              "version": "1.0.0",
              "versionCode": 1,
              "type": "MINIAPP",
              "authorPublicKey": "abc123",
              "permissions": ["bank.read"],
              "entry": "dist/index.html",
              "extensionPoints": [
                { "slot": "toolbox.home", "title": "Demo", "route": "/" }
              ]
            }
        """.trimIndent()
        val manifest = json.decodeFromString<PluginManifest>(raw)
        assertEquals(PluginType.MINIAPP, manifest.type)
        assertEquals("abc123", manifest.authorPublicKey)
        assertEquals(1, manifest.extensionPoints.size)

        val indexRaw = """
            {
              "schemaVersion": 1,
              "updatedAt": "2026-12-13",
              "plugins": [],
              "revokedPluginIds": ["bad.plugin"]
            }
        """.trimIndent()
        val idx = json.decodeFromString<PluginsIndex>(indexRaw)
        assertTrue("bad.plugin" in idx.revokedPluginIds)
    }

    @Test
    fun prioritizesGiteeOverJsDelivrAndGitHub() {
        val urls = listOf(
            "https://github.com/Naatsumeee/Shualegeti-Next-Release/releases/download/v1/demo.pack.zip",
            "https://cdn.jsdelivr.net/gh/Naatsumeee/Shualegeti-Next-Release@main/demo.pack.zip",
            "https://gitee.com/Naatsumeee/Shualegeti-Next-Release/releases/download/v1/demo.pack.zip",
            "https://gitee.com/Naatsumeee/Shualegeti-Next-Release/releases/download/v1/demo.pack.zip"
        )
        val ordered = DownloadMirrorPolicy.prioritize(urls)
        assertEquals(3, ordered.size)
        assertEquals("Gitee", DownloadMirrorPolicy.sourceLabel(ordered[0]))
        assertEquals("jsDelivr", DownloadMirrorPolicy.sourceLabel(ordered[1]))
        assertEquals("GitHub", DownloadMirrorPolicy.sourceLabel(ordered[2]))
    }
}
