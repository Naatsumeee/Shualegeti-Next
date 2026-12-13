package top.naatsumeee.shua.next.ocr.pack

import android.content.Context
import android.graphics.BitmapFactory
import top.naatsumeee.shua.next.contract.ContentExtractor
import top.naatsumeee.shua.next.contract.ExtractedPageContent
import top.naatsumeee.shua.next.contract.QuestionStructurer
import top.naatsumeee.shua.next.contract.RawPageRef
import top.naatsumeee.shua.next.contract.SourceAdapter
import top.naatsumeee.shua.next.contract.StructuredQuestionDto
import top.naatsumeee.shua.next.data.ocr.MlKitOcrEngine
import top.naatsumeee.shua.next.data.parse.TextQuestionParser

/**
 * 四段式可插拔文档管线的底座适配器，供后续扫描/公式/ASR 插件共用同一契约。
 */
class ImageSourceAdapter : SourceAdapter {
    override val id: String = "image.file"

    override fun supports(mimeType: String?, fileName: String?): Boolean {
        val m = mimeType.orEmpty().lowercase()
        val f = fileName.orEmpty().lowercase()
        return m.startsWith("image/") || f.endsWith(".jpg") || f.endsWith(".jpeg") || f.endsWith(".png")
    }

    override suspend fun openPages(sourcePath: String): List<RawPageRef> =
        listOf(RawPageRef(pageIndex = 0, sourcePath = sourcePath, mimeType = "image/*"))
}

class MlKitContentExtractor : ContentExtractor {
    override val id: String = "ocr.mlkit"
    override val requiredCapability: String? = null

    override suspend fun extract(page: RawPageRef): ExtractedPageContent {
        val bmp = BitmapFactory.decodeFile(page.sourcePath)
            ?: return ExtractedPageContent(page.pageIndex, "")
        val engine = MlKitOcrEngine()
        return try {
            val res = engine.recognize(bmp)
            ExtractedPageContent(pageIndex = page.pageIndex, text = res.text)
        } finally {
            bmp.recycle()
            engine.close()
        }
    }
}

class RegexQuestionStructurer : QuestionStructurer {
    override val id: String = "structurer.regex"

    override suspend fun structure(
        pages: List<ExtractedPageContent>,
        options: Map<String, String>
    ): List<StructuredQuestionDto> {
        val combined = pages.sortedBy { it.pageIndex }.joinToString("\n") { it.text }
        return TextQuestionParser.parse(combined).map { q ->
            StructuredQuestionDto(
                type = q.type.name,
                stem = q.stem,
                answer = q.answer,
                analysis = q.analysis,
                chapter = q.chapter
            )
        }
    }
}
