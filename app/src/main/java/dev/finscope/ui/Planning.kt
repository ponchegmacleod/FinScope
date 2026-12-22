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


import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

private val Horizon.title get()=when(this) {
    Horizon.MONTH -> "До конца месяца"
    Horizon.PAYDAY -> "До зарплаты"
    Horizon.THIRTY -> "Следующие 30 дней"
    Horizon.CUSTOM -> "Своя дата"
}
@Composable private fun WarningList(p: SpendingPlan) {
    val b=book
    val ui=nav
    if(p.deficitDay!=null) NoticeBox("Нехватка с ${p.deficitDay!!.dateLabel(true)}",
        "Максимальный дефицит с учётом резерва · ${b.money(p.deficit)}",c.red,Icons.Outlined.WarningAmber) { ui.go(Page.CALENDAR) }
    if (p.incomplete) NoticeBox("Расчёт неполный","Проверьте начальные остатки и недостающие курсы. Не полагайтесь на этот лимит до сверки.",c.amber) {
        ui.go(if(b.analysis.portfolio.accounts.any { !it.account.openingKnown && !it.fromSnapshot }) Page.ACCOUNTS else Page.RATES)
    }
    if(p.stale) NoticeBox("Нужна свежая выписка","Часть остатков не подтверждалась больше недели.",c.amber) { ui.go(Page.IMPORT) }
    for (warning in p.shortfalls.distinctBy { it.account.id }) {
        val a=warning.account
        NoticeBox("Проверьте счёт «${a.name}»",
            "${warning.due.day.dateLabel()} · ${warning.due.payment.name}. Не хватает ${b.money(warning.missing,a.currency)}. "+
                "Платёж уже вычтен из общего бюджета."+(if(warning.uncertain) " Остаток приблизительный." else ""),
            c.amber,Icons.Outlined.AccountBalanceWallet) { ui.show { PaymentInfo(warning.due.payment.id,warning.due.day) } }
    }
}

@Composable fun ForecastPage() {
    val b=book
    val f=b.forecast
    val ui=nav
    var income by nav.expectedIncome
    val p=remember(f,income) { if(income) SafeToSpendCalculator.compute(f,includeIncome=true) else f.budget }
    val dues=f.upcoming.filter { !it.income }.take(5)
    val subs=f.active.filter { it.payment.categoryId=="subs" }
    val month=f.nextMonth
    ScrollPage("Прогноз",back=false,currency=true,actions={
        ActionIcon(Icons.Outlined.Tune,"Настроить расчёт") { ui.show { PlanSettings() } }
        ActionIcon(Icons.Outlined.CalendarToday,"Календарь",filled=true,color=c.mint) { ui.go(Page.CALENDAR) }
    }) {
        if(b.data.accounts.isEmpty()) {
            Blank("Сколько можно потратить?","Добавьте счёт и историю, чтобы увидеть бюджет и будущие платежи.",
                Icons.Outlined.Insights,"Добавить счёт") { ui.go(Page.ACCOUNTS) }
            return@ScrollPage
        }
        CardBox {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Hint("Можно сегодня",Modifier.weight(1f))
                Tag(if(income) "С доходами" else "Без будущих доходов",color=if(income) c.amber else c.mint)
            }
            Gap(6)
            Figure(b.money(p.daily),Modifier.clickable { ui.inspect(b.planDetail(p)) { ui.go(Page.PLAN) } },34,c.mint)
            Gap(7)
            Hint("С учётом вероятных платежей до ${p.endDay.dateLabel()} включительно")
            Gap(12); Hair(); Gap(8)
            Metric("Только подтверждённые в день",b.money(p.dailyConfirmed),detail=b.planDetail(p).copy(name="Подтверждённые",
                result=b.money(p.dailyConfirmed),formula="Исключаем вероятные платежи из ежедневного расчёта"))
            Metric("Свободно на период",b.money(p.free),tint=if(p.free<0)c.red else c.ink,detail=b.planDetail(p).copy(result=b.money(p.free)))
            Metric("Ожидаемые поступления",b.money(p.expectedIncome),tint=c.green,detail=Detail("Ожидаемые поступления",
                "Будущие неоплаченные события с типом «Поступление»",b.money(p.expectedIncome),plan=p))
            Toggle("Сценарий с доходами",income,"Зарплата появится только в ожидаемый день") { income=it }
            Link("Расшифровка бюджета") { ui.go(Page.PLAN) }
        }
        MainButton("Могу ли я это купить?",Modifier.fillMaxWidth(),Icons.Outlined.ShoppingBag) { ui.go(Page.PURCHASE) }
        WarningList(p)
        CardBox(tap={ ui.go(Page.PAYMENTS) }) {
            Hint("Платежи · ${month.label()}")
            Gap(8)
            Figure(b.money(f.nextRequired+f.nextProbable),Modifier.clickable {
                ui.inspect(b.nextDetail()) { ui.go(Page.PAYMENTS) }
            },30)
            Gap(9)
            Metric("Подтверждены",b.money(f.nextRequired),detail=b.nextDetail(Level.REQUIRED))
            Metric("Вероятны",b.money(f.nextProbable),detail=b.nextDetail(Level.PROBABLE))
            Metric("Дополнительно по желанию",b.money(f.nextPossible),detail=b.nextDetail(Level.OPTIONAL))
            Metric("Запас на колебания",b.money(f.recommendedReserve),detail=b.nextDetail(reserve=true))
            if(f.nextMissing>0) Hint("Не хватает курсов · ${f.nextMissing}",color=c.amber)
            Gap(10)
            MainButton("Все регулярные платежи",Modifier.fillMaxWidth(),secondary=true) { ui.go(Page.PAYMENTS) }
        }
        if(f.historyInsufficient) NoticeBox("Короткая история","Для уверенного прогноза добавьте выписки за 6–12 месяцев. Ручные платежи уже учтены.")
        CardBox {
            Head("Прогноз остатка")
            Gap(4)
            Hint("До ${p.endDay.formatted()} · до вычета резерва")
            if(!b.hidden) {
                Gap(12)
                val chart=remember(p) { p.calendar.map { Datum(it.day,it.balance) } }
                Trace(chart,"Остаток по дням",Modifier.height(110.dp),zero=true) { day ->
                    ui.show { CashDayInfo(p.calendar.first { it.day==day },p) }
                }
            }
            val monthPlan=remember(f,income) { if(income) SafeToSpendCalculator.compute(f,b.today.month().last(),includeIncome=true) else f.monthEnd }
            Metric("Конец месяца",b.money(monthPlan.projectedBalance),detail=b.planDetail(monthPlan).copy(
                formula="Доступные деньги с учётом будущих движений по выбранному сценарию до последнего дня месяца до вычета резерва"))
            val until=f.untilPayday
            Metric("До зарплаты",if(until.deficit>0) "Не хватит ${b.money(until.deficit)}" else b.money(until.projectedBalance),
                note="До ${until.endDay.dateLabel()} без доходов",tint=if(until.deficit>0)c.red else c.green,detail=b.planDetail(until))
            Link("Календарь движения денег") { ui.go(Page.CALENDAR) }
        }
        Section("Ближайшие списания","Все") { ui.go(Page.PAYMENTS) }
        if(dues.isEmpty()) Blank("Нет будущих списаний","Добавьте известные суммы и даты вручную.",action="Добавить платёж") {
            ui.show { PaymentEditor() }
        } else CardBox { dues.forEach { DueRow(it) } }
        val receipts=f.upcoming.filter { it.income }.take(3)
        if(receipts.isNotEmpty()) { Head("Ожидаемые доходы"); CardBox { receipts.forEach { DueRow(it) } } }
        if(subs.isNotEmpty()) {
            Section("Подписки · ${subs.size}")
            CardBox {
                for ((p1,_) in subs.take(20)) {
                    val d=f.upcoming.firstOrNull { it.payment.id==p1.id }
                    ItemRow(p1.name,subtitle=d?.day?.dateLabel(true),icon=Icons.Outlined.Repeat,tint=tone(0xFFBD98FC),value=b.money(b.asOf(p1.amount,p1.currency))) {
                        ui.show { PaymentInfo(p1.id,d?.day) }
                    }
                }
            }
        }
    }
}

@Composable fun PlanPage() {
    val b=book
    val ui=nav
    val s=b.data.settings
    var scenario by nav.expectedIncome
    val p=remember(b,scenario) { if(scenario) SafeToSpendCalculator.compute(b.forecast,includeIncome=true) else b.plan }
    ScrollPage("Дневной бюджет",currency=true,actions={ ActionIcon(Icons.Outlined.Tune,"Параметры") { ui.show { PlanSettings() } } }) {
        CardBox {
            ItemRow(s.horizon.title,subtitle="${b.today.dateLabel()} — ${p.endDay.dateLabel(true)} · ${p.days} дн.",icon=Icons.Outlined.CalendarMonth,
                chevron=true) { ui.show { PlanSettings() } }
            Hair(); Gap(8)
            Metric("Доступные средства",b.money(p.available),emphasis=true,detail=b.planDetail(p).copy(formula="Сумма собственных средств на включённых счетах в валюте итогов"))
            if(scenario) Metric("Ожидаемые доходы",b.money(p.expectedIncome),tint=c.green,detail=b.planDetail(p))
            Metric("Обязательные",b.money(-p.required),detail=b.planDetail(p)) { ui.go(Page.PAYMENTS) }
            Metric("Вероятные",b.money(-p.probable),detail=b.planDetail(p)) { ui.go(Page.PAYMENTS) }
            Metric("Повседневные",b.money(-p.necessary),note="${b.money(p.dailyNecessary)} × ${p.days} дн.",
                detail=b.essentialsDetail(p))
            Metric("Резерв",b.money(-p.reserve),detail=b.conversionDetail("Резерв",s.reserve,s.planCurrency))
            Hair()
            Metric("Свободно",b.money(p.free),emphasis=true,tint=if(p.free<0)c.red else c.mint,detail=b.planDetail(p))
            Metric("На день",b.money(p.daily),emphasis=true,detail=b.planDetail(p))
            Metric("На ${minOf(7,p.days)} дн.",b.money(p.weekly),detail=b.planDetail(p))
            Metric("Только подтверждённые",b.money(p.dailyConfirmed),note="Альтернативный дневной бюджет",detail=b.planDetail(p).copy(formula="В дневном расчёте пропускаем все вероятные платежи"))
            Gap(7)
            Hint("Делим свободные деньги на дни, включая сегодня. Проверяем остаток каждого дня и округляем лимит вниз. Кредитный лимит исключён.")
            Gap(10)
            Toggle("Учесть будущие доходы",scenario,"Отдельный сценарий до конца периода") { scenario=it }
        }
        WarningList(p)
        if (b.analysis.portfolio.pending>0) NoticeBox("Включены предварительные операции","Расходы и поступления из уведомлений уже влияют на итог. Уточните их выпиской.") {
            ui.history(Filter(pending=true))
        }
        if (p.usedPayments.isNotEmpty()) {
            Head("События до ${p.endDay.dateLabel()}")
            CardBox {
                p.usedPayments.filter { !it.income || scenario }.take(45).forEach { DueRow(it) }
            }
        }
        MainButton("Изменить параметры",Modifier.fillMaxWidth(),Icons.Outlined.Tune) { ui.show { PlanSettings() } }
        MainButton("Проверить покупку",Modifier.fillMaxWidth(),secondary=true) { ui.go(Page.PURCHASE) }
    }
}

@Composable fun PlanSettings() {
    val b=book
    val model=vm
    val ui=nav
    val s=b.data.settings
    var horizon by remember { mutableStateOf(s.horizon) }
    var day by remember { mutableStateOf(s.payday.toString()) }
    var date by remember { mutableLongStateOf(maxOf(b.today,s.customEnd ?: b.today+29L)) }
    var code by remember { mutableStateOf(s.planCurrency) }
    var reserve by remember { mutableStateOf(s.reserve.decimal(code)) }
    var daily by remember { mutableStateOf(s.dailyEssentials?.decimal(code).orEmpty()) }
    val amount=minor(reserve,code)
    val perDay=minor(daily,code)
    Sheet("Параметры бюджета") {
        Select("Период",Horizon.entries,horizon,{ it.title }) { horizon=it }
        FieldBox("Число зарплаты · 1–31",day,keyboard=KeyboardType.Number,limit=2) { day=it.filter(Char::isDigit) }
        if(horizon==Horizon.CUSTOM) DateButton("Считать по дату включительно",date) { date=it }
        if(horizon==Horizon.PAYDAY) Hint("Последний день периода — день перед зарплатой. Если числа нет в месяце, выберем последний день.")
        Select("Валюта параметров",isoCodes,code,{ it }) { code=it }
        AmountBox("Неприкосновенный резерв · $code",reserve) { reserve=it }
        AmountBox("Необходимые траты в день · $code",daily) { daily=it }
        Hint("Оставьте поле повседневных расходов пустым для автоматической оценки. Ноль отключает эти траты.")
        Gap(15)
        MainButton("Применить",Modifier.fillMaxWidth(),enabled=day.toIntOrNull() in 1..31 && amount!=null && amount>=0L &&
            (daily.isBlank() || perDay!=null && perDay in 0..900_000_000_000L) && (horizon!=Horizon.CUSTOM || date in b.today..b.today+3660)) {
            model.edit(ui::close) { it.data.copy(settings=it.data.settings.copy(horizon=horizon,payday=day.toInt(),customEnd=date,
                planCurrency=code,reserve=amount!!,dailyEssentials=perDay)) }
        }
    }
}

@Composable fun PurchasePage() {
    val b=book
    val ui=nav
    var raw by remember { mutableStateOf("") }
    var code by remember { mutableStateOf(b.code) }
    var account by remember { mutableStateOf(b.data.accounts.firstOrNull { it.included }?.id) }
    var income by nav.expectedIncome
    val cost=minor(raw,code)
    val target=b.asOf(cost,code)
    val f=b.forecast
    val before=remember(b,income) { if(income) SafeToSpendCalculator.compute(f,includeIncome=true) else b.plan }
    val p=remember(b,target,income,account) { if(target==null || target<=0) null else
        SafeToSpendCalculator.compute(f,purchase=target,includeIncome=income,purchaseAccount=account) }
    ScrollPage("Могу ли я это купить?",currency=true) {
        CardBox {
            AmountBox("Стоимость покупки",raw) { raw=it }
            Select("Валюта",isoCodes,code,{ it }) { code=it }
            Select("Оплата со счёта",listOf(null)+b.data.accounts.filter { it.included }.map { it.id },account,
                { id -> id?.let { b.data.account(it) }?.let(b::accountLabel) ?: "Распределить по счетам" }) { account=it }
            Toggle("С ожидаемыми доходами",income) { income=it }
            Hint("Это расчёт до ${before.endDay.formatted()}. Покупка не записывается в историю.")
        }
        if(cost!=null && target==null) NoticeBox("Нет курса для $code") { ui.go(Page.RATES) }
        if(p!=null) {
            val result=when {
                p.incomplete -> "Недостаточно данных"
                p.deficit>0 -> "Есть риск нехватки"
                p.shortfalls.isNotEmpty() -> "Проверьте счёт списания"
                else -> "На платежи хватит"
            }
            CardBox {
                Head(result,size=20); Gap(9)
                Metric("После покупки",b.money(p.afterPurchase),emphasis=true,detail=b.planDetail(p))
                Metric("Дневной бюджет до",b.money(before.daily),detail=b.planDetail(before))
                Metric("Дневной бюджет после",b.money(p.daily),tint=c.mint,detail=b.planDetail(p))
                Metric("Изменение за день",b.money(p.daily-before.daily),tint=c.red,detail=b.planDetail(p).copy(formula="Лимит после покупки − лимит до покупки",lines=listOf("До" to b.money(before.daily),"После" to b.money(p.daily))))
                Metric("Обязательные и вероятные",b.money(p.required+p.probable),detail=b.planDetail(p))
                Metric("Свободно к концу",b.money(p.free),detail=b.planDetail(p))
                val ac=b.analysis.portfolio.accounts.firstOrNull { it.account.id==account }
                if(ac!=null) {
                    val inAccount=b.analysis.rates.convert(cost,code,ac.account.currency,b.today)
                    val remaining=inAccount?.let { ac.balance-it }
                    Metric("На счёте после покупки",b.money(remaining,ac.account.currency),tint=if(remaining!=null && remaining<0)c.red else c.ink,
                        detail=Detail("Остаток","Баланс счёта − стоимость покупки в валюте счёта",accountId=ac.account.id,balance=true,
                            lines=listOf("Стоимость" to b.money(inAccount,ac.account.currency))))
                    if(remaining!=null && remaining<0) Hint("Потребуется пополнение на ${b.money(-remaining,ac.account.currency)}",color=c.red)
                }
            }
            WarningList(p)
        }
    }
}
@Composable fun CashDayInfo(row: CashDay,p: SpendingPlan) {
    val b=book
    val list=b.forecast.dues.filter { it.day==row.day }
    Sheet(row.day.dateLabel(true)) {
        Metric("Обязательные",b.money(row.required),detail=b.eventsDetail(list,Level.REQUIRED))
        Metric("Вероятные",b.money(row.probable),detail=b.eventsDetail(list,Level.PROBABLE))
        Metric("Повседневные расходы",b.money(row.variableCost),detail=b.essentialsDetail(p))
        Metric("Учтённые поступления",b.money(row.income),detail=b.eventsDetail(if(p.withIncome) list else emptyList(),Level.INCOME))
        Metric("Остаток",b.money(row.balance),emphasis=true,detail=b.planDetail(p))
        Metric("За вычетом резерва",b.money(row.afterReserve),tint=if(row.afterReserve<0)c.red else c.green,detail=b.planDetail(p).copy(formula="Баланс на ${row.day.formatted()} минус резерв",lines=listOf("Остаток" to b.money(row.balance),"Резерв" to b.money(p.reserve))))
        if(list.isNotEmpty()) {
            Gap(12); Head("Все события"); Gap(6); Hint("Необязательные и уже оплаченные платежи не уменьшают прогноз.")
            list.forEach { DueRow(it) }
        }
    }
}
@Composable fun CalendarPage() {
    val b=book
    val ui=nav
    val f=b.forecast
    var period by remember { mutableIntStateOf(1) }
    var income by nav.expectedIncome
    val end=listOf(b.plan.endDay,f.nextMonth.last(),b.today+89,b.today+364)[period]
    val p by produceState<SpendingPlan?>(null,b,end,income) {
        value=withContext(Dispatchers.Default) { SafeToSpendCalculator.compute(f,end,includeIncome=income) }
    }
    val plan=p
    Column(Modifier.fillMaxSize()) {
        Top("Календарь",true,true)
        Box(Modifier.padding(horizontal=17.dp)) {
            Chips(listOf(0,1,2,3),period,{ listOf("Мой период","До ${f.nextMonth.last().dateLabel()}","90 дней","Год")[it] }) { period=it }
        }
        if (plan==null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LazyColumn(Modifier.fillMaxSize(),
            contentPadding=PaddingValues(horizontal=17.dp,vertical=10.dp)) {
            item {
                Toggle("Включить ожидаемые доходы",income) { income=it }
                if (!b.hidden) Trace(plan.calendar.map { Datum(it.day,it.afterReserve) },"Доступно по дням",
                    Modifier.height(112.dp),zero=true) { day -> ui.show { CashDayInfo(plan.calendar.first { it.day==day },plan) } }
                Hint("Остаток после резерва и необходимых расходов. Нажмите на день для подробностей.")
                Gap(13)
            }
            itemsIndexed(plan.calendar,key={ _,r -> r.day }) { i,r ->
                if(i==0 || r.day.date().dayOfMonth==1) { Gap(12); Head(r.day.month().label()); Gap(4) }
                val events=f.dues.filter { it.day==r.day }
                ItemRow(r.day.date().format(DateTimeFormatter.ofPattern("d MMMM · EEE",ru)),
                    subtitle=events.joinToString { it.payment.name }.ifEmpty { "Повседневные расходы" },
                    value=b.money(r.afterReserve),valueColor=if(r.afterReserve<0)c.red else c.ink,chevron=true) {
                    ui.show { CashDayInfo(r,plan) }
                }
                Hair()
            }
            item { Gap(86) }
        }
    }
}
