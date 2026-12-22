package dev.finscope.core

import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.File

class BankPdfTest {
    private val reader=object : PdfTextReader {
        override fun read(bytes: ByteArray) = PDDocument.load(bytes).use { PDFTextStripper().getText(it) }
        override fun table(name: String,bytes: ByteArray): FileTable = PDDocument.load(bytes).use { doc ->
            val pages=mutableListOf<GlyphPage>()
            val collector=object : PDFTextStripper() {
                var current=mutableListOf<Glyph>()
                override fun startPage(page: PDPage) {
                    super.startPage(page)
                    current=mutableListOf()
                    pages+=GlyphPage(page.cropBox.width,current)
                }
                override fun processTextPosition(text: TextPosition) {
                    current+=Glyph(text.xDirAdj,text.yDirAdj,text.widthDirAdj,text.unicode.orEmpty())
                }
            }
            collector.getText(doc)
            BelarusbankPdf.recognize(name,pages) ?: PdfStatementParser.parse(name,PDFTextStripper().getText(doc))
        }
    }
    @Test fun sampleBelarusbank() {
        val file=File("../samples/TEST-layout-Belarusbank.pdf")
        val table=StatementFiles.read(file.name,file.readBytes(),reader)
        assertEquals("PDF",table.format)
        assertEquals(BB,table.bank)
        val a=Account(bankId=BB,name="Тест",currency="BYN")
        val rows=StatementImporter(Ledger()).parse(table,a)
        assertEquals(5,rows.transactions.size)
        assertEquals("BYN",table.accountCode)
        assertTrue(rows.problems.toString(),rows.problems.isEmpty())
        val fx=rows.transactions[2]
        assertEquals(-18500L,fx.amount)
        assertEquals(-5000L,fx.originalAmount)
        assertEquals("EUR",fx.originalCurrency)
        assertEquals("5812",fx.mcc)
        assertEquals("1234",fx.cardLast4)
        assertEquals(Kind.FEE,rows.transactions.last().kind)
        assertEquals(Kind.REFUND,rows.transactions[3].kind)
        assertEquals(59540L,rows.closing)
    }
    @Test fun optionalLocalStatement() {
        val location=System.getenv("FINSCOPE_TEST_BB")
        assumeTrue(!location.isNullOrBlank())
        val table=StatementFiles.read("private.pdf",File(location!!).readBytes(),reader)
        check(table.bank==BB && table.accountCode!=null) { "structure" }
        check(table.expectedExpense!=null && table.expectedIncome!=null && table.periodFrom!=null && table.periodTo!=null) { "header" }
        val a=Account(bankId=BB,name="Тест",currency=table.accountCode)
        val l=Ledger(accounts=listOf(a))
        val r=StatementImporter(l).parse(table,a)
        val n=r.transactions.size
        check(r.skipped==0 && n>0 && n==table.rows.size) { "empty/invalid" }
        check(r.problems.isEmpty()) { "rows=$n • issues=${table.issues.size} • checks=${r.problems.size} • inconsistent rows=${r.transactions.indices.filter { (table.rows[it][6]=="приход")!=(r.transactions[it].amount!!>0) }}" }
        check(r.transactions.all { it.minute>=0 && it.bookingDay!=null && it.balanceAfter!=null && it.originalCurrency.isNotEmpty() &&
            (it.cardLast4.length==4 || it.cardLast4.isBlank()) }) { "fields" }
        var balance=requireNotNull(r.opening)
        r.transactions.forEachIndexed { index,t ->
            balance+=t.amount!!
            check(balance==t.balanceAfter) { "running total on row ${index+1}" }
        }
        check(balance==r.closing)
        val added=Reconciler.import(l,listOf(r),a,table.periodTo)
        check(added.added.size==n)
        check(AnalyticsEngine(added.ledger,table.periodTo).portfolio.accounts.single().balance==balance)
        check(Reconciler.import(added.ledger,listOf(r),a,table.periodTo).duplicates==n)
        check(Reconciler.undoLast(added.ledger).transactions.isEmpty())
        check(StatementImporter(l).parse(table,a.copy(currency=if (a.currency=="PLN") "EUR" else "PLN")).transactions.isEmpty())
        println("Layout and balances verified on $n transactions")
    }
    @Test fun syntheticGenericPdf() {
        val files=File("../samples").listFiles { f -> f.extension=="pdf" && "layout" !in f.name }.orEmpty()
        check(files.isNotEmpty())
        files.forEach {
            val table=StatementFiles.read(it.name,it.readBytes(),reader)
            val a=Account(bankId=table.bank!!,name="test",currency=if (table.bank==BB) "BYN" else "PLN")
            val result=StatementImporter(Ledger()).parse(table,a)
            assertTrue(result.problems.toString(),result.skipped==0 && result.transactions.size>10)
        }
    }
}
