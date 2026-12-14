package top.naatsumeee.shua.next.data.knowledge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnowledgeJsonParserTest {

    @Test
    fun parseBatch_repairsUnescapedLatexAndTrailingComma() {
        val raw = """
            ```json
            {
              "nodes": [
                {
                  "tempId": "r1",
                  "parentTempId": null,
                  "title": "概率论基础",
                  "summary": "条件概率与全概率公式",
                  "contentMarkdown": "公式：$\alpha + \beta = \frac{a}{b}$, $\sqrt{x^2} + \sum_{i=1}^n x_i$, 集合 $\{a,b\}$",
                  "keywords": ["概率", "公式",],
                }
              ],
              "links": [],
            }
            ```
        """.trimIndent()

        val parsed = KnowledgeJsonParser.parseBatch(raw)
        assertEquals(1, parsed.nodes.size)
        val n = parsed.nodes[0]
        assertEquals("概率论基础", n.title)
        assertTrue(n.contentMarkdown.contains("\\frac{a}{b}"))
        assertTrue(n.contentMarkdown.contains("\\sqrt{x^2}"))
    }

    @Test
    fun parseBatch_salvagesCompleteNodesWhenTruncatedAtMaxTokens() {
        val raw = """
            {
              "nodes": [
                {"tempId":"n1","parentTempId":null,"title":"第一章 细胞损伤","summary":"适应与可逆损伤","contentMarkdown":"萎缩、肥大、增生、化生。"},
                {"tempId":"n2","parentTempId":"n1","title":"坏死类型","summary":"凝固性与液化性","contentMarkdown":"心脾肾为凝固性坏死。"},
                {"tempId":"n3","parentTempId":"n1","title":"未写完的节点","contentMarkdown":"截断到一半
        """.trimIndent()

        val parsed = KnowledgeJsonParser.parseBatch(raw)
        assertEquals(2, parsed.nodes.size)
        assertEquals("第一章 细胞损伤", parsed.nodes[0].title)
        assertEquals("坏死类型", parsed.nodes[1].title)
        assertEquals("n1", parsed.nodes[1].parentTempId)
    }
}
