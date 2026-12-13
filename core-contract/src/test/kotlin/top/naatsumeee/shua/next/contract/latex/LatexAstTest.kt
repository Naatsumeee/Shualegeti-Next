package top.naatsumeee.shua.next.contract.latex

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LatexAstTest {
    @Test
    fun parsesInlineAndDisplayMathWithoutAndroid() {
        val pieces = LatexAst.splitTextAndMath("已知 \$x^2 = 4\$，且\n\$\$\\frac{a}{b}\$\$")
        assertEquals(2, pieces.size)
        assertTrue(pieces[0] is LatexAst.TextPiece.Inline)
        assertTrue(pieces[1] is LatexAst.TextPiece.Display)

        val nodes = LatexAst.parseNodes("\\frac{1}{2} + \\sqrt{x}")
        assertTrue(nodes.any { it is LatexAst.Node.Frac })
        assertTrue(nodes.any { it is LatexAst.Node.Root })

        val spans = LatexAst.parseInlineMixed("H_2O 与 \$E=mc^2\$")
        assertTrue(spans.isNotEmpty())
    }
}
