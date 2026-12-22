package dev.finscope.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.finscope.*
import dev.finscope.core.*
import dev.finscope.data.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*


import java.math.RoundingMode

fun Quote.shortPrice()=factor.setScale(8,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.',',')
@Composable fun RatesPage() {
    val b=book
    val l=b.data
    val ui=nav
    val model=vm
    val syncing by model.repo.syncing.collectAsStateWithLifecycle()
    var day by remember { mutableLongStateOf(b.today) }
    var base by remember { mutableStateOf("PLN") }
    val fx=b.analysis.rates
    val currencies=remember(l.transactions,l.accounts,l.rates) {
        (l.usedCurrencies()+l.rates.map { it.quote }+l.rates.map { it.base }).sorted()
    }
    var search by remember { mutableStateOf("USD") }
    val last=remember(l.rates) { l.rates.filter { it.source in listOf("Вручную","LAB") }.sortedByDescending { it.day } }
    ScrollPage("Курсы валют",actions={
        ActionIcon(Icons.Outlined.Add,"Ввести курс",color=c.mint,filled=true) { ui.show { RateEditor(defaultDay=day) } }
    }) {
        CardBox {
            Head("Справочные курсы")
            Gap(6)
            Hint("НБРБ · NBP · ЕЦБ")
            Gap(5)
            Hint(l.settings.rateUpdated?.let { "Обновление · ${it.formatted()}" } ?: "Загрузок ещё не было")
            if((Edition.lab || b.demo) && l.rates.any { it.source=="Тест" }) { Gap(8); Tag("Есть учебные курсы",color=c.amber) }
            Gap(14)
            MainButton(if(syncing)"Обновляем…" else "Загрузить курсы за весь период",Modifier.fillMaxWidth(),
                Icons.Outlined.CloudDownload,enabled=!syncing) { model.refresh() }
            Gap(10)
            Hint("Для конвертации используются коды валют и даты. История операций не покидает устройство. Сохранённые курсы работают офлайн.")
        }
        CardBox {
            DateButton("На дату",day) { day=it }
            Select("Показывать стоимость в",isoCodes,base,{ it }) { base=it }
            Select("Проверить другую валюту",isoCodes,search,{ it }) { search=it }
            for (code in (listOf(search)+currencies).distinct().filter { it!=base }) {
                val quote=fx.rate(code,base,day)
                ItemRow("1 $code",subtitle=quote?.let { "${it.day.dateLabel(true)} · ${it.source}\n${it.path}" } ?: "Курс не найден",
                    value=quote?.let { "${it.shortPrice()} $base" } ?: "Задать",valueColor=if(quote==null)c.amber else c.ink) {
                    ui.show { RateEditor(defaultDay=day,initialBase=code,initialQuote=base) }
                }
                Hair()
            }
            Gap(10)
            Hint("Курс выбирается на указанную дату или на последнюю доступную дату до неё. Фактическое списание банка приоритетнее оценки.")
        }
        if(last.isNotEmpty()) {
            Head("Свои значения")
            CardBox {
                for(rate in last.take(40)) ItemRow("${rate.nominal} ${rate.base}",subtitle=rate.day.formatted(),
                    value="${rate.value} ${rate.quote}",chevron=true) { ui.show { RateEditor(rate=rate,source=rate.source) } }
            }
        }
        MainButton("Ввести курс вручную",Modifier.fillMaxWidth(),Icons.Outlined.Edit,secondary=true) { ui.show { RateEditor(defaultDay=day) } }
    }
}

@Composable fun RateEditor(rate: ExchangeRate?=null,defaultDay: Long=book.today,initialBase: String="PLN",
                           initialQuote: String="BYN",source: String="Вручную") {
    val ui=nav
    val model=vm
    var from by remember { mutableStateOf(rate?.base ?: initialBase) }
    var to by remember { mutableStateOf(rate?.quote ?: initialQuote) }
    var day by remember { mutableLongStateOf(rate?.day ?: defaultDay) }
    var nominal by remember { mutableStateOf((rate?.nominal ?: 1).toString()) }
    var price by remember { mutableStateOf(rate?.value.orEmpty()) }
    val value=parseDecimal(price)
    val scale=nominal.toIntOrNull()
    Sheet("Курс валюты") {
        DateButton("Действует с",day) { day=it }
        Select("Валюта",isoCodes,from,{ it }) { from=it }
        FieldBox("Номинал · $from",nominal,keyboard=KeyboardType.Number,limit=8) { nominal=it.filter(Char::isDigit) }
        Select("Стоимость в валюте",isoCodes,to,{ it }) { to=it }
        AmountBox("Стоимость ${nominal.ifBlank { "…" }} $from в $to",price) { price=it }
        if(value!=null && value.signum()>0 && scale!=null && scale>0)
            Hint("1 $from = ${value.divide(scale.toBigDecimal(),10,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()} $to")
        Gap(15)
        MainButton("Запомнить курс",Modifier.fillMaxWidth(),enabled=from!=to && value!=null && value.signum()>0 &&
            value.precision()<=18 && value.scale()<=18 && scale!=null && scale>0) {
            val row=ExchangeRate(from,to,day,value!!.toPlainString(),scale!!,source)
            model.edit(ui::close) { info ->
                val fresh=info.data.rates.filterNot { it.id==rate?.id ||
                    it.source==source && it.day==day && it.base==to && it.quote==from }
                info.data.copy(rates=fresh.put(row,ExchangeRate::id))
            }
        }
        if(rate!=null) Link("Убрать значение",color=c.red) {
            model.edit(ui::close) { info -> info.data.copy(rates=info.data.rates.filterNot { it.id==rate.id }) }
        }
    }
}
