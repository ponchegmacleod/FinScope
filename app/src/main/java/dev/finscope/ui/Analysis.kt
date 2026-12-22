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


import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun PeriodStats.daysUntil(): LongRange=from..through
private fun PeriodStats.rangeLabel()="${from.dateLabel()} — ${through.dateLabel(true)}"
private fun signedPercent(diff: Long?)=if (diff==null) "Нет базы" else "${if(diff>0) "+" else ""}$diff%"
private data class MonthView(val month: PeriodStats,val previous: PeriodStats,val bars: List<PeriodStats>,val tips: List<Insight>)
@Composable fun AnalyticsPage() {
    val b=book
    val ui=nav
    val a=b.analysis
    val ym=ui.period ?: b.today.month()
    val view by produceState<MonthView?>(null,a,ym) {
        value=withContext(Dispatchers.Default) {
            val m=if (ym==b.today.month()) a.month else a.stats(ym.first(),ym.last())
            val before=ym.minusMonths(1)
            val previous=a.stats(before.first(),if(m.through==ym.last()) before.last() else min(before.last(),before.first()+m.through-m.from))
            val bars=if(ym>=b.today.month().minusMonths(5)) a.months else
                (5L downTo 0L).map { ym.minusMonths(it).let { d -> a.stats(d.first(),d.last()) } }
            MonthView(m,previous,bars,if(ym==b.today.month()) a.insights else emptyList())
        }
    }
    var selected by remember(ym) { mutableStateOf<String?>(null) }
    var allCategories by remember { mutableStateOf(false) }
    var allStores by remember { mutableStateOf(false) }
    ScrollPage("Аналитика",back=false,currency=true,actions={
        ActionIcon(Icons.Outlined.Assessment,"Финансовый отчёт",color=c.mint,filled=true) { ui.go(Page.REPORT) }
    }) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            ActionIcon(Icons.Outlined.ChevronLeft,"Месяц назад") { ui.period=ym.minusMonths(1) }
            Head(ym.label(),Modifier.clickable { ui.period=b.today.month() },19)
            ActionIcon(Icons.Outlined.ChevronRight,"Месяц вперёд",color=if(ym<b.today.month()) c.ink else c.line) { if(ym<b.today.month()) ui.period=ym.plusMonths(1) }
        }
        val result=view
        if(result==null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@ScrollPage }
        val stats=result.month
        val prev=result.previous
        if (a.operations.isEmpty()) {
            Blank("Пока нечего сравнивать","Расходы, поступления и категории появятся после добавления операций.",
                Icons.Outlined.PieChartOutline,"Открыть выписку") { ui.go(Page.IMPORT) }
            return@ScrollPage
        }
        if(stats.missing>0 || stats.estimated>0) NoticeBox("Итоги требуют сверки",
            "Без курса · ${stats.missing}. Предварительные и оценочные · ${stats.estimated}.") { ui.go(Page.RATES) }
        CardBox {
            Head("Структура расходов")
            if(stats.categories.isEmpty()) { Gap(10); Hint("За этот период расходов нет") }
            else {
                if(!b.hidden) {
                    Gap(12)
                    Ring(stats,selected) { id ->
                        if (selected==id) ui.history(Filter(categoryId=id,start=stats.from,end=stats.through))
                        else selected=id
                    }
                    Gap(7)
                    Hint("Коснитесь сектора дважды, чтобы открыть покупки")
                } else Hint("Суммы скрыты")
                Gap(8)
                val cats=stats.categories
                val displayed=if(allCategories) cats else cats.take(5)
                for (part in displayed) {
                    val cat=a.category(part.id)
                    val money=b.money(part.amount)
                    val percent=if(stats.spent>0L && !b.hidden) " · ${part.amount.portion(100,stats.spent)}%" else ""
                    ItemRow(cat.name,subtitle="${part.count.operationsText()}$percent",icon=iconOf(cat.icon),tint=tone(cat.color),value=money,
                        valueColor=if(selected==part.id)c.mint else c.ink) {
                        val ids=stats.operations.filter { a.hasCategory(it,part.id) && (it.kind==Kind.REFUND || (a.value(it) ?: 0L)<0) }.mapTo(hashSetOf()) { it.id }
                        ui.inspect(Detail(cat.name,"Сумма частей категории с учётом возвратов",money,stats.daysUntil(),ids,categoryId=cat.id)) {
                            ui.history(Filter(ids=ids,title=cat.name))
                        }
                    }
                }
                if(cats.size>5) Link(if(allCategories) "Свернуть" else "Ещё ${(cats.size-5).countText("категория","категории","категорий")}") { allCategories=!allCategories }
            }
        }
        SummaryCard(stats,prev)
        CardBox {
            Head("Доходы и расходы")
            Gap(6)
            Row(horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Hint("●  Доходы",color=c.green); Hint("●  Расходы",color=c.red)
            }
            if(!b.hidden) {
                Gap(9)
                MonthBars(result.bars,ym) { selectedMonth ->
                    if(selectedMonth!=ym) ui.period=selectedMonth else ui.history(Filter(start=stats.from,end=stats.through))
                }
                Gap(15); Hair(); Gap(16)
                Hint("Движение по дням")
                val income=stats.daysUntil().map { Datum(it,stats.incomeByDay[it] ?: 0L) }
                val spend=stats.daysUntil().map { Datum(it,stats.days[it] ?: 0L) }
                Trace(income,"Зелёный график доходов и красный график расходов",Modifier.height(125.dp),color=c.green,
                    fill=false,second=spend,zero=true) { day -> ui.history(Filter(start=day,end=day)) }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Hint(stats.from.dateLabel()); Hint(stats.through.dateLabel())
                }
            } else Hint("Графики скрыты")
        }
        if(!b.hidden) CardBox {
            Head("Календарь расходов"); Gap(6)
            Hint("Чем ярче день, тем больше потрачено"); Gap(16)
            Heatmap(ym,stats,b.today) { day -> ui.history(Filter(start=day,end=day)) }
            Gap(16); Hair(); Gap(14); Head("По дням недели",size=16); Gap(9)
            val max=stats.byWeekday.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            for ((i,value) in stats.byWeekday.withIndex()) {
                val label=DayOfWeek.of(i+1).getDisplayName(java.time.format.TextStyle.SHORT,ru)
                Row(Modifier.fillMaxWidth().clip(smallShape).clickable {
                    val ids=stats.operations.filter { t -> t.day.date().dayOfWeek.value==i+1 &&
                        (t.kind==Kind.REFUND || (a.value(t) ?: 0L)<0) }.mapTo(hashSetOf()) { it.id }
                    ui.inspect(Detail(label,"Расходы за дни недели, с учётом возвратов",b.money(value),stats.daysUntil(),ids)) {
                        ui.history(Filter(ids=ids,title=label))
                    }
                }.heightIn(min=41.dp),verticalAlignment=Alignment.CenterVertically) {
                    Txt(label,Modifier.width(32.dp),14,c.quiet)
                    SplitBar(value.toFloat()/max,c.blue,Modifier.weight(1f))
                    Txt(b.money(value),Modifier.widthIn(min=94.dp).padding(start=8.dp),13,align=TextAlign.End)
                }
            }
        }
        if(stats.stores.isNotEmpty()) CardBox {
            Head("Частые получатели"); Gap(6)
            Hint("По сумме расходов")
            for (row in stats.stores.take(if(allStores) 50 else 5)) {
                ItemRow(row.id,subtitle="Операций · ${row.count}",value=b.money(row.amount),chevron=true) {
                    val key=canonicalName(row.id)
                    val ids=stats.operations.filter { canonicalName(it.merchant)==key && (it.kind==Kind.REFUND || (a.value(it) ?: 0L)<0) }.mapTo(hashSetOf()) { it.id }
                    ui.inspect(Detail(row.id,"Сумма у получателя с нормализованным названием",b.money(row.amount),stats.daysUntil(),ids)) {
                        ui.history(Filter(ids=ids,title=row.id))
                    }
                }
            }
            if(stats.stores.size>5) Link(if(allStores)"Свернуть" else "Показать больше") { allStores=!allStores }
        }
        if(stats.expensive.isNotEmpty()) CardBox {
            Head("Крупнейшие покупки"); Gap(6)
            stats.expensive.take(5).forEach { TxRow(it,true) }
        }
        if(!b.hidden && result.tips.isNotEmpty()) {
            Head("Наблюдения")
            result.tips.forEach { InsightBox(it) }
        }
        MainButton("Финансовый отчёт",Modifier.fillMaxWidth(),Icons.Outlined.Assessment) { ui.go(Page.REPORT) }
    }
}
@Composable private fun SummaryCard(stats: PeriodStats,previous: PeriodStats) {
    val b=book
    val ui=nav
    val a=b.analysis
    CardBox {
        Head("Итоги периода"); Gap(4); Hint(stats.rangeLabel()); Gap(7)
        for(income in listOf(true,false)) {
            val amount=if(income) stats.income else stats.spent
            val change=percentChange(amount,if(income) previous.income else previous.spent)
            Metric(if(income)"Доходы" else "Расходы",b.money(amount),tint=if(income)c.green else c.red,
                note=if(b.hidden) null else signedPercent(change),detail=b.flowDetail(stats,income)) {
                ui.history(Filter(ids=b.flowDetail(stats,income).ids,title=if(income)"Доходы" else "Расходы"))
            }
        }
        Hair()
        val totals=stats.operations.mapTo(hashSetOf()) { it.id }
        Metric("Разница",b.money(stats.net),emphasis=true,detail=Detail("Разница","Доходы − чистые расходы",b.money(stats.net),stats.daysUntil(),totals))
        val percent=if (b.hidden) "••••" else stats.savingsPercent?.let { "$it%" } ?: "Нет дохода"
        Metric("Доля накоплений",percent,detail=Detail("Доля накоплений","Разница / доход × 100%",percent,stats.daysUntil(),totals))
        Metric("Средний чек",b.money(stats.average),detail=Detail("Средний чек","Списания до возвратов ÷ число покупок (${stats.count})",b.money(stats.average),
            stats.daysUntil(),stats.operations.filter { (a.value(it) ?: 0L)<0L }.mapTo(hashSetOf()) { it.id }))
        Metric("Комиссии",b.money(stats.fees),detail=Detail("Комиссии","Операции с типом или категорией комиссии",b.money(stats.fees),
            stats.daysUntil(),stats.operations.filter { it.kind==Kind.FEE || it.categoryId=="fees" }.mapTo(hashSetOf()) { it.id })) {
            ui.history(Filter(start=stats.from,end=stats.through,categoryId="fees"))
        }
        Metric("Возвраты",b.money(stats.refunds),detail=Detail("Возвраты","Возвраты уменьшают расход",b.money(stats.refunds),
            stats.daysUntil(),stats.operations.filter { it.kind==Kind.REFUND }.mapTo(hashSetOf()) { it.id })) {
            ui.history(Filter(start=stats.from,end=stats.through,kind=Kind.REFUND))
        }
        Gap(8)
        Hint("Сравнение с периодом ${previous.rangeLabel()}. Возвраты уже вычтены из расходов.")
        if (stats.through==b.today && stats.from==b.today.month().first()) {
            val pace=stats.spent.portion(b.today.month().lengthOfMonth().toLong(),b.today.date().dayOfMonth.toLong())
            Metric("До конца месяца",b.money(pace),note="Оценка при текущем темпе",detail=Detail("Прогноз расходов",
                "Расходы / прошедшие дни × длина месяца",b.money(pace),stats.daysUntil(),b.flowDetail(stats,false).ids))
        }
    }
}
@Composable fun ReportPage() {
    val b=book
    val ui=nav
    val a=b.analysis
    val m=ui.period ?: b.today.month()
    var start by remember { mutableLongStateOf(m.first()) }
    var end by remember { mutableLongStateOf(minOf(b.today,m.last())) }
    val data by produceState<Pair<PeriodStats,PeriodStats>?>(null,b,start,end) {
        value=withContext(Dispatchers.Default) {
            val length=end-start+1
            a.stats(start,end) to a.stats(start-length,start-1)
        }
    }
    ScrollPage("Финансовый отчёт",currency=true) {
        CardBox {
            Row(Modifier.fillMaxWidth()) {
                DateButton("С",start,Modifier.weight(1f)) { start=minOf(it,end) }
                DateButton("По",end,Modifier.weight(1f)) { end=it.coerceIn(start,b.today) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Chip("Месяц") { start=b.today.month().first();end=b.today }
                Chip("30 дней") { start=b.today-29;end=b.today }
                Chip("Год") { start=b.today.date().minusYears(1).day()+1;end=b.today }
                Chip("Всё время") { start=a.transactions.lastOrNull()?.day ?: b.today;end=b.today }
            }
        }
        val stats=data
        if(stats!=null) {
            val cur=stats.first
            val prev=stats.second
            SummaryCard(cur,prev)
            if (cur.missing>0) NoticeBox("Неполная сумма","Не хватает курсов · ${cur.missing}") { ui.go(Page.RATES) }
            if(cur.categories.isNotEmpty()) CardBox {
                Head("Изменения по категориям")
                Gap(8)
                for (category in cur.categories) {
                    val old=prev.categories.find { it.id==category.id }?.amount ?: 0L
                    val cat=a.category(category.id)
                    ItemRow(cat.name,subtitle=if(b.hidden) "••••" else signedPercent(percentChange(category.amount,old)),
                        icon=iconOf(cat.icon),tint=tone(cat.color),value=b.money(category.amount)) {
                        ui.history(Filter(start=start,end=end,categoryId=cat.id))
                    }
                }
            }
            MainButton("Операции периода",Modifier.fillMaxWidth(),Icons.AutoMirrored.Outlined.ReceiptLong) { ui.history(Filter(start=start,end=end)) }
        }
    }
}
