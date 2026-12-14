package top.naatsumeee.shua.next.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import top.naatsumeee.shua.next.data.db.QuestionType
import top.naatsumeee.shua.next.data.knowledge.KnowledgeJsonParser
import top.naatsumeee.shua.next.data.model.JsonCodec

class PluginAiBatchWorkerTest {

    @Test
    fun parsePracticeQuestions_supportsKeyTextObjectsAndLegacyStringOptions() {
        val raw = """
            {
              "questions": [
                {
                  "type": "SINGLE",
                  "subtype": "A1",
                  "stem": "以下哪个选项正确？",
                  "options": [
                    {"key": "A", "text": "选项一"},
                    {"key": "B", "text": "选项二"},
                    {"key": "C", "text": "选项三"},
                    {"key": "D", "text": "选项四"}
                  ],
                  "answer": "B",
                  "analysis": "解析内容",
                  "knowledgeNodeIds": [12],
                  "knowledgeTags": ["核心概念"]
                },
                {
                  "type": "MULTI",
                  "stem": "以下哪些正确？",
                  "options": ["A. 甲", "B. 乙", "C. 丙", "D. 丁"],
                  "answer": ["A", "C"],
                  "analysis": "多选解析",
                  "knowledgeTags": ["多选考点"]
                },
                {
                  "type": "SHORT",
                  "stem": "简述原理",
                  "answer": "要点一、要点二",
                  "knowledgeTags": ["简答考点"]
                }
              ]
            }
        """.trimIndent()

        val parsed = PluginAiBatchWorker.parsePracticeQuestions(raw, "默认章节", listOf(99L))
        assertEquals(3, parsed.size)

        val q1 = parsed[0]
        assertEquals(QuestionType.SINGLE, q1.type)
        assertEquals("A1", q1.subtype)
        assertNotNull(q1.optionsJson)
        val decoded1 = JsonCodec.decodeOptions(q1.optionsJson)
        assertEquals(4, decoded1.size)
        assertEquals("A", decoded1[0].key)
        assertEquals("选项一", decoded1[0].text)
        assertEquals("B", q1.answer)

        val q2 = parsed[1]
        assertEquals(QuestionType.MULTIPLE, q2.type)
        val decoded2 = JsonCodec.decodeOptions(q2.optionsJson)
        assertEquals(4, decoded2.size)
        assertEquals("甲", decoded2[0].text)
        assertEquals("AC", q2.answer)

        val q3 = parsed[2]
        assertEquals(QuestionType.SHORT_ANSWER, q3.type)
        assertNull(q3.optionsJson)
    }

    @Test
    fun unwrapRedundantChapterRoot_promotesChildrenWhenLlmRepeatsChapterTitle() {
        val singleRootBatch = KnowledgeJsonParser.ParsedKnowledgeBatch(
            nodes = listOf(
                KnowledgeJsonParser.NodeDraft("r1", null, "第一章 细胞损伤", "本章核心总结", "正文", emptyList(), emptyList()),
                KnowledgeJsonParser.NodeDraft("c1", "r1", "可逆性损伤", "水肿脂肪变性", "细节", emptyList(), emptyList()),
                KnowledgeJsonParser.NodeDraft("c2", "c1", "细胞水肿", "线粒体肿胀", "机制", emptyList(), emptyList())
            ),
            links = listOf(
                KnowledgeJsonParser.LinkDraft("r1", "c1", "包含", 1f),
                KnowledgeJsonParser.LinkDraft("c1", "c2", "细分", 1f)
            )
        )
        val (unwrapped, cleaned) = PluginAiBatchWorker.unwrapRedundantChapterRoot("第一章 细胞损伤", singleRootBatch)
        assertNotNull(unwrapped)
        assertEquals("本章核心总结", unwrapped?.summary)
        assertEquals(2, cleaned.nodes.size)
        assertNull(cleaned.nodes[0].parentTempId)
        assertEquals("c1", cleaned.nodes[1].parentTempId)
        assertEquals(1, cleaned.links.size)

        val multiRootBatch = KnowledgeJsonParser.ParsedKnowledgeBatch(
            nodes = listOf(
                KnowledgeJsonParser.NodeDraft("a1", null, "考点一", null, "正文1", emptyList(), emptyList()),
                KnowledgeJsonParser.NodeDraft("a2", null, "考点二", null, "正文2", emptyList(), emptyList())
            ),
            links = emptyList()
        )
        val (unwrapped2, unchanged) = PluginAiBatchWorker.unwrapRedundantChapterRoot("第一章 细胞损伤", multiRootBatch)
        assertNull(unwrapped2)
        assertEquals(2, unchanged.nodes.size)
    }
}
