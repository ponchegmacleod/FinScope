package dev.finscope.labkit

import dev.finscope.core.*
import java.io.ByteArrayOutputStream
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

enum class Format(val extension: String) { CSV("csv"), XLSX("xlsx"), XML("xml"), PDF("pdf"), MT940("mt940") }
enum class Defect(val title: String) {
    DUPLICATE("Повторить строку"), EMPTY("Пропустить сумму"), OTHER("Изменить валюту покупки"),
    GLYPHS("Нестандартные символы"), DATE("Неверная дата"), DAMAGE("Повредить часть данных")
}
data class GeneratedFile(val name: String, val data: ByteArray, val expected: List<Transaction>, val reference: List<String>)
data class InputCheck(val expected: Transaction,val actual: Transaction?,val message: String,val correct: Boolean)
data class Compared(val parsed: ParsedFile,val checks: List<InputCheck>, val first: ImportResult, val repeat: ImportResult,
                    val overlap: ImportResult?,val expectedOverlap: Int,val expectedNew: Int)
object StatementLab {
    private val fields=listOf("date","time","merchant","amount","currency","id","type","originalamount","originalcurrency","mcc","last4")
    private val polish=listOf("Data operacji","Godzina","Kontrahent","Kwota","Waluta","Identyfikator","Typ transakcji","Kwota oryginalna",
        "Waluta oryginalna","MCC","Nr karty")
    private val russian=listOf("Дата операции","Время","Место совершения операции","Сумма в валюте счёта","Валюта счёта","Код операции","Вид операции",
        "Сумма покупки","Валюта покупки","MCC","Карта")
    fun generate(txs: List<Transaction>,a: Account,format: Format,separator: Char=';',defects: Set<Defect> = emptySet()): GeneratedFile {
        val bank=when(a.bankId) { PKO -> "PKO-Bank"; BB -> "Belarusbank"; else -> "Bank" }
        val name="TEST-$bank-${a.currency}.${format.extension}"
        val items=txs.filter { it.accountId==a.id && it.amount!=null }.sortedWith(transactionOrder.reversed())
        require(items.isNotEmpty()) { "За выбранный период на счёте нет проводок с известной суммой" }
        require(items.size<=5000) { "Ограничьте образец до 5 000 строк" }
        val ids=items.map { "REF"+digest(it.id).take(12) }
        val rows=items.mapIndexed { i,t ->
            val m=t.minute
            val minute=if(m<0) "" else (m/60).toString().padStart(2,'0')+":"+(m%60).toString().padStart(2,'0')
            val row=mutableListOf(t.day.date().toString(),minute,t.merchant,t.amount!!.decimal(a.currency),a.currency,ids[i],
                t.kind.name,t.originalAmount?.decimal(t.originalCurrency).orEmpty(),t.originalCurrency,t.mcc,t.cardLast4)
            if (Defect.EMPTY in defects && i==items.lastIndex) { row[3]=""; row[7]="" }
            if (Defect.DATE in defects && i==0) row[0]="2025-02-31"
            if (Defect.GLYPHS in defects && i==minOf(1,items.lastIndex)) row[2]="Żółć • Гіппо; € & Café <3"
            if (Defect.OTHER in defects && i==minOf(2,items.lastIndex)) {
                row[7]="-24.95"; row[8]=if (a.currency=="USD") "EUR" else "USD"
            }
            if (Defect.DAMAGE in defects && i==items.size/2) row[3]="?0x#"
            row.toList()
        }.toMutableList()
        if (Defect.DUPLICATE in defects) rows.add(1,rows.first())
        val header=when (a.bankId) { PKO -> polish; BB -> russian;else -> fields }
        val bytes=when (format) {
            Format.CSV -> ("\uFEFF"+(listOf(header)+rows).joinToString("\r\n") { row ->
                row.joinToString(separator.toString()) { "\""+it.replace("\"","\"\"")+"\"" }
            }).toByteArray()
            Format.XML -> buildString {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<statement bank=\"$bank\">\n")
                for (row in rows) {
                    append("<transaction>")
                    fields.forEachIndexed { i,f -> append("<$f>${escape(row[i])}</$f>") }
                    append("</transaction>\n")
                }
                append("</statement>")
            }.toByteArray()
            Format.XLSX -> workbook(listOf(header)+rows)
            Format.PDF -> pdf(bank, listOf(fields.joinToString(";"))+rows.map { row ->
                row.map { it.replace(';',' ').take(30) }.joinToString(";")
            })
            Format.MT940 -> buildString {
                val stamp=DateTimeFormatter.ofPattern("yyMMdd")
                val start=items.first().day.date().format(stamp)
                val end=items.last().day.date().format(stamp)
                val net=items.sumOf { it.amount!! }
                append(":20:TEST$bank\r\n:25:TEST\r\n:28C:1/1\r\n:60F:C$start${a.currency}0,00\r\n")
                for (row in rows) {
                    val date=parseDate(row[0])?.date()?.format(stamp) ?: "250231"
                    val side=if(row[3].startsWith('-')) "D" else "C"
                    append(":61:$date$side${row[3].trimStart('-')}NTRFNONREF//${row[5]}\r\n")
                    append(":86:${row[2]} ${row[6]}")
                    if (Defect.OTHER in defects) append(" ${row[7]} ${row[8]}")
                    append("\r\n")
                }
                append(":62F:${if (net<0) "D" else "C"}$end${a.currency}${abs(net).decimal(a.currency)}\r\n")
            }.toByteArray()
        }
        return GeneratedFile(name,bytes,items,ids)
    }

    fun compare(sample: GeneratedFile, state: Ledger,a: Account,today: Long,reader: PdfTextReader?=null): Compared {
        val blank=state.copy(transactions=emptyList(),balances=emptyList(),splits=emptyList(),transfers=emptyList(),
            occurrences=emptyList(),sessions=emptyList(),undo=null)
        val table=StatementFiles.read(sample.name,sample.data,reader)
        val p=StatementImporter(blank).parse(table,a)
        val first=Reconciler.import(blank,listOf(p),a,today)
        val second=Reconciler.import(first.ledger,listOf(p),a,today)
        val byReference=first.added.associateBy { it.externalId }
        val checks=sample.expected.mapIndexed { i,item ->
            val found=byReference[digest(sample.reference[i])]
            val details=buildList {
                if (found==null) add("Не найдено") else {
                    if (found.day!=item.day) add("Дата")
                    if (item.amount!=found.amount || item.currency!=found.currency) add("Списание")
                    if (table.format!="MT940") {
                        if (item.minute!=found.minute) add("Время")
                        if (item.originalAmount!=null && (found.originalAmount!=item.originalAmount ||
                                found.originalCurrency!=item.originalCurrency)) add("Покупка")
                        if (table.format!="PDF" && item.merchant!=found.merchant) add("Продавец")
                    }
                }
            }
            InputCheck(item,found,details.joinToString().ifEmpty { "Совпадает" },details.isEmpty())
        }
        val part=sample.expected.size/3
        val overlap=if (part<1) null else {
            val mode=Format.entries.single { it.extension==sample.name.substringAfterLast('.') }
            val one=generate(sample.expected.dropLast(part),a,mode,table.separator ?: ';')
            val two=generate(sample.expected.drop(part),a,mode,table.separator ?: ';')
            fun load(s: Ledger,f: GeneratedFile) = Reconciler.import(s,listOf(StatementImporter(s).parse(StatementFiles.read(f.name,f.data,reader),a)),a,today)
            load(load(blank,one).ledger,two)
        }
        return Compared(p,checks,first,second,overlap,sample.expected.size-2*part,part)
    }
    private fun escape(v: String) = v.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;")
    private fun workbook(rows: List<List<String>>): ByteArray {
        val out=ByteArrayOutputStream()
        val open="http://schemas.openxmlformats.org"
        val main="$open/spreadsheetml/2006/main"
        val office="$open/officeDocument/2006/relationships"
        val rel="$open/package/2006/relationships"
        val mime="application/vnd.openxmlformats-officedocument.spreadsheetml"
        ZipOutputStream(out).use { zip ->
            fun write(file: String,data: String) {
                zip.putNextEntry(ZipEntry(file).apply { time=946684800000L })
                zip.write(data.toByteArray())
                zip.closeEntry()
            }
            write("[Content_Types].xml","""<Types xmlns="$open/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="$mime.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="$mime.worksheet+xml"/></Types>""")
            write("_rels/.rels","""<Relationships xmlns="$rel"><Relationship Id="rId1" Type="$office/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            write("xl/workbook.xml","""<workbook xmlns="$main" xmlns:r="$office"><sheets><sheet name="Операции" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            write("xl/_rels/workbook.xml.rels","""<Relationships xmlns="$rel"><Relationship Id="rId1" Type="$office/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            write("xl/worksheets/sheet1.xml",buildString {
                append("""<worksheet xmlns="$main"><sheetData>""")
                rows.forEachIndexed { i,row ->
                    append("<row r=\"${i+1}\">")
                    row.forEachIndexed { n,value ->
                        append("""<c r="${'A'+n}${i+1}" t="inlineStr"><is><t>${escape(value)}</t></is></c>""")
                    }
                    append("</row>")
                }
                append("</sheetData></worksheet>")
            })
        }
        return out.toByteArray()
    }
    // A compact text-layer PDF fixture, using an ASCII subset of the built-in Courier font.
    private fun pdf(bank: String,rows: List<String>): ByteArray {
        fun ascii(value: String): String {
            val cy="абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
            val latin="abvgdeejzijklmnoprstufhccss_y_eua"
            return value.map { ch ->
                val i=cy.indexOf(ch.lowercaseChar())
                when {
                    i>=0 -> latin.getOrNull(i) ?: '_'
                    ch.code in 32..126 -> ch
                    else -> normalize(ch.toString()).firstOrNull { it.code in 32..126 } ?: '-'
                }
            }.joinToString("").replace("\\","\\\\").replace("(","\\(").replace(")","\\)")
        }
        val pages=rows.chunked(70)
        val objects=mutableListOf("<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Count ${pages.size} /Kids [${pages.indices.joinToString(" ") { "${it*2+4} 0 R" }}] >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>")
        for ((i,page) in pages.withIndex()) {
            val content=buildString {
                append("BT /F1 8 Tf 25 810 Td 11 TL (TEST - $bank) Tj T*\n")
                for (line in page) append("(${ascii(line)}) Tj T*\n")
                append("ET\n")
            }
            objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 1010 842] /Resources << /Font << /F1 3 0 R >> >> /Contents ${5+i*2} 0 R >>"
            objects += "<< /Length ${content.length} >>\nstream\n${content}endstream"
        }
        return buildString {
            append("%PDF-1.4\n")
            val offsets=objects.mapIndexed { i,s ->
                val offset=length
                append("${i+1} 0 obj\n$s\nendobj\n")
                offset
            }
            val ref=length
            append("xref\n0 ${objects.size+1}\n0000000000 65535 f \n")
            for (p in offsets) append(p.toString().padStart(10,'0')+" 00000 n \n")
            append("trailer\n<< /Size ${objects.size+1} /Root 1 0 R >>\nstartxref\n$ref\n%%EOF\n")
        }.toByteArray()
    }
}
