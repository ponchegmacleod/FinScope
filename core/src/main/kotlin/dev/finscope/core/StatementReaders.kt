package dev.finscope.core

import java.nio.charset.StandardCharsets

fun interface PdfTextReader {
    fun read(bytes: ByteArray): String
    fun table(name: String,bytes: ByteArray): FileTable = PdfStatementParser.parse(name,read(bytes))
}
object StatementFiles {
    fun read(name: String, data: ByteArray, pdf: PdfTextReader? = null, delimiter: Char? = null): FileTable {
        require(data.isNotEmpty() && data.size <= MAX_FILE_SIZE) { "Файл пуст или больше 24 МБ" }
        val head = String(data,0,minOf(1024,data.size),StandardCharsets.ISO_8859_1)
        val table = when {
            head.contains("%PDF-") -> requireNotNull(pdf) { "Модуль извлечения текста PDF недоступен" }.table(name,data)
            head.startsWith("PK\u0003\u0004") -> GenericXlsxParser.parse(name,data)
            name.endsWith(".xls",true) -> error("Откройте XLS в редакторе и сохраните как XLSX или CSV")
            else -> {
                val text = decodeText(data).trimStart()
                require('\u0000' !in text) { "Неизвестный двоичный формат" }
                when {
                    text.startsWith('<') && "JPK_WB" in text.take(8192) -> JpkBankStatement.parse(name,data)
                    text.startsWith('<') -> GenericXmlParser.parse(name,data)
                    ":61:" in text && (":20:" in text || ":60F:" in text) -> Mt940Parser.parse(name,text)
                    name.endsWith(".pdf",true) || name.endsWith(".xlsx",true) -> error("Повреждён заголовок документа")
                    else -> GenericCsvParser.parse(name,text,delimiter)
                }
            }
        }
        return table.copy(hash=sha256(data),name=clean(name,140))
    }
}
object PdfStatementParser {
    private val date = Regex("""^(\d{4}[-./]\d{1,2}[-./]\d{1,2}|\d{1,2}[./-]\d{1,2}[./-]\d{4})(?:\s+(\d{1,2}:\d\d(?::\d\d)?))?\s+(.+)$""")
    private val pair = Regex("""(?<![\d.,])([+\-−]?\s*(?:\d{1,3}(?:[ \u00a0]\d{3})+|\d+)[,.]\d{2,3})(?:\s*([A-Z]{3}|zł|€|₽|\$))?(?=\s|$)""")
    private val separators = Regex("""^[\s|;:_\-]+$""")
    private val skip = Regex("""(?i)^(?:strona|page|страница|дата|date |data operacji|wyciąg|выписка|iban|остаток|итого|saldo|razem|total|беларусбанк|pko bank)\b""")
    fun parse(name: String,text: String): FileTable {
        require(text.isNotBlank()) { "В PDF нет читаемого текста. Выберите текстовую выписку или CSV" }
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
        val delimited = lines.filter { it.count { c -> c == ';' } >= 2 || it.count { c -> c == '|' } >= 2 }
        if (delimited.size >= 2) {
            val table = GenericCsvParser.parse(name,delimited.joinToString("\n"))
            if (Field.DATE in mapColumns(table.header)) return table.copy(format="PDF",bank=bank(name,text) ?: table.bank)
        }
        val rows = mutableListOf<MutableList<String>>()
        val warnings = mutableListOf<String>()
        var opening: String? = null
        var closing: String? = null
        for ((n,line) in lines.withIndex()) {
            val match = date.matchEntire(line)
            if (match == null) {
                val norm = normalize(line.take(80))
                when {
                    listOf("saldo poczatkowe","входящии остаток","начальныи остаток","opening balance").any { norm.startsWith(it) } ->
                        opening = pair.find(line)?.groupValues?.get(1)
                    listOf("saldo koncowe","исходящии остаток","конечныи остаток","closing balance").any { norm.startsWith(it) } ->
                        closing = pair.find(line)?.groupValues?.get(1)
                    !skip.containsMatchIn(line) && rows.isNotEmpty() && !separators.matches(line) && line.any(Char::isLetter) ->
                        rows.last()[3] = clean(rows.last()[3] + " " + line)
                }
                continue
            }
            val (day, time, rest) = match.destructured
            val body = date.matchEntire(rest)?.groupValues?.get(3) ?: rest
            val amounts = pair.findAll(body).toList()
            if (amounts.size !in 1..2) {
                if (warnings.size < 100) warnings += "Строка ${n+1} · проверьте суммы в PDF"
                continue
            }
            val first = amounts.first()
            val currency = first.groupValues[2].takeIf { currencyCode(it) != null }.orEmpty()
            val title = body.substring(0, first.range.first).trim().ifBlank { body.substring(first.range.last+1).trim() }
            val value = first.groupValues[1].trim()
            val sign = if (isDebit(normalize(title)) && !value.startsWith("-") && !value.startsWith("−")) "-" else ""
            rows.add(mutableListOf(day,time,title,"",sign + value,currency,amounts.getOrNull(1)?.groupValues?.get(1).orEmpty(),title))
        }
        require(rows.isNotEmpty()) { "Не удалось выделить строки PDF. Используйте CSV, XLSX или другой текстовый отчёт" }
        return FileTable(name,"PDF",listOf("date","time","merchant","description","amount","currency","balance","type"),
            rows,bank(name,text),opening=opening,closing=closing,issues=warnings)
    }
    private fun bank(name: String, text: String) = parsers.firstOrNull { it.accepts(normalize(name+" "+text.take(1000))) }?.bank
}
object Mt940Parser {
    private val balance = Regex(""":(60|62)[FM]:([CD])(\d{6})([A-Z]{3})([\d.,]+)""")
    private val tx = Regex(""":61:(\d{6})(?:\d{4})?(R?[CD])[A-Z]?([\d.,]+)[A-Z][A-Z0-9]{3}(.*)""")
    fun parse(name: String,text: String): FileTable {
        var code = ""
        var start: String? = null
        var end: String? = null
        val rows = mutableListOf<MutableList<String>>()
        val errors = mutableListOf<String>()
        var description = false
        for ((i,raw) in text.lines().withIndex()) {
            val l = raw.trim()
            val bal = balance.find(l)
            if (bal != null) {
                val amt = (if (bal.groupValues[2] == "D") "-" else "") + bal.groupValues[5]
                val currency = bal.groupValues[4]
                require(code.isEmpty() || code == currency) { "Импортируйте каждый валютный счёт отдельно" }
                code = currency
                if (bal.groupValues[1] == "60") { if (start == null) start = amt } else end = amt
                description = false
            } else if (l.startsWith(":61:")) {
                description = false
                val m = tx.find(l)
                if (m == null) { errors += "Строка ${i+1} · не разобрано поле MT940"; continue }
                val (day,side,amount,ref) = m.destructured
                val id = ref.substringAfter("//","").trim().takeUnless { it == "NONREF" }.orEmpty()
                rows += mutableListOf("20$day", (if (side == "D" || side == "RC") "-" else "")+amount,code,"",id,
                    if (side.startsWith('R')) "reversal" else "")
            } else if (l.startsWith(":86:") && rows.isNotEmpty()) {
                description = true
                rows.last()[3] = l.drop(4)
            } else if (l.startsWith(':')) description = false
            else if (description && l.isNotBlank() && l != "-}") rows.last()[3] += " $l"
        }
        require(rows.isNotEmpty()) { "В MT940 нет проводок" }
        return FileTable(name,"MT940",listOf("date","amount","currency","description","id","type"),rows,
            parsers.firstOrNull { it.accepts(normalize(name+" "+text.take(256))) }?.bank,opening=start,closing=end,issues=errors)
    }
}
