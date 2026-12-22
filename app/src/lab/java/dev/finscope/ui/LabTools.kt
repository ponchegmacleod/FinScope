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


import androidx.activity.compose.BackHandler
import dev.finscope.labkit.*
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object LabTools: Extensions {
    @Composable override fun Button() {
        val ui=nav
        SmallFloatingActionButton(onClick={ ui.go(Page.EXTENSION) },shape=CircleShape,
            containerColor=c.amber,contentColor=if(c.dark) c.back else Color.White) {
            Icon(Icons.Outlined.Science,"Лаборатория")
        }
    }
    @Composable override fun Entry() {
        val ui=nav
        CardBox(tap={ ui.go(Page.EXTENSION) }) {
            ItemRow("Лаборатория",subtitle="Сценарии, время и проверка расчётов",icon=Icons.Outlined.Science,tint=c.amber,chevron=true)
        }
    }
    @Composable override fun Screen() {
        val ui=nav
        val b=book
        val model=vm
        BackHandler(ui.extra!="main") { ui.extra="main" }
        if(b.demo) {
            ScrollPage("Лаборатория") {
                Blank("Открыт деморежим","Для экспериментов переключитесь в отдельную тестовую базу LAB.",Icons.Outlined.Science,
                    "Вернуться к данным LAB") { model.switch(false) }
            }
        } else key(ui.extra) {
            when(ui.extra) {
                "scenes" -> Scenarios()
                "generator" -> GeneratorPage()
                "quick" -> QuickPanel()
                "notices" -> SimulatedNotices()
                "files" -> StatementSimulator()
                "time" -> TimeMachine()
                "inspector" -> InspectorPanel()
                "database" -> LabDatabase()
                "exchange" -> ExchangeLab()
                else -> Workshop()
            }
        }
    }
    @Composable override fun Inspector(detail: Detail) { InspectorDetail(detail) }
}

private data class LabEntry(val id: String,val label: String,val hint: String,val icon: ImageVector)
@Composable private fun Workshop() {
    val ui=nav
    val b=book
    val model=vm
    ScrollPage("Лаборатория",actions={
        ActionIcon(Icons.AutoMirrored.Outlined.Undo,"Отменить действие",color=c.amber,filled=true) { model.undo() }
    }) {
        CardBox {
            Tag("FinScope LAB",color=c.amber); Gap(9)
            Head("${b.data.transactions.size.operationsText()}",size=24)
            Gap(6)
            Hint("${b.today.formatted()} · ${if(b.data.settings.virtualDay!=null) "виртуальное время" else "системная дата"}")
            Gap(4)
            Hint("Отдельное хранилище экспериментов. Используйте вымышленные данные.")
        }
        val groups=listOf(
            listOf(LabEntry("scenes","15 сценариев","В том числе Польша и Беларусь",Icons.Outlined.ViewCarousel),
                LabEntry("generator","Генератор истории","Свои параметры и seed",Icons.Outlined.Tune),
                LabEntry("quick","Быстрые действия","17 типов и случайная операция",Icons.Outlined.AddCircleOutline)),
            listOf(LabEntry("time","Машина времени","Дата и симуляция месяца",Icons.Outlined.Schedule),
                LabEntry("notices","Банковские уведомления","Шаблоны и разбор текста",Icons.Outlined.NotificationsActive),
                LabEntry("files","Симулятор выписок","Генерация, ошибки и сверка",Icons.Outlined.FilePresent),
                LabEntry("exchange","Курсы валют","Покупки, скачки и заморозка",Icons.Outlined.CurrencyExchange)),
            listOf(LabEntry("inspector","Инспектор аналитики","Расчёты и проверка по прошлому месяцу",Icons.Outlined.Troubleshoot),
                LabEntry("database","Тестовая база","Снимки, наборы, JSON и сброс",Icons.Outlined.Storage))
        )
        for (group in groups) CardBox(pad=14) {
            group.forEachIndexed { index,entry ->
                if(index>0) Hair()
                ItemRow(entry.label,subtitle=entry.hint,icon=entry.icon,tint=c.amber,chevron=true) { ui.extra=entry.id }
            }
        }
        MainButton("Отменить последнее действие",Modifier.fillMaxWidth(),Icons.AutoMirrored.Outlined.Undo,secondary=true) { model.undo() }
    }
}
fun FinanceVm.undo()=action("Возвращаем данные") {
    ensure(vault.has("lab.previous"),"Предыдущего действия нет")
    val l=unpack(vault.read("lab.previous").inputStream())
    repo.replace(l,checkpoint=false)
    vault.remove("lab.previous")
    draft.value=null;report.value=null
    notify("Предыдущее состояние восстановлено")
}
fun FinanceVm.generate(cfg: GenConfig,done: ()->Unit={})=action("Генерируем историю",done) {
    runCatching { if(cfg.count>0) cfg.check() }.onFailure { throw UserMessage(it.message ?: "Проверьте параметры") }
    val raw=Generator.generate(cfg)
    val today=repo.realDay
    val generated=raw.copy(settings=raw.settings.copy(theme=current.data.settings.theme,currency=current.code,
        hideAmounts=current.hidden,virtualDay=cfg.end.takeUnless { it==today }))
    repo.replace(generated)
    LabShelf(vault).storeConfig(current,cfg)
    draft.value=null;report.value=null
    notify("${cfg.scene.title} · ${generated.transactions.size.operationsText()}")
}
@Composable fun Scenarios() {
    val ui=nav
    val model=vm
    val b=book
    Column(Modifier.fillMaxSize()) {
        Top("Сценарии",true)
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=17.dp,end=17.dp,bottom=30.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            item {
                Hint("Нажмите на сценарий, чтобы заменить историю в активном наборе. Предыдущее состояние можно вернуть через «Отменить».")
                Gap(6)
                Link("Сначала сохранить снимок") { ui.extra="database" }
            }
            itemsIndexed(Scenario.entries,key={ _,item -> item.name }) { i,scene ->
                CardBox(pad=13,tap={ model.generate(scene.config(b.today,b.data.settings.labSeed)) { ui.go(Page.HOME,true) } }) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)) {
                        Tag((i+1).toString().padStart(2,'0'),color=c.amber)
                        Column(Modifier.weight(1f)) {
                            Txt(scene.title,weight=FontWeight.SemiBold)
                            Gap(4)
                            Hint(scene.hint)
                        }
                        GlyphIcon(Icons.Outlined.PlayArrow,"Запустить",c.mint)
                    }
                }
            }
        }
    }
}
@Composable fun GeneratorPage() {
    val model=vm
    val ui=nav
    val b=book
    val saved by produceState<GenConfig?>(null) { value=withContext(Dispatchers.IO) { LabShelf(model.vault).config(b) } }
    val initial=saved
    if(initial==null) { LinearProgressIndicator();return }
    var config by remember { mutableStateOf(if(initial.count==0) Scenario.OWNER.config(b.today) else initial) }
    var reset by remember { mutableIntStateOf(0) }
    ScrollPage("Генератор") {
        Select("Основа",Scenario.entries.filterNot { it==Scenario.EMPTY },config.scene,{ it.title }) { scene ->
            config=scene.config(b.today,config.seed);reset++
        }
        key(reset) {
            val m=config
            val v=remember { mutableStateMapOf<String,String>().apply {
                putAll(mapOf("N" to m.count.toString(),"Seed" to m.seed.toString(),"Банки" to m.banks.toString(),
                    "Счета" to m.accounts.toString(),"Карты" to m.cards.toString(),"Начальный баланс" to m.opening.decimal(),
                    "Зарплата за месяц" to m.salary.decimal(),"Даты зарплаты" to m.paydays.joinToString(", "),
                    "Обязательные за месяц" to m.required.decimal(),"Повседневные за день" to m.daily.decimal(),
                    "Случайные покупки, %" to m.randomPurchase.toString(),"Крупные покупки, %" to m.large.toString(),
                    "Валюты" to m.currencies.joinToString(", "),"Переводы в месяц" to m.transfers.toString(),
                    "Подписки" to m.subscriptions.toString(),"Кредиты" to m.loans.toString(),"Возвраты" to m.refunds.toString()))
            } }
            var date1 by remember { mutableLongStateOf(m.start) }
            var date2 by remember { mutableLongStateOf(m.end) }
            var fees by remember { mutableStateOf(m.fees) }
            @Composable fun field(key: String,type: KeyboardType=KeyboardType.Number) {
                FieldBox(if(key=="N") "Число операций" else key,v[key].orEmpty(),keyboard=type,limit=110) { v[key]=it }
            }
            CardBox {
                Head("Период",size=16);Gap(10)
                val periods=listOf("День" to date2,"Неделя" to date2-6,"Месяц" to date2.date().minusMonths(1).day()+1,
                    "3 мес." to date2.date().minusMonths(3).day()+1,"6 мес." to date2.date().minusMonths(6).day()+1,
                    "Год" to date2.date().minusYears(1).day()+1,"2 года" to date2.date().minusYears(2).day()+1)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    for ((name,start) in periods) Chip(name,active=date1==start) { date1=start }
                }
                Row(Modifier.fillMaxWidth()) {
                    DateButton("С",date1,Modifier.weight(1f)) { date1=it }
                    DateButton("По",date2,Modifier.weight(1f)) { date2=it }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(10,100,500,1000,5000,10000,50000).forEach { n -> Chip(n.toString(),active=v["N"]==n.toString()) { v["N"]=n.toString() } }
                }
                Gap(7)
                field("N");field("Seed",KeyboardType.Text)
                Hint("При совпадении seed, периода и параметров история повторяется. До 250 000 операций, объём ограничен памятью устройства.")
            }
            CardBox {
                Head("Счета и ежемесячный план");Gap(8)
                field("Банки");field("Счета");field("Карты")
                field("Валюты",KeyboardType.Text)
                Hint("Коды ISO через запятую. Первый код для зарплатного счёта. Все суммы настроек вводятся в PLN.")
                field("Начальный баланс",KeyboardType.Text)
                field("Зарплата за месяц",KeyboardType.Decimal)
                field("Даты зарплаты",KeyboardType.Text)
                Hint("Например, 10, 25. Сумма делится между выплатами.")
                field("Обязательные за месяц",KeyboardType.Decimal)
                field("Повседневные за день",KeyboardType.Decimal)
            }
            CardBox {
                Head("Частота операций");Gap(8)
                field("Случайные покупки, %");field("Крупные покупки, %");field("Переводы в месяц")
                field("Подписки");field("Кредиты");field("Возвраты")
                Toggle("Комиссии банка",fees) { fees=it }
                Hint("Если строк мало, первыми попадут зарплаты и плановые платежи. Параметры отдельных событий можно менять и после генерации.")
            }
            MainButton("Пересоздать историю",Modifier.fillMaxWidth(),Icons.Outlined.AutoAwesome) {
                fun int(key: String)=v.getValue(key).trim().toInt()
                fun amt(key: String)=requireNotNull(minor(v.getValue(key),"PLN"))
                fun parts(key: String)=v.getValue(key).split(Regex("[,;\\s]+")).filter(String::isNotBlank)
                val request=runCatching {
                    config.copy(start=date1,end=date2,count=int("N").also { require(it>0) },seed=v.getValue("Seed").toLong(),
                        banks=int("Банки"),accounts=int("Счета"),cards=int("Карты"),opening=amt("Начальный баланс"),
                        salary=amt("Зарплата за месяц"),paydays=parts("Даты зарплаты").map { it.toInt() },
                        required=amt("Обязательные за месяц"),daily=amt("Повседневные за день"),randomPurchase=int("Случайные покупки, %"),
                        large=int("Крупные покупки, %"),currencies=parts("Валюты").map { it.uppercase() },transfers=int("Переводы в месяц"),
                        subscriptions=int("Подписки"),loans=int("Кредиты"),refunds=int("Возвраты"),fees=fees)
                }.getOrNull()
                if(request==null) model.notify("Проверьте числа, даты выплат и количество операций")
                else model.generate(request) { ui.go(Page.HOME,true) }
            }
        }
    }
}
