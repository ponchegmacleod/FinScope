package dev.finscope.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.security.MessageDigest
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

const val MAX_FILE_SIZE = 24 * 1024 * 1024
const val MAX_ROWS = 150_000
fun sha256(bytes: ByteArray): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = "0123456789abcdef"
    return buildString(hash.size * 2) {
        for (byte in hash) {
            val b = byte.toInt() and 255
            append(hex[b ushr 4])
            append(hex[b and 15])
        }
    }
}
fun digest(text: String) = sha256(text.toByteArray())
data class FileTable(val name: String, val format: String, val header: List<String>, val rows: List<List<String>>,
                     val bank: String? = null, val hash: String = "", val startLine: Int = 2,
                     val opening: String? = null, val closing: String? = null, val issues: List<String> = emptyList(),
                     val separator: Char? = null, val periodFrom: Long? = null, val periodTo: Long? = null,
    val accountCode: String? = null, val expectedIncome: Long? = null, val expectedExpense: Long? = null) {
    val signature: String get() = header.joinToString("|") { normalize(it) }
}
interface BankStatementParser {
    val bank: String
    fun accepts(sample: String): Boolean
    fun columns(headers: List<String>): Map<Field,Int>
}
object BelarusbankStatementParser: BankStatementParser {
    override val bank = BB
    override fun accepts(sample: String) = listOf("беларусбанк","belarusbank","беларусбанка","беларусбанкa","беларусбанк оао","аат ашчадны банк").any { it in sample }
    override fun columns(headers: List<String>) = mapColumns(headers, mapOf(
        Field.AMOUNT to listOf("сумма в валюте счета","сумма в валюте счёта","сумма по счету","сумма операции в валюте счета"),
        Field.ORIGINAL to listOf("сумма в валюте операции","сумма операции в оригинальной валюте"),
        Field.MERCHANT to listOf("место совершения операции","наименование организации","наименование торговой точки"),
        Field.DESCRIPTION to listOf("содержание операции","описание транзакции","назначение операции")
    ))
}
object PkoBankStatementParser: BankStatementParser {
    override val bank = PKO
    override fun accepts(sample: String) = listOf("pko bp","pko bank","ipko","pkobp","powszechna kasa").any { it in sample } ||
        ("data operacji" in sample && "data waluty" in sample && "saldo po transakcji" in sample)
    override fun columns(headers: List<String>) = mapColumns(headers, mapOf(
        Field.DATE to listOf("data operacji","data wykonania"), Field.BOOKING to listOf("data waluty","data księgowania"),
        Field.MERCHANT to listOf("nazwa odbiorcy","nazwa nadawcy","odbiorca nadawca","kontrahent"),
        Field.DESCRIPTION to listOf("opis transakcji","opis operacji","tytuł","szczegóły transakcji"),
        Field.BALANCE to listOf("saldo po transakcji","saldo po operacji")
    ))
}
val parsers = listOf(PkoBankStatementParser, BelarusbankStatementParser)
private val labelAmount = Regex("""[+\-−]?\s*\d[\d \u00a0]*(?:[.,]\d{1,4})?""")
private val openingLabels = listOf("начальныи остаток","входящии остаток","saldo poczatkowe","opening balance","пачатковы астатак")
private val endLabels = listOf("конечныи остаток","исходящии остаток","saldo koncowe","closing balance","канчатковы астатак")

fun makeTable(name: String, format: String, source: List<List<String>>, extra: List<String> = emptyList(), delimiter: Char? = null): FileTable {
    require(source.isNotEmpty()) { "В файле нет строк" }
    require(source.size <= MAX_ROWS + 64) { "В одном файле допускается до $MAX_ROWS строк" }
    val sample = normalize(name + " " + source.take(12).joinToString(" ") { it.take(30).joinToString(" ").take(600) })
    val bank = parsers.firstOrNull { it.accepts(sample) }?.bank
    val candidates = source.take(35).mapIndexed { i, cells ->
        val f = mapColumns(cells)
        i to (f.size + (if (Field.DATE in f) 4 else 0) + (if (Field.AMOUNT in f || Field.INCOME in f || Field.OUTCOME in f) 3 else 0))
    }
    val idx = candidates.maxByOrNull { it.second }?.takeIf { it.second >= 4 }?.first ?:
        source.indexOfFirst { it.size >= 2 }.coerceAtLeast(0)
    val noHeader = source[idx].take(4).any { parseDate(it) != null }
    val first = idx + if (noHeader) 0 else 1
    val header = if (noHeader) source[idx].indices.map { "Столбец ${it + 1}" } else source[idx].map { it.trim().take(128) }
    require(header.size in 2..128) { "Проверьте разделитель или формат таблицы" }
    var start: String? = null
    var end: String? = null
    val rows = mutableListOf<List<String>>()
    for ((i, row) in source.withIndex()) {
        val key = normalize(row.firstOrNull().orEmpty().take(128))
        when {
            openingLabels.any { key.startsWith(it) } -> start = labelAmount.findAll(row.joinToString(" ")).lastOrNull()?.value?.trim()
            endLabels.any { key.startsWith(it) } -> end = labelAmount.findAll(row.joinToString(" ")).lastOrNull()?.value?.trim()
            i >= first && row.any { it.isNotBlank() } && row != header -> rows += row
        }
    }
    return FileTable(name,format,header,rows,bank,startLine=first+1,opening=start,closing=end,issues=extra,separator=delimiter)
}
fun decodeText(bytes: ByteArray): String {
    val bom = bytes.take(3).map { it.toInt() and 255 }
    val encoding = when {
        bom.take(2) == listOf(255,254) -> "UTF-16LE"
        bom.take(2) == listOf(254,255) -> "UTF-16BE"
        bytes.size > 4 && bytes[1] == 0.toByte() && bytes[3] == 0.toByte() -> "UTF-16LE"
        else -> null
    }
    if (encoding != null) return bytes.toString(Charset.forName(encoding)).removePrefix("\uFEFF")
    runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }
        .getOrNull()?.let { return it.removePrefix("\uFEFF") }
    val cp = listOf("windows-1251", "windows-1250", "ISO-8859-2", "IBM866")
    val best = cp.mapNotNull { name ->
        val sample = runCatching { String(bytes, 0, minOf(8192,bytes.size),Charset.forName(name)) }.getOrNull() ?: return@mapNotNull null
        val s = normalize(sample)
        val keywords = listOf("дата","валюта","сумм","аперацы","счет","магаз","описан","расход","прыход","tytul","platnosc","kwota","zlot","opis","odbiorc","ksieg","operac","obciaz","nazw","wartosc")
        val score = keywords.count { it in s } * 100 + Regex("[а-яі]{3,}").findAll(s).take(30).count() +
            sample.lowercase().count { it in "ąćęłńóśźż" }.coerceAtMost(25) - sample.count { it in "�╣░│┬┐└" }
        name to score
    }.maxByOrNull { it.second }?.first ?: "windows-1251"
    return bytes.toString(Charset.forName(best))
}
object GenericCsvParser {
    fun parse(name: String, text: String, delimiter: Char? = null): FileTable {
        val lines = text.lineSequence().filter { it.isNotBlank() }.take(18).toList()
        val declared = lines.firstOrNull()?.takeIf { it.startsWith("sep=",true) }?.getOrNull(4)
        val sep = delimiter ?: declared ?: listOf(';','\t','|',',').maxBy { c ->
            val counts = lines.map { it.count { ch -> ch == c } }.filter { it > 0 }
            val mode = counts.groupingBy { it }.eachCount().maxByOrNull { it.value }
            (mode?.value ?: 0) * 100 + (mode?.key ?: 0).coerceAtMost(50) + (if (lines.any { it.count { x -> x == c } >= 2 && it.any(Char::isLetter) && !it.any(Char::isDigit) }) 200 else 0)
        }
        val rows = mutableListOf<List<String>>()
        var cells = mutableListOf<String>()
        val word = StringBuilder()
        var quoted = false
        var i = 0
        fun cell() {
            require(cells.size < 128) { "Слишком много столбцов" }
            cells.add(word.toString().trim())
            word.setLength(0)
        }
        fun line() {
            cell()
            if (cells.any { it.isNotBlank() }) rows.add(cells)
            cells = mutableListOf()
            require(rows.size <= MAX_ROWS + 64) { "Слишком много строк" }
        }
        while (i < text.length) {
            val ch = text[i++]
            when {
                ch == '"' && quoted && text.getOrNull(i) == '"' -> { word.append('"'); i++ }
                ch == '"' && (quoted || word.isBlank()) -> quoted = !quoted
                quoted -> word.append(ch)
                ch == sep -> cell()
                ch == '\n' -> line()
                ch == '\r' -> { line(); if (text.getOrNull(i) == '\n') i++ }
                else -> word.append(ch)
            }
            require(word.length <= 64000) { "Ячейка слишком длинная. Проверьте кавычки" }
        }
        if (!quoted && (word.isNotEmpty() || cells.isNotEmpty())) line()
        val errors = if (quoted) listOf("Последняя строка пропущена из-за незакрытой кавычки") else emptyList()
        return makeTable(name, "CSV", rows, errors, sep)
    }
}
internal fun sax(bytes: ByteArray, handler: DefaultHandler) {
    // Drop DTD-bearing documents even where platform parsers don't support all feature flags.
    val input = decodeText(bytes)
    require(!input.contains("<!DOCTYPE", true) && !input.contains("<!ENTITY", true)) { "XML с внешними сущностями не поддерживается" }
    val factory = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        isValidating = false
        for (f in listOf("external-general-entities", "external-parameter-entities")) {
            runCatching { setFeature("http://xml.org/sax/features/$f", false) }
        }
    }
    val reader = factory.newSAXParser().xmlReader
    reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> throw org.xml.sax.SAXException("Внешние ссылки запрещены") }
    reader.contentHandler = handler
    reader.errorHandler = handler
    reader.parse(InputSource(input.reader()))
}
object GenericXlsxParser {
    fun parse(name: String, bytes: ByteArray): FileTable {
        val parts = linkedMapOf<String,ByteArray>()
        var size = 0
        var entries = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++entries <= 2048) { "Слишком много объектов XLSX" }
                val save = entry.name == "xl/sharedStrings.xml" || entry.name.matches(Regex("""xl/worksheets/sheet\d+\.xml"""))
                val buf = ByteArray(16384)
                val out = ByteArrayOutputStream()
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    size += n
                    require(size <= 72 * 1024 * 1024) { "Слишком большой объём распакованных данных" }
                    if (save) out.write(buf,0,n)
                }
                if (save) parts[entry.name] = out.toByteArray()
            }
        }
        val strings = mutableListOf<String>()
        parts.remove("xl/sharedStrings.xml")?.let { data ->
            sax(data,object : DefaultHandler() {
                val word = StringBuilder()
                var inside = false
                override fun startElement(uri: String, local: String, q: String, attrs: Attributes) {
                    if (local == "si") word.setLength(0)
                    if (local == "t") inside = true
                }
                override fun characters(ch: CharArray,start: Int,len: Int) { if (inside) word.append(ch,start,len) }
                override fun endElement(uri: String,local: String,q: String) {
                    if (local == "t") inside = false
                    if (local == "si") { require(strings.size < 600_000); strings += word.toString() }
                }
            })
        }
        require(parts.isNotEmpty()) { "Нет листов XLSX" }
        val tables = parts.toSortedMap().mapNotNull { (_, data) ->
            val rows = mutableListOf<List<String>>()
            sax(data, object: DefaultHandler() {
                var cells = mutableListOf<String>()
                var index = -1
                var type = ""
                var read = false
                val value = StringBuilder()
                override fun startElement(uri: String,local: String,q: String,a: Attributes) {
                    when(local) {
                        "row" -> { cells = mutableListOf(); index = -1 }
                        "c" -> {
                            type = a.getValue("t") ?: ""
                            val col = a.getValue("r")?.takeWhile(Char::isLetter).orEmpty().uppercase()
                            index = if (col.isEmpty()) index + 1 else col.fold(0) { n,c -> n*26 + (c - 'A') + 1 } - 1
                            value.setLength(0)
                        }
                        "v","t" -> read = true
                    }
                }
                override fun characters(ch: CharArray,start: Int,len: Int) { if (read) value.append(ch,start,len) }
                override fun endElement(uri: String,local: String,q: String) {
                    when(local) {
                        "v","t" -> read = false
                        "c" -> if (index in 0..127) {
                            while (cells.size <= index) cells += ""
                            cells[index] = if (type == "s") strings.getOrNull(value.toString().toIntOrNull() ?: -1).orEmpty() else value.toString()
                        }
                        "row" -> {
                            require(rows.size <= MAX_ROWS) { "Слишком много строк" }
                            if (cells.any { it.isNotBlank() }) rows += cells
                        }
                    }
                }
            })
            if (rows.none { it.size > 1 }) null else makeTable(name,"XLSX",rows)
        }
        val table = tables.maxByOrNull { mapColumns(it.header).size } ?: error("Нет таблицы операций в XLSX")
        val matching = tables.filter { it.signature == table.signature }
        return table.copy(rows = matching.flatMap { it.rows },
            issues = if (tables.size > matching.size) listOf("Листы с другими колонками пропущены") else emptyList())
    }
}
object GenericXmlParser {
    fun parse(name: String,bytes: ByteArray): FileTable {
        val keys = linkedSetOf<String>()
        val rows = mutableListOf<Map<String,String>>()
        val rowNames = setOf("transaction","operation","row","entry","payment","record","ntry","operacja","операция","транзакция","item","ruch")
        sax(bytes,object: DefaultHandler() {
            var depth = 0
            var startDepth = 0
            var item = linkedMapOf<String,String>()
            val path = mutableListOf<String>()
            val word = StringBuilder()
            override fun startElement(uri: String,local: String,q: String,a: Attributes) {
                require(++depth < 48) { "Слишком сложная структура XML" }
                path += local.lowercase()
                word.setLength(0)
                if (startDepth == 0 && local.lowercase() in rowNames) {
                    startDepth = depth
                    item = linkedMapOf()
                    for (i in 0 until minOf(a.length,128)) item[a.getLocalName(i)] = a.getValue(i)
                }
                if (startDepth > 0 && local.equals("amt",true) && a.getValue("Ccy") != null)
                    item.putIfAbsent("currency",a.getValue("Ccy"))
            }
            override fun characters(ch: CharArray,start: Int,len: Int) { if (startDepth > 0 && word.length < 64000) word.append(ch,start,len) }
            override fun endElement(uri: String,local: String,q: String) {
                val value = word.toString().trim()
                if (startDepth > 0 && value.isNotBlank() && item.size < 128) {
                    val key = when (val v = local.lowercase()) {
                        "dt","dttm" -> if ("valdt" in path) "booking" else "date"
                        "amt" -> "amount"
                        "cdtdbtind" -> "type"
                        "ustrd","addtlntryinf" -> "description"
                        "nm" -> "merchant"
                        "acctsvcrref","ntryref" -> "id"
                        else -> v
                    }
                    item.putIfAbsent(key, value)
                }
                if (depth == startDepth) {
                    require(rows.size < MAX_ROWS) { "Слишком много строк" }
                    if (item.isNotEmpty()) { keys.addAll(item.keys); require(keys.size <= 128); rows += item }
                    startDepth = 0
                }
                depth--
                path.removeAt(path.lastIndex)
                word.setLength(0)
            }
        })
        require(rows.isNotEmpty()) { "В XML не найдены элементы операций" }
        return makeTable(name,"XML",listOf(keys.toList())+rows.map { row -> keys.map { row[it].orEmpty() } })
    }
}
