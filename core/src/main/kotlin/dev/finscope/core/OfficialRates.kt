package dev.finscope.core

import kotlinx.serialization.json.*
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

data class RateSeries(val id: Int,val code: String,val scale: Int,val first: Long,val last: Long)
private fun JsonObject.field(name: String)=this[name]?.jsonPrimitive?.contentOrNull
private fun JsonObject.date(name: String)=field(name)?.take(10)?.let(::parseDate)
private fun JsonObject.price(name: String)=field(name)?.toBigDecimalOrNull()
    ?.takeIf { it.signum()>0 && it.precision()<=20 && it.scale() in -4..14 }?.toPlainString()

object OfficialRates {
    fun nbrbSeries(data: String,needed: Set<String>): List<RateSeries> =
        json.parseToJsonElement(data).jsonArray.mapNotNull {
            val item=it.jsonObject
            val code=item.field("Cur_Abbreviation")?.takeIf { it in needed && it!="BYN" } ?: return@mapNotNull null
            val id=item.field("Cur_ID")?.toIntOrNull() ?: return@mapNotNull null
            val scale=item.field("Cur_Scale")?.toIntOrNull()?.takeIf { it>0 } ?: return@mapNotNull null
            val start=item.date("Cur_DateStart") ?: return@mapNotNull null
            RateSeries(id,code,scale,start,item.date("Cur_DateEnd") ?: 84370L)
        }
    fun nbrb(data: String,needed: Set<String>,series: RateSeries?=null): List<ExchangeRate> =
        json.parseToJsonElement(data).jsonArray.mapNotNull {
            val item=it.jsonObject
            if (series!=null && item.field("Cur_ID")?.toIntOrNull()!=series.id) return@mapNotNull null
            val code=series?.code ?: item.field("Cur_Abbreviation") ?: return@mapNotNull null
            if (code !in needed || code=="BYN") return@mapNotNull null
            val day=item.date("Date") ?: return@mapNotNull null
            if (day<16983L || series!=null && day !in series.first..series.last) return@mapNotNull null // BYN since July 2016
            val price=item.price("Cur_OfficialRate") ?: return@mapNotNull null
            val scale=series?.scale ?: item.field("Cur_Scale")?.toIntOrNull()?.takeIf { it>0 } ?: return@mapNotNull null
            ExchangeRate(code,"BYN",day,price,scale,"НБРБ")
        }
    fun nbp(data: String,needed: Set<String>): List<ExchangeRate> =
        json.parseToJsonElement(data).jsonArray.flatMap { entry ->
            val t=entry.jsonObject
            val day=t.date("effectiveDate") ?: return@flatMap emptyList()
            t["rates"]?.jsonArray.orEmpty().mapNotNull {
                val r=it.jsonObject
                val code=r.field("code")?.takeIf { it in needed && it!="PLN" } ?: return@mapNotNull null
                ExchangeRate(code,"PLN",day,r.price("mid") ?: return@mapNotNull null,source="NBP")
            }
        }
    fun ecb(data: ByteArray,needed: Set<String>,from: Long,to: Long): List<ExchangeRate> {
        val result=mutableListOf<ExchangeRate>()
        sax(data,object : DefaultHandler() {
            private var day=-1000000L
            override fun startElement(uri: String,local: String,q: String,a: Attributes) {
                if (local!="Cube") return
                a.getValue("time")?.let { day=parseDate(it) ?: -1000000L }
                if (day !in from..to) return
                val code=a.getValue("currency")?.takeIf { it in needed && it!="EUR" } ?: return
                val rate=a.getValue("rate")?.toBigDecimalOrNull()?.takeIf { it.signum()>0 && it.scale() in -4..14 } ?: return
                result+=ExchangeRate("EUR",code,day,rate.toPlainString(),source="ЕЦБ")
            }
        })
        return result
    }
}
fun Ledger.usedCurrencies(): Set<String> = buildSet {
    addAll(displayCurrencies)
    accounts.forEach { add(it.currency) }
    transactions.forEach { add(it.currency); add(it.originalCurrency) }
    goals.forEach { add(it.currency) }
    budgets.forEach { add(it.currency) }
    recurring.forEach { add(it.currency) }
    add(settings.planCurrency)
}
