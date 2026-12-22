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
import kotlinx.coroutines.delay

fun Book.bankLabel(account: Account?)=account?.let { data.bank(it.bankId)?.name } ?: "Счёт"
fun Book.accountLabel(a: Account)=bankLabel(a)+" · "+a.name+" · "+a.currency
fun Book.txTitle(t: Transaction)=when {
    t.kind==Kind.VOID -> "Отмена"
    analysis.isInternal(t) -> "Внутренний перевод"
    t.pending -> "Ожидает подтверждения выпиской"
    t.approximate -> "Расчётное списание"
    else -> t.kind.title
}
fun Book.txAmount(t: Transaction): Long?=if(t.kind==Kind.VOID) t.amount else analysis.rates.movement(t)
@Composable fun TxRow(t: Transaction,showDay: Boolean=false,selected: Boolean?=null,click: (()->Unit)?=null) {
    val ui=nav
    val b=book
    val a=b.analysis
    val internal=a.isInternal(t)
    val category=b.data.category(if(internal) "transfer" else t.categoryId)
    val raw=t.originalAmount ?: b.txAmount(t)
    val source=if (t.originalAmount==null) t.currency else t.originalCurrency
    val sum=b.txAmount(t)
    val tint=when {
        internal || t.kind==Kind.VOID -> c.quiet
        (sum ?: raw ?: 0L)>0L -> c.green
        else -> c.ink
    }
    val prefix=if ((raw ?: 0L)>0 && !b.hidden) "+" else ""
    val sub=buildList {
        if(showDay) add(t.day.dayTitle(b.today)) else if(t.minute>=0) add(t.minute.timeLabel())
        add(b.bankLabel(a.accountMap[t.accountId]))
    }.joinToString(" · ")
    Row(Modifier.fillMaxWidth().clip(smallShape).clickable(onClick=click ?: { ui.show { TxInfo(t.id) } })
        .padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        if(selected!=null) Checkbox(selected,onCheckedChange=null,modifier=Modifier.size(24.dp))
        else DotIcon(iconOf(category.icon),tone(category.color),40)
        Column(Modifier.weight(1f)) {
            Txt(t.merchant,size=15,weight=FontWeight.SemiBold,lines=1)
            Gap(3)
            Txt(sub,size=12,color=c.quiet,lines=1)
            if(t.pending || t.kind==Kind.VOID || t.approximate || a.splits.containsKey(t.id)) {
                Txt(if (a.splits.containsKey(t.id) && !t.pending && !t.approximate) "По нескольким категориям" else b.txTitle(t),
                    size=12,color=if(t.pending || t.approximate) c.amber else c.quiet,lines=2)
            }
        }
        Column(Modifier.widthIn(max=144.dp),horizontalAlignment=Alignment.End) {
            Txt(prefix+b.money(raw,source),size=15,color=tint,weight=FontWeight.SemiBold,align=TextAlign.End,lines=2)
            if((b.code!=source || source!=t.currency) && t.kind!=Kind.VOID)
                Txt((if(t.approximate || b.code!=t.currency) "≈ " else "")+b.money(a.value(t)),size=12,color=c.quiet,align=TextAlign.End,lines=2)
        }
    }
}

private data class Results(val items: List<Transaction>,val sum: Long,val missing: Int)
private fun filtered(b: Book,f: Filter): Results {
    val a=b.analysis
    val query=normalize(f.search)
    val matching=b.data.categories.filter { it.parentId==f.categoryId && f.categoryId!=null }.map { it.id }
    val subset=a.transactions.filter { t ->
        (f.ids==null || t.id in f.ids) && (f.bankId==null || a.accountMap[t.accountId]?.bankId==f.bankId) &&
        (f.accountId==null || t.accountId==f.accountId) &&
        (f.categoryId==null || a.hasCategory(t,f.categoryId) || matching.any { a.hasCategory(t,it) }) &&
        (f.code==null || f.code==t.originalCurrency || f.code==t.currency) &&
        (f.kind==null || if(a.isInternal(t)) f.kind==Kind.TRANSFER else t.kind==f.kind) &&
        (!f.pending || t.pending) && (f.start==null || t.day>=f.start) && (f.end==null || t.day<=f.end) &&
        (query.isBlank() || query in normalize("${t.merchant} ${t.description} ${t.note} ${t.mcc} ${a.category(t.categoryId).name} ${t.cardLast4} ${t.amount?.decimal(t.currency)}"))
    }
    return Results(subset,subset.filter(a::isOperating).sumOf { a.value(it) ?: 0L },subset.count { a.value(it)==null })
}

@Composable fun History() {
    val b=book
    val ui=nav
    val model=vm
    val f=ui.filters
    var select by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    val list=rememberLazyListState()
    val result by produceState<Results?>(null,b,f) {
        if(f.search.isNotEmpty()) delay(160)
        value=withContext(Dispatchers.Default) { filtered(b,f) }
    }
    LaunchedEffect(f) { list.scrollToItem(0); selected=emptySet() }
    Column(Modifier.fillMaxSize()) {
        Top("Операции",currency=true) {
            ActionIcon(if(select) Icons.Outlined.Close else Icons.Outlined.Checklist,if(select) "Снять выделение" else "Выбрать несколько") {
                select=!select; selected=emptySet()
            }
            ActionIcon(Icons.Outlined.Add,"Добавить операцию",color=c.mint,filled=true) {
                if(b.data.accounts.isEmpty()) ui.go(Page.ACCOUNTS) else ui.show { TxEditor() }
            }
        }
        Row(Modifier.padding(horizontal=17.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FieldBox("Поиск по операциям",f.search,Modifier.weight(1f)) { ui.filters=f.copy(search=it) }
            ActionIcon(Icons.Outlined.Tune,"Фильтры",color=if(f!=Filter()) c.mint else c.ink,filled=true) { ui.show { FilterSheet() } }
        }
        if(select) {
            Row(Modifier.fillMaxWidth().padding(horizontal=17.dp),verticalAlignment=Alignment.CenterVertically) {
                Link("Все") { selected=result?.items.orEmpty().mapTo(hashSetOf()) { it.id } }
                Spacer(Modifier.weight(1f))
                Link("Изменить категорию · ${selected.size}") {
                    if(selected.isNotEmpty()) ui.show { ChooseCategory(selected) { select=false; selected=emptySet() } }
                    else model.notify("Выберите хотя бы одну операцию")
                }
            }
        } else if (f!=Filter()) Row(Modifier.fillMaxWidth().padding(horizontal=17.dp),verticalAlignment=Alignment.CenterVertically) {
            Hint(f.title.ifBlank { "Фильтры применены" },Modifier.weight(1f))
            Link("Сбросить") { ui.filters=Filter() }
        }
        val r=result
        if(r==null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
        if(r.items.isEmpty()) {
            Box(Modifier.padding(17.dp)) {
                if (f!=Filter()) Blank("Совпадений нет","Проверьте текст или измените фильтры.",Icons.Outlined.Search,"Сбросить") { ui.filters=Filter() }
                else Blank("Нет операций","Импортируйте историю или добавьте операцию вручную.",action="Импортировать") { ui.go(Page.IMPORT) }
            }
        } else LazyColumn(Modifier.fillMaxSize(),list,contentPadding=PaddingValues(start=17.dp,end=17.dp,bottom=if(Edition.lab) 90.dp else 22.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical=11.dp).tappable(if(Edition.lab) ({
                    ui.inspect(Detail("Итог выборки","Сумма движений без переводов и отмен",b.money(r.sum),
                        ids=r.items.filter(b.analysis::isOperating).mapTo(hashSetOf()) { it.id }))
                }) else null),verticalAlignment=Alignment.CenterVertically) {
                    Hint("${r.items.size.operationsText()} · без переводов",Modifier.weight(1f))
                    Txt(b.money(r.sum),size=14,weight=FontWeight.Medium)
                }
                if(r.missing>0) NoticeBox("Без курса · ${r.missing.operationsText()}") { ui.go(Page.RATES) }
            }
            itemsIndexed(r.items,key={_,t -> "tx-"+t.id }) { i,t ->
                if(i==0 || r.items[i-1].day!=t.day) {
                    Gap(12); Head(t.day.dayTitle(b.today),size=16); Gap(3)
                } else Hair()
                TxRow(t,selected=if(select) t.id in selected else null) {
                    if(select) selected=if (t.id in selected) selected-t.id else selected+t.id
                    else ui.show { TxInfo(t.id) }
                }
            }
        }
    }
}

@Composable private fun FilterSheet() {
    val ui=nav
    val b=book
    val l=b.data
    var f by remember { mutableStateOf(ui.filters) }
    val all="Все"
    Sheet("Фильтры") {
        Select("Банк",listOf(null)+l.banks.map { it.id },f.bankId,{ it?.let(l::bank)?.name ?: all }) { f=f.copy(bankId=it,accountId=null) }
        Select("Счёт",listOf(null)+l.accounts.filter { f.bankId==null || it.bankId==f.bankId }.map { it.id },f.accountId,
            { it?.let(l::account)?.let(b::accountLabel) ?: all }) { f=f.copy(accountId=it) }
        Select("Категория",listOf(null)+l.categories.map { it.id },f.categoryId,
            { it?.let(l::category)?.name ?: all }) { f=f.copy(categoryId=it) }
        Select("Валюта",listOf(null)+remember(l) { l.usedCurrencies().sorted() },f.code,{ it ?: all }) { f=f.copy(code=it) }
        Select("Тип",listOf(null)+Kind.entries,f.kind,{ it?.title ?: all }) { f=f.copy(kind=it) }
        Toggle("Ожидают подтверждения",f.pending) { f=f.copy(pending=it) }
        Row(Modifier.fillMaxWidth()) {
            DateButton("С",f.start ?: b.today.month().first(),Modifier.weight(1f)) { f=f.copy(start=it) }
            DateButton("По",f.end ?: b.today,Modifier.weight(1f)) { f=f.copy(end=it) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            Chip("Всё время",active=f.start==null && f.end==null) { f=f.copy(start=null,end=null) }
            Chip("Этот месяц") { f=f.copy(start=b.today.month().first(),end=b.today) }
            Chip("30 дней") { f=f.copy(start=b.today-29,end=b.today) }
        }
        Gap(15)
        MainButton("Показать операции",Modifier.fillMaxWidth(),enabled=(f.start ?: -999999L)<=(f.end ?: 999999L)) {
            ui.filters=f; ui.close()
        }
        Link("Очистить фильтры") { f=Filter() }
    }
}

@Composable fun TxInfo(id: String) {
    val b=book
    val ui=nav
    val model=vm
    val t=b.tx(id) ?: return
    val account=b.data.account(t.accountId) ?: return
    val a=b.analysis
    val category=a.category(t.categoryId)
    val other=b.data.transfers.find { it.creditId==id || it.debitId==id }
    val pairedId=if(other?.creditId==id) other.debitId else other?.creditId
    val raw=t.originalAmount
    val quoteCode=if(t.useOriginalPrice()) t.originalCurrency else t.currency
    val quote=a.rates.rate(quoteCode,b.code,t.day)
    Sheet("Операция") {
        DotIcon(iconOf(category.icon),tone(category.color),48); Gap(12)
        Head(t.merchant,size=21)
        Gap(8)
        Figure(b.money(b.txAmount(t),t.currency,false),size=32,color=if((t.amount ?: 0)>0) c.green else c.ink)
        Gap(10)
        Tag(b.txTitle(t),color=if(t.pending || t.approximate) c.amber else c.mint)
        Gap(12); Hair(); Gap(8)
        if(raw!=null) Metric("Покупка / оригинал",b.money(raw,t.originalCurrency))
        Metric(if (t.approximate) "Оценка по счёту" else if((t.amount ?: 0)>0) "Зачислено" else "Списано",
            b.money(b.txAmount(t),t.currency),detail=Detail("Сумма по счёту",if(t.approximate) "Исходная цена × курс на дату операции" else "Фактическое движение по счёту",ids=setOf(id)))
        Metric("В итогах",if(a.isInternal(t)) "Перевод" else b.money(a.value(t)),detail=Detail("Эквивалент",
            "Приоритет у фактического списания. Для оценки берётся исторический курс.",b.money(a.value(t)),ids=setOf(id)))
        if(t.rate!=null && !b.hidden) Metric("Курс покупки","${t.rate} ${t.currency}",note="${t.rateSource.orEmpty()} · ${t.rateDay?.formatted().orEmpty()}",
            detail=Detail("Курс покупки","Модуль движения по счёту ÷ модуль цены покупки в исходной валюте. При оценке сохраняется использованный курс.",ids=setOf(id)))
        if (b.code!=quoteCode && quote!=null && !b.hidden) Metric("Курс аналитики",quote.factor.setScale(6,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
            note="${quote.path} · ${quote.source} · ${quote.day.formatted()}",
            detail=b.conversionDetail("Курс аналитики",if(t.useOriginalPrice()) t.originalAmount ?: 0L else t.amount ?: 0L,quoteCode,t.day))
        if (a.value(t)==null) NoticeBox("Нет курса для итогов","Откройте курсы валют, чтобы дополнить расчёт") { ui.go(Page.RATES) }
        Metric("Счёт",b.accountLabel(account))
        if (t.cardLast4.isNotBlank()) Metric("Карта",if (b.hidden) "••••" else "•••• ${t.cardLast4}")
        Metric("Дата","${t.day.formatted()} ${t.minute.timeLabel()}")
        t.bookingDay?.let { Metric("Дата проводки",it.formatted()) }
        if(t.mcc.isNotBlank()) Metric("MCC",t.mcc)
        t.balanceAfter?.let { Metric("Остаток",b.money(it,t.currency)) }
        Metric("Источник",when(t.source) {
            Source.MANUAL -> "Вручную"; Source.STATEMENT -> "Выписка"; Source.NOTICE -> "Уведомление"
            Source.DEMO -> "Демо"; Source.TEST -> "Тест"
        })
        if(!b.hidden && t.description.isNotBlank()) { Gap(6); Hint(t.description) }
        if(!b.hidden && t.note.isNotBlank()) { Gap(8); Txt(t.note) }
        Gap(9); Hair()
        if (other!=null) {
            b.tx(pairedId)?.let { pair ->
                ItemRow("Парная операция",subtitle=b.data.account(pair.accountId)?.name,icon=Icons.Outlined.SwapHoriz,value=b.money(pair.amount,pair.currency)) {
                    ui.show { TxInfo(pair.id) }
                }
            }
            Link("Разорвать связь") { model.edit(ui::close) { it.data.unlink(other) } }
        } else {
            ItemRow(category.name,subtitle="Изменить категорию",icon=iconOf(category.icon),tint=tone(category.color),chevron=true) {
                ui.show { ChooseCategory(setOf(id)) {} }
            }
            val splits=a.splits[id].orEmpty()
            splits.forEach { Metric(a.category(it.categoryId).name,b.money(it.amount,t.currency)) }
            if(t.kind==Kind.EXPENSE && (t.amount ?: 0)<0) {
                Link(if(splits.isEmpty()) "Разделить покупку" else "Изменить распределение") { ui.show { SplitEditor(t) } }
                Link("Записать возврат") { ui.show { TxEditor(refund=t) } }
            }
            if (t.kind==Kind.INCOME || t.kind==Kind.EXPENSE) Link("Сделать регулярным") { ui.show { PaymentEditor(source=t) } }
            if(b.data.accounts.size>1 && t.kind in listOf(Kind.EXPENSE,Kind.INCOME,Kind.TRANSFER))
                Link("Связать со своим переводом") { ui.show { LinkEditor(t.id) } }
        }
        t.relatedId?.let { related -> if (b.tx(related)!=null) Link("Связанная операция") { ui.show { TxInfo(related) } } }
        Gap(10)
        if(other==null) MainButton("Редактировать",Modifier.fillMaxWidth(),Icons.Outlined.Edit,secondary=true) { ui.show { TxEditor(original=t) } }
        Gap(8)
        Link(if (other==null) "Удалить операцию" else "Удалить обе стороны перевода",color=c.red) {
            ui.show { Confirm("Удалить запись?","Остаток и отчёты будут пересчитаны. Связанные комиссии тоже будут удалены.") {
                model.edit { info -> var l=info.data.withoutTransaction(id); if (pairedId!=null) l=l.withoutTransaction(pairedId); l }
            } }
        }
    }
}

@Composable fun ChooseCategory(ids: Set<String>,after: ()->Unit) {
    val b=book
    val ui=nav
    val model=vm
    val t=b.tx(ids.first())
    var save by remember { mutableStateOf(false) }
    Sheet("Категория") {
        if(ids.size==1) Toggle("Запомнить для будущих операций",save,t?.merchant) { save=it }
        if (b.data.splits.any { it.transactionId in ids }) NoticeBox("Распределение по категориям заменится одной категорией")
        b.data.categories.forEach { cat ->
            ItemRow(cat.name,subtitle=cat.parentId?.let { b.data.category(it).name },icon=iconOf(cat.icon),tint=tone(cat.color),
                value=if(t?.categoryId==cat.id && ids.size==1) "✓" else null) {
                model.edit({ after();ui.close() }) { it.data.categorize(ids,cat.id,save) }
            }
        }
    }
}
@Composable private fun SplitEditor(t: Transaction) {
    val b=book
    val ui=nav
    val model=vm
    val existing=b.analysis.splits[t.id].orEmpty()
    val total=abs(t.amount ?: 0)
    var parts by remember { mutableStateOf(existing.map { it.categoryId to it.amount.decimal(t.currency) }.ifEmpty {
        listOf(t.categoryId to (total/2).decimal(t.currency),"other" to (total-total/2).decimal(t.currency))
    }) }
    Sheet("Разделить покупку") {
        Metric("Всего",b.money(total,t.currency))
        for ((i,pair) in parts.withIndex()) {
            Head("Часть ${i+1}",size=15)
            Select("Категория",b.data.categories.map { it.id },pair.first,{ b.data.category(it).name }) { key ->
                parts=parts.toMutableList().apply { set(i,key to pair.second) }
            }
            AmountBox("Сумма · ${t.currency}",pair.second) { v -> parts=parts.toMutableList().apply { set(i,pair.first to v) } }
            if(parts.size>2) Link("Убрать часть",color=c.red) { parts=parts.toMutableList().apply { removeAt(i) } }
            Gap(8)
        }
        val parsed=parts.map { it.first to (minor(it.second,t.currency) ?: 0L) }
        val left=total-parsed.sumOf { it.second }
        Link("Добавить часть") { parts=parts+("other" to left.decimal(t.currency)) }
        Metric("Осталось",b.money(left,t.currency),tint=if(left==0L)c.green else c.amber)
        Gap(10)
        MainButton("Распределить",Modifier.fillMaxWidth(),enabled=left==0L && parsed.all { it.second>0 }) {
            model.edit(ui::close) { it.data.split(t.id,parsed) }
        }
        if(existing.isNotEmpty()) Link("Убрать разделение") {
            model.edit(ui::close) { b1 -> b1.data.copy(splits=b1.data.splits.filterNot { it.transactionId==t.id }) }
        }
    }
}
