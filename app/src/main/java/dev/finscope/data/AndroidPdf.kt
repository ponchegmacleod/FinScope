package dev.finscope.data

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.finscope.core.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton class AndroidPdf @Inject constructor(@ApplicationContext private val context: Context): PdfTextReader {
    private fun <T> document(bytes: ByteArray, block: (PDDocument)->T): T {
        PDFBoxResourceLoader.init(context)
        return PDDocument.load(bytes.inputStream(),MemoryUsageSetting.setupMainMemoryOnly(48L shl 20)).use { doc ->
            require(!doc.isEncrypted && doc.currentAccessPermission.canExtractContent()) { "PDF защищён. Выберите другой формат" }
            require(doc.numberOfPages in 1..400) { "Разделите PDF на части до 400 страниц" }
            block(doc)
        }
    }
    private fun text(doc: PDDocument) = PDFTextStripper().apply { sortByPosition=true }.getText(doc)
    override fun read(bytes: ByteArray) = document(bytes,::text)
    override fun table(name: String,bytes: ByteArray) = document(bytes) { doc ->
        val pages=mutableListOf<GlyphPage>()
        val layout=object : PDFTextStripper() {
            private var current=mutableListOf<Glyph>()
            private var count=0
            override fun startPage(page: PDPage) {
                super.startPage(page)
                current=mutableListOf()
                pages+=GlyphPage(page.cropBox.width,current)
            }
            override fun processTextPosition(text: TextPosition) {
                require(++count<=600_000) { "Слишком много текста. Выберите выписку за более короткий период" }
                current+=Glyph(text.xDirAdj,text.yDirAdj,text.widthDirAdj,text.unicode.orEmpty())
            }
        }
        layout.getText(doc)
        BelarusbankPdf.recognize(name,pages) ?: PdfStatementParser.parse(name,text(doc))
    }
}
