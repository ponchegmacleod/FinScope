package dev.finscope.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** Coordinates use PDF points from the top left. Order is the natural content-stream order. */
data class Glyph(val x: Float,val y: Float,val width: Float,val text: String)
data class GlyphPage(val width: Float,val glyphs: List<Glyph>)
object BelarusbankPdf {
    private val borders=floatArrayOf(84.3f,135.2f,180f,298f,363.1f,396.7f,431.3f,475.1f,518.9f,562.6f)
    private val date=Regex("""\d{2}\.\d{2}\.\d{4}""")
    private val time=Regex("""\d{2}:\d{2}""")
    private val amount="""([+−-]?\d[\d \u00a0]*[.,]\d{2})"""
    private val header=listOf("date","time","booking","merchant","description","originalcurrency","type",
        "originalamount","currency","amount","balance","mcc","last4")
    private fun text(chars: List<Glyph>)=buildString {
        var last: Glyph?=null
        for (c in chars) {
            val p=last
            if (p!=null && (abs(c.y-p.y)>2f || c.x-p.x-p.width>1.45f)) append(' ')
            append(c.text)
            last=c
        }
    }.replace(Regex("""[\s\p{Z}]+""")," ").trim()

    fun recognize(name: String,pages: List<GlyphPage>): FileTable? {
        val page=pages.firstOrNull() ?: return null
        if (page.width !in 540f..650f) return null
        val top=page.glyphs.filter { it.y<page.width*0.75f }.groupBy { it.y.roundToInt() }
            .toSortedMap().values.joinToString("\n") { text(it.sortedBy(Glyph::x)) }
            .lowercase().replace('ё','е')
        if ("выписка по счету" !in top || "остаток на начало периода" !in top ||
            "остаток на конец периода" !in top || "наименование операции" !in top) return null
        fun field(label: String,pattern: String)=Regex("""$label\s*:?\s*$pattern""").find(top)?.groupValues?.get(1)
        val code=field("валюта счета","([a-z]{3})")?.uppercase()?.let(::currencyCode)
            ?: error("Не определена валюта счёта в PDF Беларусбанка")
        val period=Regex("""за период\s*(\d{2}\.\d{2}\.\d{4})\s*[-–—]\s*(\d{2}\.\d{2}\.\d{4})""").find(top)
        val opening=field("остаток на начало периода",amount)
        val closing=field("остаток на конец периода",amount)
        val expectedIncome=field("зачислено за период",amount)?.let { minor(it,code) }
        val expectedExpense=field("сумма расходных операций за период",amount)?.let { minor(it,code) }
        val rows=mutableListOf<List<String>>()
        val issues=mutableListOf<String>()
        for ((pi,p) in pages.withIndex()) {
            val scale=p.width/595f
            val headerY=p.glyphs.filter { it.x/scale in 181f..297f }.groupBy { it.y.roundToInt() }.entries
                .firstOrNull { (_,line) -> text(line.sortedBy(Glyph::x)).lowercase().contains("наименование операции") }?.key
                ?: error("Страница ${pi+1}. Заголовок таблицы Беларусбанка не распознан")
            // The bank outputs one cell at a time, in row order, including multi-line fields.
            // Card or MCC may be absent. Start a new record after the monetary columns wrap.
            var columns=Array(11) { mutableListOf<Glyph>() }
            var last=-1
            fun flush() {
                if (columns.all { it.isEmpty() }) return
                val cells=columns.map(::text)
                columns=Array(11) { mutableListOf() }
                val purchase=date.find(cells[1])?.value
                val booked=date.find(cells[2])?.value
                val direction=cells[6].lowercase()
                if (purchase==null && booked==null && direction !in setOf("приход","расход")) return
                val whenUsed=time.find(cells[1])?.value.orEmpty()
                val originalCode=cells[5].uppercase().replace(" ","")
                if (direction !in setOf("приход","расход") || purchase==null || booked==null ||
                    currencyCode(originalCode)==null || minor(cells[8],code)==null) {
                    if (issues.size<100) issues += "Страница ${pi+1} · не удалось разобрать движение ${rows.size+1}"
                    return
                }
                val description=clean(cells[3])
                val location=clean(cells[4])
                val fee=isFee(description)
                val transfer=normalize(description).startsWith("перевод")
                val merchant=when {
                    fee || transfer || location.isBlank() -> description
                    else -> location.substringBefore('/').trim().ifBlank { location }
                }
                val note=if (location.isBlank()) description else "$description · $location"
                val card=cells[0].filter(Char::isDigit).takeLast(4).takeIf { it.length==4 }.orEmpty()
                val rawOriginal=cells[7].takeUnless { minor(it,originalCode)==0L && minor(cells[8],code)!=0L }.orEmpty()
                rows+=listOf(purchase,whenUsed,booked,merchant,note,originalCode,direction,rawOriginal,code,cells[8],
                    cells[9],cells[10].filter(Char::isDigit).take(4),card)
                require(rows.size<=MAX_ROWS)
            }
            for (g in p.glyphs) {
                if (g.y<=headerY+19f*scale || g.text.isBlank()) continue
                val x=(g.x+g.width/2)/scale
                val col=borders.indexOfFirst { x<it }.let { if (it<0) 10 else it }
                if (col<=2 && last>=7) flush()
                columns[col]+=g
                last=col
            }
            flush()
        }
        require(rows.isNotEmpty()) { "В таблице Беларусбанка не удалось прочитать проводки" }
        return FileTable(name,"PDF",header,rows,BB,startLine=1,opening=opening,closing=closing,
            issues=issues,periodFrom=period?.groupValues?.get(1)?.let(::parseDate),
            periodTo=period?.groupValues?.get(2)?.let(::parseDate),accountCode=code,
            expectedIncome=expectedIncome,expectedExpense=expectedExpense)
    }
}
