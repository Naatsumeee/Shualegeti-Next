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
}
