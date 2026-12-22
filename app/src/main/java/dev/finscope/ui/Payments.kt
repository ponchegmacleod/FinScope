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


val Level.title get()=when(this) {
    Level.REQUIRED -> "Обязательные"
    Level.PROBABLE -> "Вероятно обязательные"
    Level.OPTIONAL -> "Регулярные необязательные"
    Level.INCOME -> "Ожидаемые доходы"
    Level.DISABLED -> "Отключённые"
}
fun Level.single()=when(this) {
    Level.REQUIRED -> "Обязательный"
    Level.PROBABLE -> "Вероятно обязательный"
    Level.OPTIONAL -> "Необязательный"
    Level.INCOME -> "Ожидаемое поступление"
    Level.DISABLED -> "Прогноз отключён"
}
@Composable fun DueRow(d: Due,showDate: Boolean=true) {
    val b=book
    val ui=nav
    val p=d.payment
    val cat=b.data.category(p.categoryId)
    val sub=buildList {
        if(showDate) add(d.day.dayTitle(b.today))
        if(d.paid) add(if(d.income) "Получено" else "Оплачено")
        else add(when(p.level) {
            Level.PROBABLE -> "Вероятный"; Level.OPTIONAL -> "По желанию"; Level.REQUIRED -> "Обязательный"
            Level.INCOME -> "Доход"; else -> "Отключён"
        })
    }.joinToString(" · ")
    ItemRow(p.name,subtitle=sub,icon=iconOf(cat.icon),tint=tone(cat.color),value=b.money(d.equivalent),valueColor=if(d.paid)c.quiet else if(d.income)c.green else c.ink) {
        ui.show { PaymentInfo(p.id,d.day) }
    }
}
@Composable fun Payments() {
    val b=book
    val ui=nav
    val f=b.forecast
    val month=f.nextMonth
    var scope by remember { mutableIntStateOf(0) }
    ScrollPage("Регулярные платежи",currency=true,actions={
        ActionIcon(Icons.Outlined.Add,"Добавить платёж",color=c.mint,filled=true) {
            if(b.data.accounts.isEmpty()) ui.go(Page.ACCOUNTS) else ui.show { PaymentEditor() }
        }
    }) {
        CardBox {
            Head(month.label())
            Gap(10)
            for (level in listOf(Level.REQUIRED,Level.PROBABLE,Level.OPTIONAL,Level.INCOME)) {
                val rows=f.next.filter { !it.paid && it.payment.level==level }
                val result=b.money(rows.sumOf { it.equivalent ?: 0L })
                Metric(level.title,result,tint=if(level==Level.INCOME)c.green else c.ink,
                    detail=b.eventsDetail(f.next,level))
            }
            Hair()
            Metric("С учётом вероятных",b.money(f.nextRequired+f.nextProbable),emphasis=true,tint=c.mint,detail=b.nextDetail())
            Metric("Запас на колебания",b.money(f.recommendedReserve),note="До верхней границы оценок",detail=b.nextDetail(reserve=true))
            if(f.nextMissing>0) Hint("В итог не вошли платежи без курса · ${f.nextMissing}",color=c.amber)
        }
        if (f.historyInsufficient) NoticeBox("Мало истории","Добавьте выписки хотя бы за два месяца. Для более точного прогноза желательно 6–12.")
        Chips(listOf(0,1,2),scope,{ listOf("Все","Подписки","Следующий месяц")[it] }) { scope=it }
        if(scope==2) {
            if(f.next.isEmpty()) Blank("Нет платежей","Обязательства можно добавить кнопкой «+».")
            else CardBox { f.next.forEach { DueRow(it) } }
        } else {
            val groups=f.series.filter { scope==0 || it.payment.categoryId=="subs" }.groupBy { it.payment.level }
            if(groups.isEmpty()) Blank("Не нашли регулярных платежей","Заполните историю или добавьте платёж вручную.",Icons.Outlined.CalendarToday)
            for(level in Level.entries) {
                val list=groups[level].orEmpty()
                if(list.isEmpty()) continue
                Head(level.title)
                CardBox {
                    list.forEachIndexed { i,series ->
                        val p=series.payment
                        val next=f.upcoming.firstOrNull { it.payment.id==p.id }
                        val cat=b.data.category(p.categoryId)
                        if (i>0) Hair()
                        ItemRow(p.name,subtitle=(next?.day?.dateLabel(true) ?: "Нет будущей даты")+" · ${p.confidence}%",
                            icon=iconOf(cat.icon),tint=tone(cat.color),value=b.money(b.asOf(p.amount,p.currency)),
                            valueColor=if(level==Level.INCOME)c.green else c.ink) { ui.show { PaymentInfo(p.id,next?.day) } }
                    }
                }
            }
        }
        Hint("Продукты, топливо и другие повседневные траты отдельно входят в расчёт бюджета. Разовые покупки не становятся подписками из-за одной большой суммы.")
    }
}
@Composable fun PaymentInfo(id: String,day: Long?) {
    val b=book
    val ui=nav
    val model=vm
    val series=b.forecast.series.firstOrNull { it.payment.id==id } ?: return
    val p=series.payment
    val due=b.forecast.dues.firstOrNull { it.payment.id==id && it.day==day }
    val cat=b.data.category(p.categoryId)
    val l=b.data
    val manual=l.recurring.any { it.id==p.id }
    val entries=series.history.asReversed()
    val explanation=Detail(p.name,p.reason,b.money(p.amount,p.currency),ids=entries.mapTo(hashSetOf()) { it.id },
        confidence=p.confidence,note=p.cadence.title,seriesId=p.id,lines=listOf(
            "Наблюдений" to entries.size.toString(),"Ожидание" to b.money(p.amount,p.currency),
            "Нижняя оценка" to b.money(p.low,p.currency),"Верхняя оценка" to b.money(p.high,p.currency)))
    var expand by remember { mutableStateOf(false) }
    fun store(next: RecurringPayment)=model.edit(ui::close) { it.data.copy(recurring=it.data.recurring.put(next,RecurringPayment::id)) }
    Sheet(p.name) {
        Tag(p.level.single(),color=if(p.level==Level.PROBABLE) c.amber else c.mint)
        Gap(15)
        Figure(b.money(p.amount,p.currency),Modifier.clickable { ui.inspect(explanation) {
                ui.show { PaymentEditor(p) }
            } },size=32)
        if(p.currency!=b.code) Hint("≈ "+b.money(b.asOf(p.amount,p.currency)))
        Gap(14)
        Metric("Категория",cat.name)
        Metric("Счёт",l.account(p.accountId)?.name.orEmpty())
        Metric("Период",p.cadence.title)
        if(due!=null) Metric(if(due.paid) "Учтено" else "Ожидаемая дата",due.day.formatted(),tint=c.mint,detail=explanation)
        p.endDay?.let { Metric("Дата окончания",it.formatted()) }
        Metric("Диапазон",if(p.low==p.high) b.money(p.amount,p.currency) else
            b.money(p.low,p.currency)+" – "+b.money(p.high,p.currency),detail=explanation)
        Metric("Уверенность","${p.confidence}%",detail=explanation)
        Hint(p.reason); Gap(9)
        if(due?.match!=null) {
            Hint("Есть совпадающая операция")
            TxRow(due.match!!,true)
        }
        if(due!=null) MainButton(when {
            due.paid -> "Вернуть в прогноз"
            due.income -> "Отметить полученным"
            else -> "Уже оплачено"
        },Modifier.fillMaxWidth(),secondary=due.paid) {
            model.edit(ui::close) {
                val event=PaymentOccurrence(id,due.day,!due.paid,due.match?.id)
                it.data.copy(occurrences=it.data.occurrences.put(event,PaymentOccurrence::id))
            }
        }
        if(due!=null && !due.paid) { Gap(7); Hint("Отметка меняет только прогноз. Само движение должно быть в истории или остатке.") }
        Gap(11)
        if(p.level in listOf(Level.PROBABLE,Level.OPTIONAL)) {
            MainButton("Подтвердить обязательный",Modifier.fillMaxWidth(),Icons.Outlined.CheckCircleOutline) {
                store(p.copy(level=Level.REQUIRED,reason="Подтверждён пользователем. "+p.reason))
            }
            Gap(9)
        }
        MainButton("Изменить сумму и дату",Modifier.fillMaxWidth(),Icons.Outlined.Edit,secondary=true) { ui.show { PaymentEditor(p) } }
        if(p.level!=Level.DISABLED) {
            Link(if(p.categoryId=="subs") "Подписка отменена" else "Отключить прогноз",color=c.red) {
                store(p.copy(level=Level.DISABLED,key=p.seriesKey()))
            }
        }
        if(manual) Link(if(p.level==Level.DISABLED || p.key.isNotBlank()) "Снять ручную настройку" else "Удалить платёж",color=c.red) {
            ui.show { Confirm("Удалить настройку?","История операций сохранится. Алгоритм сможет снова распознать серию.") {
                model.edit { info -> info.data.copy(recurring=info.data.recurring.filterNot { it.id==id },
                    occurrences=info.data.occurrences.filterNot { it.paymentId==id }) }
            } }
        }
        Gap(10); Head("История · ${entries.size}",size=17)
        if(entries.isEmpty()) Hint("Совпадений пока нет")
        for (t in entries.take(if(expand) 60 else 5)) TxRow(t,true)
        if(entries.size>5) Link(if(expand)"Свернуть" else "Показать историю") { expand=!expand }
    }
}
@Composable fun PaymentEditor(payment: RecurringPayment?=null,source: Transaction?=null) {
    val b=book
    val ui=nav
    val model=vm
    val l=b.data
    var name by remember { mutableStateOf(payment?.name ?: source?.merchant.orEmpty()) }
    var account by remember { mutableStateOf(payment?.accountId ?: source?.accountId ?: l.accounts.first().id) }
    var code by remember { mutableStateOf(payment?.currency ?: source?.currency ?: l.account(account)!!.currency) }
    var amount by remember { mutableStateOf((payment?.amount ?: source?.amount?.let { abs(it) })?.decimal(code).orEmpty()) }
    var level by remember { mutableStateOf(payment?.level ?: if(source?.kind==Kind.INCOME) Level.INCOME else Level.REQUIRED) }
    var cat by remember { mutableStateOf(payment?.categoryId ?: source?.categoryId ?: "other") }
    var cadence by remember { mutableStateOf(payment?.cadence ?: Cadence.MONTH) }
    var date by remember { mutableLongStateOf(payment?.firstDay ?: source?.day ?: b.today) }
    var end by remember { mutableStateOf(payment?.endDay) }
    val parsed=minor(amount,code)
    Sheet(if(payment==null) "Новый платёж" else "Изменить прогноз") {
        FieldBox("Название",name) { name=it }
        Select("Тип",Level.entries,level,{ it.single() }) { level=it }
        Select("Счёт",l.accounts.map { it.id },account,{ l.account(it)?.let(b::accountLabel).orEmpty() }) {
            account=it;code=l.account(it)!!.currency
        }
        Select("Валюта",isoCodes,code,{ it }) { code=it }
        AmountBox("Сумма · $code",amount) { amount=it }
        Select("Категория",l.categories.map { it.id },cat,{ l.category(it).name }) { cat=it }
        Select("Периодичность",Cadence.entries,cadence,{ it.title }) { cadence=it }
        DateButton("Первый платёж или новая дата",date) { date=it }
        Toggle("Ограничить срок",end!=null) { end=if(it) date.date().plusYears(1).day() else null }
        if(end!=null) DateButton("Окончание включительно",end!!) { end=it }
        Gap(14)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=name.isNotBlank() && parsed!=null && parsed>0 && (end ?: date)>=date) {
            val p=RecurringPayment(id=payment?.id ?: uid(),name=clean(name),accountId=account,amount=parsed!!,
                currency=code,firstDay=date,cadence=cadence,level=level,endDay=end,categoryId=cat,
                key=payment?.seriesKey()?.takeIf { account==payment.accountId && (level==Level.INCOME)==(payment.level==Level.INCOME) }.orEmpty(),
                reason=if(payment!=null)"Сумма и даты уточнены вручную" else "Добавлено вручную")
            model.edit(ui::close) { it.data.copy(recurring=it.data.recurring.put(p,RecurringPayment::id)) }
        }
    }
}
