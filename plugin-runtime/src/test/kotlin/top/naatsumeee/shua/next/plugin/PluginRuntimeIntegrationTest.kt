package top.naatsumeee.shua.next.plugin

import android.content.Context
import android.util.Base64
import androidx.room.Room
import com.google.crypto.tink.subtle.Ed25519Sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import top.naatsumeee.shua.next.contract.AiGateway
import top.naatsumeee.shua.next.contract.AiMessage
import top.naatsumeee.shua.next.contract.AiStreamChunk
import top.naatsumeee.shua.next.contract.AiTaskRole
import top.naatsumeee.shua.next.contract.AssetPackManager
import top.naatsumeee.shua.next.contract.InstalledPackInfo
import top.naatsumeee.shua.next.contract.PackDownloadProgress
import top.naatsumeee.shua.next.contract.plugin.PluginTrustLevel
import top.naatsumeee.shua.next.contract.rpc.JsonRpcRequest
import top.naatsumeee.shua.next.contract.rpc.RpcErrorCodes
import top.naatsumeee.shua.next.data.db.AppDatabase
import top.naatsumeee.shua.next.data.db.QuestionBank
import top.naatsumeee.shua.next.data.settings.SettingsStore
import top.naatsumeee.shua.next.data.storage.AssetStore
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PluginRuntimeIntegrationTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var assetStore: AssetStore
    private lateinit var pluginManager: PluginManager
    private lateinit var dispatcher: HostBridgeDispatcher
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = SettingsStore(context)
        assetStore = AssetStore(context, db.assetDao())
        pluginManager = PluginManager(context, db, settings)

        val stubPackManager = object : AssetPackManager {
            override fun observeInstalledPacks() = kotlinx.coroutines.flow.flowOf(emptyList<InstalledPackInfo>())
            override suspend fun isCapabilityReady(capability: String) = false
            override suspend fun resolveModelFile(packId: String, relativePath: String): String? = null
            override fun installPack(packUrl: String, expectedSha256: String, expectedSignature: String?, description: String?) =
                kotlinx.coroutines.flow.flowOf<PackDownloadProgress>()
            override suspend fun setPackEnabled(packId: String, enabled: Boolean) = Result.success(Unit)
            override suspend fun uninstallPack(packId: String) = Result.success(Unit)
        }
        val stubAi = object : AiGateway {
            override fun streamChat(callerId: String, role: AiTaskRole, messages: List<AiMessage>, maxTokens: Int, temperature: Float?, jsonMode: Boolean) =
                kotlinx.coroutines.flow.flowOf<AiStreamChunk>()
            override suspend fun embed(callerId: String, texts: List<String>) = Result.success(emptyList<FloatArray>())
        }
        dispatcher = HostBridgeDispatcher(context, db, settings, assetStore, stubPackManager, stubAi, scope)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun rejectsOfficialNamespaceWithoutOfficialSignatureAndEnforcesTofu() = runBlocking {
        // 1. Official namespace without signature must fail even if third-party enabled
        settings.setAllowThirdPartyPlugins(true)
        val unsignedOfficial = buildPluginZip(
            pluginJson = """{"schemaVersion":1,"id":"top.naatsumeee.fake","name":"Fake","version":"1.0.0","versionCode":1,"type":"MINIAPP"}""",
            privateKey32 = null
        )
        assertTrue(pluginManager.installFromBytes(unsignedOfficial).isFailure)

        // 2. Third-party self-signed TOFU: install with key A succeeds, upgrade with key B fails
        val kpA = Ed25519Sign.KeyPair.newKeyPair()
        val kpB = Ed25519Sign.KeyPair.newKeyPair()
        val pubA = Base64.encodeToString(kpA.publicKey, Base64.NO_WRAP)
        val pubB = Base64.encodeToString(kpB.publicKey, Base64.NO_WRAP)

        val pkgA = buildPluginZip(
            pluginJson = """{"schemaVersion":1,"id":"com.community.echo","name":"Echo","version":"1.0.0","versionCode":1,"type":"MINIAPP","authorPublicKey":"$pubA","permissions":["bank.read","attachment.write","storage.private"]}""",
            privateKey32 = kpA.privateKey
        )
        val installed = pluginManager.installFromBytes(pkgA).getOrThrow()
        assertEquals(PluginTrustLevel.THIRD_PARTY_SIGNED.name, installed.trustLevel)
        assertEquals(pubA, installed.pinnedPublicKey)

        val pkgB = buildPluginZip(
            pluginJson = """{"schemaVersion":1,"id":"com.community.echo","name":"Echo","version":"1.0.1","versionCode":2,"type":"MINIAPP","authorPublicKey":"$pubB"}""",
            privateKey32 = kpB.privateKey
        )
        val err = pluginManager.installFromBytes(pkgB).exceptionOrNull()
        assertNotNull(err)
        assertTrue(err.message!!.contains("TOFU"))
    }

    @Test
    fun fullHostBridgeRoundTripAndPermissionGuardAndUninstall() = runBlocking {
        settings.setAllowThirdPartyPlugins(true)
        db.bankDao().insert(QuestionBank(name = "桥接测试题库", questionCount = 3))

        val kp = Ed25519Sign.KeyPair.newKeyPair()
        val pub = Base64.encodeToString(kp.publicKey, Base64.NO_WRAP)
        val pkg = buildPluginZip(
            pluginJson = """{"schemaVersion":1,"id":"com.community.bridge","name":"Bridge","version":"1.0.0","versionCode":1,"type":"MINIAPP","authorPublicKey":"$pub","permissions":["bank.read","attachment.write","storage.private"]}""",
            privateKey32 = kp.privateKey
        )
        val installed = pluginManager.installFromBytes(pkg).getOrThrow()
        val perms = setOf("bank.read", "attachment.write", "storage.private")

        // host.getThemeTokens
        val themeResp = dispatcher.dispatch(installed.pluginId, perms, JsonRpcRequest(id = "1", method = "host.getThemeTokens"))
        assertNull(themeResp.error)
        assertEquals("warm_paper", themeResp.result!!.jsonObject["styleId"]!!.jsonPrimitive.content)

        // data.listBanks
        val banksResp = dispatcher.dispatch(installed.pluginId, perms, JsonRpcRequest(id = "2", method = "data.listBanks"))
        assertNull(banksResp.error)
        assertEquals(1, banksResp.result!!.jsonArray.size)

        // asset.save
        val assetResp = dispatcher.dispatch(
            installed.pluginId,
            perms,
            JsonRpcRequest(
                id = "3",
                method = "asset.save",
                params = buildJsonObject {
                    put("kind", "SVG")
                    put("mimeType", "image/svg+xml")
                    put("textUtf8", "<svg/>")
                }
            )
        )
        assertNull(assetResp.error)
        assertTrue(assetResp.result!!.jsonObject["assetUri"]!!.jsonPrimitive.content.startsWith("shua://asset/"))

        // storage.kvSet + kvGet
        dispatcher.dispatch(
            installed.pluginId,
            perms,
            JsonRpcRequest(id = "4", method = "storage.kvSet", params = buildJsonObject {
                put("key", "k1")
                put("valueJson", "123")
            })
        )
        val kvResp = dispatcher.dispatch(
            installed.pluginId,
            perms,
            JsonRpcRequest(id = "5", method = "storage.kvGet", params = buildJsonObject { put("key", "k1") })
        )
        assertEquals("123", kvResp.result!!.jsonPrimitive.content)

        // Permission denied (-32001) when calling ai.chat without ai.chat permission
        val deniedResp = dispatcher.dispatch(installed.pluginId, perms, JsonRpcRequest(id = "6", method = "ai.chat"))
        assertNotNull(deniedResp.error)
        assertEquals(RpcErrorCodes.PERMISSION_DENIED, deniedResp.error!!.code)

        // Uninstall clears plugin + kv + directory
        pluginManager.uninstall(installed.pluginId)
        assertNull(db.pluginDao().getById(installed.pluginId))
        assertNull(db.pluginDao().kvGet(installed.pluginId, "k1"))
        assertTrue(!pluginManager.resolveInstallDir(installed.pluginId).exists())
    }

    private fun buildPluginZip(pluginJson: String, privateKey32: ByteArray?): ByteArray {
        val pluginBytes = pluginJson.toByteArray(Charsets.UTF_8)
        val htmlBytes = "<html><body>ok</body></html>".toByteArray(Charsets.UTF_8)
        val files = linkedMapOf(
            "dist/index.html" to htmlBytes,
            "plugin.json" to pluginBytes
        )
        val shaLines = files.entries.sortedBy { it.key }.joinToString("\n") { (k, v) ->
            val h = MessageDigest.getInstance("SHA-256").digest(v).joinToString("") { "%02x".format(it) }
            "$h  $k"
        } + "\n"
        val shaBytes = shaLines.toByteArray(Charsets.UTF_8)
        files["manifest.sha256"] = shaBytes
        if (privateKey32 != null) {
            val sig = Ed25519Sign(privateKey32).sign(shaBytes)
            files["SIGNATURE"] = (Base64.encodeToString(sig, Base64.NO_WRAP) + "\n").toByteArray(Charsets.UTF_8)
        }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
