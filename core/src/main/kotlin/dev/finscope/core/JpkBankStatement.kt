package dev.finscope.core

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import kotlin.math.abs

/**
 * JPK_WB (1), the Polish bank-statement report. Only examine the statement section.
 * The taxpayer, address and account number are never copied to the file table.
 * NumerWiersza is a position in this report, not a persistent bank transaction ID.
 */
internal object JpkBankStatement {
    private val pko=Regex("""(?:PL)?\d{2}1020\d{20}""")
    private val meta=setOf("DataOd","DataDo","KodFormularza","DomyslnyKodWaluty","WariantFormularza")
    private val fields=setOf("NumerWiersza","DataOperacji","NazwaPodmiotu","OpisOperacji","KwotaOperacji","SaldoOperacji")
    private val totals=setOf("LiczbaWierszy","SumaObciazen","SumaUznan")

    fun parse(name: String,data: ByteArray): FileTable {
        val headers=mutableMapOf<String,String>()
        val rows=mutableListOf<List<String>>()
        var bankId: String?=null
        var sawAccount=false
        var previous: Long?=null
        var income=0L
        var expense=0L
        var previousDay: Long?=null
        var sequence=0

        fun currency()=headers["DomyslnyKodWaluty"]?.let(::currencyCode)
            ?: error("В JPK_WB нет валюты счёта")
        fun money(value: String?,code: String): Long = value?.let { minor(it,code) }
            ?: error("В JPK_WB неверная сумма или остаток")
        fun add(row: Map<String,String>) {
            require(rows.size<MAX_ROWS) { "Слишком много строк" }
            val n=++sequence
            require(row["NumerWiersza"]?.toIntOrNull()==n) { "В JPK_WB нарушена нумерация на строке $n" }
            val code=currency()
            val date=row["DataOperacji"].orEmpty()
            val day=parseDate(date) ?: error("В JPK_WB неверная дата строки $n")
            val from=parseDate(headers["DataOd"].orEmpty()) ?: error("В JPK_WB не задано начало периода")
            val to=parseDate(headers["DataDo"].orEmpty()) ?: error("В JPK_WB не задан конец периода")
            require(day in from..to && day >= (previousDay ?: from)) { "Проверьте даты JPK_WB в строке $n" }
            previousDay=day
            val start=previous ?: money(headers["SaldoPoczatkowe"],code)
            val end=money(row["SaldoOperacji"],code)
            val amount=money(row["KwotaOperacji"],code)
            val delta=Math.subtractExact(end,start)
            require(abs(delta)==abs(amount) && (amount>=0 || amount==delta)) {
                "Сумма и изменение остатка в JPK_WB не совпали в строке $n"
            }
            previous=end
            if(delta>=0L) income=Math.addExact(income,delta) else expense=Math.subtractExact(expense,delta)
            rows+=listOf(date,clean(row["NazwaPodmiotu"].orEmpty(),120),clean(row["OpisOperacji"].orEmpty()),
                if(delta>0L) delta.decimal(code) else "",if(delta<0L) (-delta).decimal(code) else "",
                code,end.decimal(code),delta.decimal(code))
        }

        sax(data,object: DefaultHandler() {
            private var depth=0
            private var parent=""
            private var field=""
            private val text=StringBuilder()
            private val row=mutableMapOf<String,String>()
            override fun startElement(uri: String,local: String,q: String,a: Attributes) {
                require(++depth<48) { "Слишком сложная структура JPK_WB" }
                if(depth==1) require(local=="JPK") { "Неизвестный документ JPK" }
                if(depth==2) {
                    parent=local
                    if(local=="WyciagWiersz") row.clear()
                }
                field=when {
                    depth==2 && local=="NumerRachunku" -> local
                    depth==3 && parent=="Naglowek" && local in meta -> local
                    depth==3 && parent=="Salda" && local in setOf("SaldoPoczatkowe","SaldoKoncowe") -> local
                    depth==3 && parent=="WyciagWiersz" && local in fields -> local
                    depth==3 && parent=="WyciagCtrl" && local in totals -> local
                    else -> ""
                }
                text.setLength(0)
            }
            override fun characters(ch: CharArray,start: Int,len: Int) {
                if(field.isEmpty()) return
                require(text.length+len<=32_768) { "Слишком длинное поле JPK_WB" }
                text.append(ch,start,len)
            }
            override fun endElement(uri: String,local: String,q: String) {
                if(field.isNotEmpty() && local==field) {
                    val value=text.toString().trim()
                    if(field=="NumerRachunku") {
                        require(!sawAccount) { "В JPK_WB обнаружено несколько счетов" }
                        sawAccount=true
                        if (pko.matches(value.filterNot { it.isWhitespace() })) bankId=PKO
                    } else {
                        val target=if(parent=="WyciagWiersz") row else headers
                        require(target.put(field,value)==null) { "Повторяющееся поле в JPK_WB" }
                    }
                }
                if(depth==2 && local=="WyciagWiersz") add(row)
                field=""
                depth--
            }
        })
        require(headers["KodFormularza"]=="JPK_WB" && headers["WariantFormularza"]=="1") {
            "Поддерживается только банковский отчёт JPK_WB версии 1"
        }
        require(rows.isNotEmpty()) { "В отчёте JPK_WB нет движений" }
        val code=currency()
        require(previous==money(headers["SaldoKoncowe"],code)) { "Конечный остаток JPK_WB не совпал" }
        require(rows.size==headers["LiczbaWierszy"]?.toIntOrNull() &&
            expense==abs(money(headers["SumaObciazen"],code)) && income==money(headers["SumaUznan"],code)) {
            "Число строк или обороты JPK_WB не совпали с контрольной суммой"
        }
        return FileTable(name,"XML · JPK_WB",listOf("date","merchant","description","credit","debit",
            "currency","balance","amount"),rows,bankId,startLine=1,opening=headers["SaldoPoczatkowe"],
            closing=headers["SaldoKoncowe"],periodFrom=parseDate(headers.getValue("DataOd")),
            periodTo=parseDate(headers.getValue("DataDo")),accountCode=code,expectedIncome=income,expectedExpense=expense)
    }
}
