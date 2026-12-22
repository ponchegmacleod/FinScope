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


import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Book.balanceDetail()=Detail("Общий баланс","Остатки всех счетов × последний доступный курс на выбранную дату",
    money(analysis.portfolio.total),balance=true,
    note="Переводы меняют остатки счетов. Кредитный лимит не добавляется.",
    lines=analysis.portfolio.accounts.map { it.account.name to money(it.equivalent) })
fun Book.planDetail(plan: SpendingPlan=this.plan)=Detail("Дневной бюджет",
    "Собственные средства − покупка − обязательные − вероятные − повседневные − резерв. Делим на оставшиеся дни, проверяем каждый день периода.",
    money(plan.daily),plan=plan,
    note="Доходы и расходы из уведомлений сразу входят в баланс. Ожидаемые доходы ${if(plan.withIncome) "включены как сценарий" else "исключены"}.")
fun Book.flowDetail(s: PeriodStats,income: Boolean)=Detail(if(income) "Доходы" else "Расходы",
    if(income) "Зачисления без возвратов, переводов и отмен" else "Списания и комиссии за вычетом возвратов без внутренних переводов",
    money(if(income) s.income else s.spent),s.from..s.through,
    s.operations.filter { t -> analysis.value(t)?.let { ((it>0L && t.kind!=Kind.REFUND)==income) }==true }
        .mapTo(hashSetOf()) { it.id })

@Composable fun Home() {
    val b=book
    val model=vm
    val ui=nav
    val a=b.analysis
    val p=b.plan
    val f=b.forecast
    val empty=b.data.accounts.isEmpty()
    val mandatory=f.upcoming.filter { !it.income }
    val chart by produceState<List<Datum>>(emptyList(),a) { value=withContext(Dispatchers.Default) { a.balances } }
    val notes by produceState<List<Insight>>(emptyList(),a) { value=withContext(Dispatchers.Default) { f.alerts+a.insights } }
    var day by remember(b.today) { mutableStateOf<Long?>(null) }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=17.dp,end=17.dp,bottom=24.dp)) {
        item("brand") {
            Row(Modifier.fillMaxWidth().padding(top=7.dp,bottom=7.dp),verticalAlignment=Alignment.CenterVertically) {
                Logo(29); Spacer(Modifier.width(10.dp)); Head("FinScope",size=23)
                if(Edition.lab) {
                    Box(Modifier.defaultMinSize(minWidth=48.dp,minHeight=48.dp).clip(CircleShape)
                        .clickable(onClickLabel="Лаборатория") { ui.go(Page.EXTENSION) }
                        .semantics { contentDescription="Лаборатория" },contentAlignment=Alignment.Center) {
                        Tag("LAB",color=c.amber)
                    }
                }
                Spacer(Modifier.weight(1f))
                if(!empty) ActionIcon(if(b.hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    if (b.hidden) "Показать суммы" else "Скрыть суммы",color=c.quiet) {
                    model.setting { it.copy(hideAmounts=!it.hideAmounts) }
                }
                ActionIcon(Icons.Outlined.FileDownload,"Импортировать выписку",color=c.mint,filled=true) { ui.go(Page.IMPORT) }
            }
        }
        item("balance") {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Txt(if(day==null) "Общий баланс" else "На ${day!!.dateLabel()}",Modifier.weight(1f),15,c.quiet,FontWeight.Medium)
                CurrencyTabs()
            }
            val chosen=day?.let { d -> chart.find { it.day==d }?.value }
            Figure(b.money(chosen ?: a.portfolio.total,compact=false),Modifier.fillMaxWidth().clip(smallShape)
                .clickable {
                    val whenSelected=day
                    if(whenSelected!=null) ui.history(Filter(start=whenSelected,end=whenSelected))
                    else ui.inspect(b.balanceDetail()) { ui.go(Page.ACCOUNTS) }
                }.padding(vertical=4.dp),size=38,min=20)
            if(!empty && !b.hidden && a.transactions.isNotEmpty()) {
                Trace(chart,"Баланс за 30 дней. Выберите день",Modifier.height(68.dp),selected=day,
                    onDay={ day=if(day==it) null else it })
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Txt((b.today-29).dateLabel(),size=12,color=c.quiet)
                    Spacer(Modifier.weight(1f))
                    if(day!=null) {
                        Txt("К операциям",Modifier.clickable { ui.history(Filter(start=day,end=day)) },12,c.mint,FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                    }
                    Txt("Сегодня",Modifier.clickable { day=null },12,c.quiet)
                }
            }
            Gap(15)
        }
        if(empty) {
            item("empty") {
                CardBox {
                    DotIcon(Icons.Outlined.AccountBalanceWallet,c.mint,52); Gap(19)
                    Head("С чего начнём?",size=23); Gap(9)
                    Txt("Добавьте первый счёт или откройте выписку. FinScope разберёт операции и поможет рассчитать бюджет на день.",color=c.quiet)
                    Gap(19)
                    MainButton("Добавить счёт",Modifier.fillMaxWidth(),Icons.Outlined.Add) { ui.go(Page.ACCOUNTS) }
                    Gap(10)
                    MainButton("Импортировать выписку",Modifier.fillMaxWidth(),Icons.Outlined.FileDownload,secondary=true) { ui.go(Page.IMPORT) }
                }
                Gap(14)
                if(!b.demo) CardBox(tap={ model.switch(true) }) {
                    ItemRow("Посмотреть демо",subtitle="12 месяцев в отдельной базе",icon=Icons.Outlined.PlayCircleOutline,tint=c.blue,chevron=true)
                }
                Gap(15)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    GlyphIcon(Icons.Outlined.Lock,null,c.quiet,17); Spacer(Modifier.width(8.dp))
                    Hint("Данные хранятся на устройстве")
                }
            }
            return@LazyColumn
        }
        item("free") {
            Row(Modifier.fillMaxWidth().clip(tile).background(Brush.linearGradient(
                if(c.dark) listOf(Color(0xFF16352F),Color(0xFF162431)) else listOf(Color(0xFFDBF5EC),Color(0xFFE2ECF3))))
                .padding(vertical=15.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clip(rounded).clickable { ui.inspect(b.planDetail()) { ui.go(Page.PLAN) } }.padding(horizontal=14.dp)) {
                    Txt("Можно сегодня",size=13,color=c.ink,weight=FontWeight.Medium)
                    Gap(6)
                    Figure(b.money(p.daily),size=23,min=13,color=c.mint)
                    Gap(4)
                    Txt("до ${p.endDay.dateLabel()} включ.",size=12,color=c.quiet)
                }
                Spacer(Modifier.width(1.dp).height(63.dp).background(c.quiet.copy(alpha=0.25f)))
                Column(Modifier.weight(1f).clip(rounded).clickable {
                    ui.inspect(Detail("На платежи","Обязательные + вероятные до ${p.endDay.formatted()}",b.money(p.required+p.probable),plan=p)) {
                        ui.go(Page.PAYMENTS)
                    }
                }.padding(horizontal=14.dp)) {
                    Txt("На платежи",size=13,color=c.ink,weight=FontWeight.Medium)
                    Gap(6)
                    Figure(b.money(p.required+p.probable),size=23,min=13)
                    Gap(4)
                    Txt("с вероятными",size=12,color=c.quiet)
                }
            }
            if(p.deficitDay!=null || p.incomplete || p.stale || p.shortfalls.isNotEmpty() || a.portfolio.pending>0) {
                Gap(10)
                val before=p.deficitDay
                val reason=when {
                    before!=null -> "Нехватка с ${before.dateLabel()} · ${b.money(p.deficit)}"
                    p.shortfalls.isNotEmpty() -> "Может не хватить на счёте «${p.shortfalls.first().account.name}»"
                    p.incomplete -> "Приблизительно · проверьте остатки и курсы"
                    p.stale -> "Остатки на счетах могут быть устаревшими"
                    else -> "Ожидают сверки с выпиской · ${a.portfolio.pending}"
                }
                NoticeBox(reason,color=if(before!=null) c.red else c.amber) { ui.go(Page.PLAN) }
            }
            Gap(14)
            val m=a.month
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                for (income in listOf(true,false)) {
                    val color=if(income) c.green else c.red
                    val label=if(income) "Доходы" else "Расходы"
                    CardBox(Modifier.weight(1f),pad=13,tap={
                        val detail=b.flowDetail(m,income)
                        ui.inspect(detail) { ui.history(Filter(ids=detail.ids,title=label)) }
                    }) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            GlyphIcon(if(income) Icons.Outlined.SouthWest else Icons.Outlined.NorthEast,null,color,17)
                            Spacer(Modifier.width(6.dp))
                            Txt(label,size=13,color=c.quiet,weight=FontWeight.Medium)
                        }
                        Gap(6)
                        Figure(b.money(if(income) m.income else m.spent),size=20,color=color,min=13)
                        Gap(4)
                        Txt(b.today.month().label(),size=12,color=c.quiet)
                    }
                }
            }
            Gap(12)
        }
        item("accounts") {
            Section("Счета","Все ${b.data.accounts.size}") { ui.go(Page.ACCOUNTS) }
            LazyRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                items(a.portfolio.accounts,key={it.account.id}) { account ->
                    AccountCard(account,Modifier.width(224.dp)) { ui.history(Filter(accountId=account.account.id)) }
                }
            }
            Gap(16)
        }
        item("due") {
            Section("Ближайшие платежи","Прогноз") { ui.go(Page.FORECAST) }
            if(mandatory.isEmpty()) Blank("Платежи пока не найдены","Импортируйте историю или добавьте регулярный платёж вручную.",
                Icons.Outlined.EventRepeat,"Платежи") { ui.go(Page.PAYMENTS) }
            else CardBox(pad=14) { mandatory.take(3).forEachIndexed { index,due ->
                if(index>0) Hair()
                DueRow(due)
            } }
            Gap(16)
        }
        item("recent") {
            Section("Последние операции","Все") { ui.history(Filter()) }
            if(a.transactions.isEmpty()) Blank("История пуста","Откройте первую выписку или добавьте операцию вручную.",
                action="Открыть выписку") { ui.go(Page.IMPORT) }
            else CardBox(pad=14) {
                a.transactions.take(5).forEachIndexed { i,t -> if(i!=0) Hair(); TxRow(t,showDay=true) }
            }
            Gap(16)
        }
        if(notes.isNotEmpty() && !b.hidden) item("tips") {
            Section("На что обратить внимание")
            notes.sortedByDescending { it.warning }.take(3).forEach { n -> InsightBox(n); Gap(9) }
        }
        item("load") {
            Gap(6); MainButton("Импортировать выписку",Modifier.fillMaxWidth(),Icons.Outlined.FileDownload) { ui.go(Page.IMPORT) }
        }
    }
}

@Composable fun AccountCard(balance: AccountBalance,modifier: Modifier=Modifier,tap: ()->Unit) {
    val b=book
    val a=balance.account
    val ui=nav
    val p=c
    val accent=when {
        a.color!=0L -> tone(a.color)
        a.type==AccountType.CASH -> p.amber
        a.bankId==PKO -> p.blue
        a.bankId==BB -> p.mint
        else -> tone(0xFFB195F4)
    }
    val cards=b.data.cards.filter { it.accountId==a.id }
    Box(modifier.clip(tile).background(p.panel).background(Brush.linearGradient(listOf(accent.copy(alpha=0.12f),Color.Transparent)))
        .clickable(onClick=tap).drawBehind {
            val center=Offset(size.width+18.dp.toPx(),size.height*0.75f)
            for(i in 0..3) drawCircle(accent.copy(alpha=0.10f),radius=(48+11*i).dp.toPx(),center=center,style=androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        }.padding(16.dp)) {
        Column {
            Row(verticalAlignment=Alignment.CenterVertically) {
                GlyphIcon(if(a.type==AccountType.CASH) Icons.Outlined.Payments else Icons.Outlined.AccountBalance,null,accent,18)
                Spacer(Modifier.width(8.dp))
                Txt(b.data.bank(a.bankId)?.name.orEmpty(),Modifier.weight(1f),14,accent,FontWeight.SemiBold,1)
            }
            Gap(14)
            Figure(b.money(balance.balance,a.currency,false),Modifier.tappable(if(Edition.lab) ({
                ui.inspect(Detail(a.name,"Последний известный остаток + движения после него",b.money(balance.balance,a.currency),
                    balance=true,accountId=a.id))
            }) else null),size=21,min=14)
            if(b.code!=a.currency) {
                Gap(3); Hint((if(balance.equivalent!=null) "≈ " else "")+b.money(balance.equivalent))
            }
            Gap(7)
            Txt(a.name+if(cards.isEmpty() || b.hidden) "" else " · •• ${cards.first().last4}",size=13,color=c.quiet,lines=1)
        }
    }
}
@Composable fun InsightBox(item: Insight) {
    val ui=nav
    val b=book
    NoticeBox(item.title,if(b.hidden) "Суммы скрыты" else item.details,if(item.warning)c.amber else c.blue,Icons.Outlined.Lightbulb) {
        when {
            item.transactionId!=null -> b.tx(item.transactionId)?.let { t -> ui.show { TxInfo(t.id) } }
            item.categoryId!=null -> ui.history(Filter(categoryId=item.categoryId))
            else -> ui.go(Page.FORECAST)
        }
    }
}
