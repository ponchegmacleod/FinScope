package dev.finscope.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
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

@Composable fun ExchangeLab() {
    val model=vm
    val b=book
    val ui=nav
    val config=b.data.settings
    var from by remember { mutableStateOf("PLN") }
    var to by remember { mutableStateOf("BYN") }
    var day by remember { mutableLongStateOf(b.today) }
    val fx=b.analysis.rates.rate(from,to,day)
    val syncing by model.repo.syncing.collectAsStateWithLifecycle()
    fun change(f: (UserSettings)->UserSettings) {
        model.edit { it.data.copy(settings=f(it.data.settings)) }
    }
    fun shift(percent: Int) {
        val quote=fx ?: return
        val price=quote.factor.multiply((100+percent).toBigDecimal()).movePointLeft(2)
            .setScale(24,RoundingMode.HALF_UP).stripTrailingZeros()
        if(price.signum()<=0 || price.precision()-price.scale()>15) {
            model.notify("Значение за пределами допустимого диапазона"); return
        }
        val rate=ExchangeRate(from,to,day,price.toPlainString(),source="LAB")
        model.edit {
            val rows=it.data.rates.filterNot { r -> r.day==day && r.base==to && r.quote==from && r.source=="LAB" }
            it.data.copy(rates=rows.put(rate,ExchangeRate::id))
        }
    }
    ScrollPage("Курсы валют",currency=true,actions={
        ActionIcon(Icons.AutoMirrored.Outlined.Undo,"Отменить действие",color=c.amber) { model.undo() }
    }) {
        CardBox {
            Tag("LAB · переоценка",color=c.amber); Gap()
            val old=b.previous
            if(old!=null) Metric("До изменения",b.money(old.balance,old.currency))
            Metric("Сейчас",b.money(b.overview.balance),emphasis=true)
            if(old?.currency==b.code) {
                val delta=b.overview.balance-old.balance
                Metric("Разница",b.money(delta),tint=if(delta<0) c.red else c.mint)
            }
            if(config.missingRates) Hint("Итог включает только суммы, для которых не нужен обмен.",color=c.amber)
        }
        Gap()
        CardBox {
            Head("Изменить курс"); Gap()
            Select("Валюта",isoCodes,from,{ it }) { if(it==to) to=from; from=it }
            Gap(8)
            Select("Стоимость в валюте",isoCodes,to,{ it }) { if(it==from) from=to; to=it }
            Gap(8)
            DateButton("Дата котировки",day) { day=it }
            Gap(12)
            if(fx!=null) {
                Figure("1 $from = ${fx.shortPrice()} $to",size=21)
                Hint("${fx.source} · ${fx.day.formatted()} · ${fx.path}"); Gap()
            } else {
                Hint(if(config.missingRates) "Курсы временно отключены в симуляторе" else "Нет котировки на выбранную дату",color=c.amber)
                Gap()
            }
            val frozen=config.frozenDay
            if(frozen!=null && frozen<day) {
                Hint("Расчёт остановлен на ${frozen.formatted()}. Более поздние котировки станут доступны после разморозки.",color=c.amber)
                Gap()
            }
            MainButton("Задать точное значение",Modifier.fillMaxWidth(),Icons.Outlined.Edit,secondary=true) {
                ui.show { RateEditor(defaultDay=day,initialBase=from,initialQuote=to,source="LAB") }
            }
            if(fx!=null && (frozen==null || frozen>=day)) {
                Gap()
                for(sign in listOf(1,-1)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf(5,10,20,50).forEach { amount ->
                            val tint=if(sign>0) c.mint else c.red
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(tint.copy(.1f))
                                .clickable { shift(amount*sign) }.heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                                Txt((if(sign>0) "+" else "−")+"$amount%",size=14,color=tint,weight=FontWeight.Bold)
                            }
                        }
                    }
                    Gap(6)
                }
            }
            Gap()
            Toggle("Заморозить курсы",frozen!=null,
                "Для всех пар использовать данные не позднее ${(frozen ?: day).formatted()}. Более ранние операции сохраняют свои курсы.") { active ->
                change { it.copy(frozenDay=if(active) day else null) }
            }
            Toggle("Без интернета",config.offline,"Отключить загрузку, оставив доступ к кэшу.") { active -> change { it.copy(offline=active) } }
            Toggle("Нет курса",config.missingRates,"Приостановить обмен между разными валютами.") { active ->
                change { it.copy(missingRates=active) }
            }
            Gap()
            MainButton(if(syncing) "Обновление…" else "Вернуть реальные курсы",Modifier.fillMaxWidth(),
                Icons.Outlined.CloudDownload,secondary=true,enabled=!syncing) {
                ui.show {
                    Confirm("Вернуть реальные курсы?",
                        "После успешной загрузки удалятся ручные и учебные котировки этого набора. Симуляция и заморозка отключатся.",
                        "Загрузить",false) { model.refresh(full=true,restore=true) }
                }
            }
            Gap(6)
            Link("Журнал курсов и источники") { ui.go(Page.RATES) }
        }
        Section("Мультивалютная покупка")
        CardBox {
            Hint("Укажите карту, сумму покупки, фактическое списание и комиссию. Сравните результат в BYN, PLN и EUR до сохранения.")
            Gap()
            MainButton("Создать покупку",Modifier.fillMaxWidth(),Icons.Outlined.ShoppingBag) {
                val account=b.data.accounts.firstOrNull { it.currency=="PLN" } ?: b.data.accounts.firstOrNull()
                if(account==null) ui.go(Page.ACCOUNTS) else {
                    val preset=Preset("Валютная покупка","Amazon","online",amount="100",foreign=if(account.currency=="USD") "EUR" else "USD",
                        fee="0",rate=if(account.currency=="PLN") "4.05" else "",accountId=account.id)
                    ui.show { TxEditor(preset=preset) }
                }
            }
        }
    }
}
