package top.naatsumeee.shua.next.data

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import top.naatsumeee.shua.next.contract.asset.AssetKind
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.db.AppDatabase
import top.naatsumeee.shua.next.data.db.Question
import top.naatsumeee.shua.next.data.db.QuestionBank
import top.naatsumeee.shua.next.data.db.QuestionType
import top.naatsumeee.shua.next.data.export.ShuaArchive
import top.naatsumeee.shua.next.data.model.JsonCodec
import top.naatsumeee.shua.next.data.model.QuestionOption
import top.naatsumeee.shua.next.data.model.ShuaBankFile
import top.naatsumeee.shua.next.data.model.ShuaQuestionJson
import top.naatsumeee.shua.next.data.repo.BankRepository
import top.naatsumeee.shua.next.data.repo.LocalDataRepository
import top.naatsumeee.shua.next.data.storage.AssetStore
import java.io.ByteArrayOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class CoreDataNextTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var assetStore: AssetStore

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        assetStore = AssetStore(context, db.assetDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun assetStoreDeduplicatesMovesAndPrunesOrphans() = runBlocking {
        val bankId = db.bankDao().insert(QuestionBank(name = "测试库", questionCount = 2))
        val q1 = Question(bankId = bankId, orderInBank = 0, type = QuestionType.SINGLE, stem = "Q1")
        val q2 = Question(bankId = bankId, orderInBank = 1, type = QuestionType.SINGLE, stem = "Q2")
        db.questionDao().insertAll(listOf(q1, q2))

        val payload = ByteArray(1024) { (it % 251).toByte() }
        val a1 = assetStore.saveQuestionImageBytes(q1.uuid, payload, "png")
        val a2 = assetStore.saveAsset(AssetKind.IMAGE, "image/png", payload, "png")
        assertEquals(a1.uuid, a2.uuid, "Duplicate SHA-256 should reuse existing asset")

        assertEquals(1, assetStore.getQuestionImageFiles(q1.uuid).size)
        assetStore.moveQuestionAttachments(q1.uuid, q2.uuid, setOf(a1.uuid))
        assertEquals(0, assetStore.getQuestionImageFiles(q1.uuid).size)
        assertEquals(1, assetStore.getQuestionImageFiles(q2.uuid).size)

        assetStore.detachAll(ShuaUri.question(q2.uuid))
        val deleted = assetStore.pruneOrphans()
        assertTrue(deleted >= 1)
    }

    @Test
    fun importsV2ShuaArchiveAndMigratesImagesToAssetStore() = runBlocking {
        val fakeBank = ShuaBankFile(
            bankId = 42L,
            name = "v1.7.0 迁移测试库",
            exportedAt = 1700000000000L,
            questions = listOf(
                ShuaQuestionJson(
                    id = 100L,
                    type = "SINGLE",
                    stem = "看图选答案",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    images = listOf("qimg_demo_1.jpg")
                )
            )
        )
        val bankBytes = JsonCodec.json.encodeToString(fakeBank).toByteArray(Charsets.UTF_8)
        val bankSha = ShuaArchive.sha256(bankBytes)
        val manifestJson = """
            {
              "schema": "shualegeti.shua.v2",
              "exportedAt": 1700000000000,
              "banks": [
                {
                  "bankId": 42,
                  "name": "v1.7.0 迁移测试库",
                  "file": "banks/000042-test.json",
                  "sha256": "$bankSha"
                }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val recordsJson = """{"schema":"shualegeti.export.v2","attempts":[],"wrongBook":[],"favorites":[],"kills":[]}"""
            .toByteArray(Charsets.UTF_8)
        val imgBytes = ByteArray(800) { 0x42 }

        val out = ByteArrayOutputStream()
        ShuaArchive.write(
            listOf(
                ShuaArchive.Entry("manifest.json", manifestJson),
                ShuaArchive.Entry("banks/000042-test.json", bankBytes),
                ShuaArchive.Entry("learning-records.json", recordsJson),
                ShuaArchive.Entry("images/qimg_demo_1.jpg", imgBytes)
            ),
            out
        )

        val bankRepo = BankRepository(db, assetStore)
        val localRepo = LocalDataRepository(db, bankRepo, assetStore, null)
        val summary = localRepo.importShuaPackageBytes(out.toByteArray(), context)
        assertEquals(1, summary.banks)
        assertEquals(1, summary.questions)

        val importedBankId = db.bankDao().observeAll().first().first().id
        val importedQuestions = db.questionDao().getByBank(importedBankId)
        assertEquals(1, importedQuestions.size)
        val q = importedQuestions.first()
        val files = assetStore.getQuestionImageFiles(q.uuid)
        assertEquals(1, files.size)
        assertNotNull(files.firstOrNull()?.takeIf { it.length() == 800L })

        val (v3Bytes, _) = localRepo.exportShuaPackageBytes(context)
        val v3Archive = ShuaArchive.validate(v3Bytes)
        assertEquals("shualegeti.shua.v3", v3Archive.schema)
        assertEquals(1, v3Archive.images.size)
    }
}
