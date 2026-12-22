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


import dev.finscope.labkit.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

private fun chooseQuick(b: Book): List<Preset> {
    val items=b.data.accounts
    val primary=items.firstOrNull { it.currency=="PLN" } ?: items.firstOrNull()
    val destination=items.firstOrNull { it.id!=primary?.id }
    val fx=items.firstOrNull { it.currency!=primary?.currency } ?: destination
    val otherBank=items.firstOrNull { it.bankId!=primary?.bankId } ?: destination
    return listOf(
        Preset("Зарплата","Зарплата","salary",Kind.INCOME,"7460"),
        Preset("Дополнительный доход","Дополнительная работа","income",Kind.INCOME,"500"),
        Preset("Покупка продуктов","Biedronka","food",amount="52,80",mcc="5411"),
        Preset("Заправка","Orlen","fuel",amount="215,75",mcc="5541"),
        Preset("Покупка в интернете","Allegro","online",amount="129,99"),
        Preset("Оплата аренды","Аренда квартиры","rent",amount="1800"),
        Preset("Коммунальный платёж","Электроэнергия и ЖКХ","utilities",amount="350"),
        Preset("Оплата кредита","Кредит · А","credit",amount="600"),
        Preset("Подписка","Spotify","subs",amount="25,99"),
        Preset("Между своими счетами","Перевод между своими счетами","transfer",Kind.TRANSFER,"500",destinationId=destination?.id),
        Preset("Международный перевод","Перевод между своими счетами","transfer",Kind.TRANSFER,"1000",fee="6",destinationId=otherBank?.id),
        Preset("Обмен валют","Обмен валют","transfer",Kind.TRANSFER,"405",destinationId=fx?.id),
        Preset("Банковская комиссия","Комиссия за обслуживание","fees",Kind.FEE,"12,50"),
        Preset("Возврат денег","Allegro","refund",Kind.REFUND,"129,99"),
        Preset("Снятие наличных","Снятие наличных","transfer",Kind.TRANSFER,"200",
            destinationId=items.firstOrNull { it.type==AccountType.CASH }?.id),
        Preset("Неизвестная операция","POS RST","other",amount="28,00"),
        Preset("Своя операция")
    ).map { it.copy(accountId=primary?.id) }
}
@Composable fun QuickPanel() {
    val b=book
    val ui=nav
    val model=vm
    ScrollPage("Быстрые действия") {
        if(b.data.accounts.isEmpty()) {
            Blank("Нужен счёт","Выберите сценарий или создайте счёт.",action="Сценарии") { ui.extra="scenes" }
            return@ScrollPage
        }
        MainButton("Случайная операция",Modifier.fillMaxWidth(),Icons.Outlined.Casino) {
            model.edit({ model.notify("Добавлена тестовая операция") }) { Simulation.randomOperation(it.data,it.today) }
        }
        val last=b.analysis.transactions.firstOrNull()
        if (last!=null) CardBox(pad=13) { Hint("Последнее движение"); TxRow(last,true) }
        CardBox(pad=13) {
            chooseQuick(b).forEachIndexed { index,item ->
                val cat=b.data.category(item.category ?: "other")
                if(index>0) Hair()
                ItemRow(item.title,icon=iconOf(cat.icon),tint=tone(cat.color),value="+",valueColor=c.mint) {
                    if (index==14 && item.destinationId==null) {
                        ui.show { Confirm("Создать кошелёк?","Средства перейдут в наличные без расхода.","Создать и продолжить",false) {
                            val code=b.data.account(item.accountId.orEmpty())?.currency ?: b.code
                            val wallet=Account(bankId=CASH,name="Кошелёк",currency=code,type=AccountType.CASH,openedDay=b.today)
                            model.edit({ ui.show { TxEditor(preset=item.copy(destinationId=wallet.id)) } }) { info ->
                                val l=info.data
                                l.copy(banks=if(l.bank(CASH)==null) l.banks+Bank(CASH,"Наличные") else l.banks,accounts=l.accounts+wallet)
                            }
                        } }
                    } else ui.show { TxEditor(preset=item) }
                }
            }
        }
    }
}

private data class NoticeCheck(val sample: String,val bank: String,val event: Notice?,val tx: Transaction?,
                               val verdict: String,val repeated: Boolean,val error: String?)
@Composable fun SimulatedNotices() {
    val ui=nav
    val model=vm
    val b=book
    val l=b.data
    val templates=TestNotices.all
    var which by remember { mutableIntStateOf(0) }
    var sample by remember { mutableStateOf(templates.first().text) }
    var bankId by remember { mutableStateOf(PKO) }
    var override by remember { mutableStateOf<String?>(null) }
    var check by remember { mutableStateOf<NoticeCheck?>(null) }
    fun bankName(id: String)=l.bank(id)?.name ?: if(id==BB)"Беларусбанк" else "PKO Bank Polski"
    ScrollPage("Симулятор уведомлений") {
        CardBox {
            Hint("Только вымышленные сообщения. Симулятор вызывает обычный обработчик без разрешения Android.")
            Gap(10)
            Select("Сценарий",templates.indices.toList(),which,{ templates[it].name }) { index ->
                which=index;sample=templates[index].text;bankId=templates[index].bank;override=null
            }
            Select("Банк",listOf(PKO,BB),bankId,{ bankName(it) }) { bankId=it;override=null }
            Select("Счёт",listOf(null)+l.accounts.filter { it.bankId==bankId }.map { it.id },override,
                { id -> id?.let { l.account(it)?.name } ?: "Определить автоматически" }) { override=it }
            FieldBox("Тестовое сообщение",sample,multi=true,limit=4096) { sample=it }
            Gap(12)
            MainButton("Обработать",Modifier.fillMaxWidth(),Icons.Outlined.PlayArrow,enabled=sample.isNotBlank()) {
                val text=sample
                var next: NoticeCheck?=null
                model.action("Разбираем уведомление",done={ check=next }) {
                    repo.change { before ->
                        val state=before.data
                        val result=BankNoticeParser.parse(bankId,text,before.today.date().atTime(19,5),"test-${digest(text)}",state.noticeRules)
                        val event=result.event
                        val applied=event?.let { BankNoticeParser.apply(state,it,override) }
                        val sensitive=result.error=="Служебное сообщение пропущено"
                        next=NoticeCheck(if(sensitive)"Содержимое скрыто" else clean(text,4096),bankName(bankId),event,
                            applied?.transaction,applied?.message.orEmpty(),
                            event!=null && state.transactions.any { it.noticeId==event.key },result.error ?: applied?.message?.takeIf { applied.transaction==null })
                        applied?.state ?: state
                    }
                }
            }
            Link("Настроить правило") { ui.show { NoticeEditor() } }
        }
        val r=check
        if(r!=null) CardBox {
            Head("Результат")
            Gap(8);Hint(if(b.hidden)"Текст скрыт" else r.sample)
            Metric("Банк",r.bank)
            val event=r.event
            if (event!=null) {
                Metric("Сумма",b.money(event.amount,event.currency))
                Metric("Валюта",event.currency)
                Metric("Продавец",event.merchant)
                Metric("Вид",event.kind.title)
                Metric("Категория",b.data.category(r.tx?.categoryId ?: Categorizer(l).category(event.merchant,kind=event.kind)).name)
                Metric("Повтор",if(r.repeated)"Да" else "Нет")
                Metric("Уверенность","${event.confidence}%")
                Metric("Время",event.minute.timeLabel())
                event.balance?.let { Metric("Остаток",b.money(it,event.currency)) }
                if(event.originalCurrency!=event.currency) Metric("Покупка",b.money(event.originalAmount,event.originalCurrency))
            }
            if(r.error!=null) NoticeBox("Не добавлено",r.error)
            else NoticeBox(r.verdict,color=c.mint)
        }
    }
}

@Composable fun TimeMachine() {
    val model=vm
    val ui=nav
    val b=book
    val d=b.today.date()
    val income=b.forecast.nextIncome?.day ?: (SafeToSpendCalculator.endDate(b.data.settings.copy(horizon=Horizon.PAYDAY),b.today)+1)
    val journal=b.data.forecasts.lastOrNull()
    fun jump(day: Long?) {
        if (day!=null && day.date().year !in 1900..2199) { model.notify("Дата вне поддерживаемого диапазона");return }
        model.edit(label="Пересчёт по дате") { it.data.copy(settings=it.data.settings.copy(virtualDay=day)) }
    }
    ScrollPage("Машина времени") {
        CardBox {
            Tag(if(b.data.settings.virtualDay==null) "Системная дата" else "Виртуальная дата",color=c.amber)
            Gap(10)
            Head(b.today.dateLabel(true),size=27)
            Gap(5)
            Hint("Часы Android остаются без изменений.")
            DateButton("Выбрать дату",b.today) { jump(it) }
            Metric("Баланс",b.money(b.analysis.portfolio.total),detail=b.balanceDetail())
            Metric("Можно сегодня",b.money(b.plan.daily),detail=b.planDetail())
            Metric("Будущие записи", (b.data.transactions.size-b.analysis.transactions.size).toString())
            Gap(12)
            val options=listOf("День" to b.today+1,"Неделя" to b.today+7,"Месяц" to d.plusMonths(1).day(),"Год" to d.plusYears(1).day())
            for (row in options.chunked(2)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    row.forEach { (name,next) -> MainButton("+ $name",Modifier.weight(1f),secondary=true) { jump(next) } }
                }
                Gap(8)
            }
            for((name,next) in listOf("Перед зарплатой" to income-1,"День зарплаты" to income,
                "Конец месяца" to b.today.month().last(),"Начало следующего" to b.today.month().last()+1)) {
                ItemRow(name,value=next.dateLabel(),chevron=true) { jump(next) }
            }
            Link("Вернуться к текущей дате") { jump(null) }
        }
        CardBox {
            Head("Симуляция")
            Gap(8);Hint("Сначала фиксируем прогноз. Затем добавляем поступления, регулярные платежи и ежедневные покупки до ${d.plusMonths(1).day().formatted()}.")
            Gap(13)
            MainButton("Прожить месяц",Modifier.fillMaxWidth(),Icons.Outlined.FastForward,enabled=b.data.accounts.isNotEmpty()) {
                model.edit(label="Моделируем месяц") { Simulation.month(it.data,it.today) }
            }
        }
        if(journal!=null) {
            val actual=journal.actualBalance
            val stats=remember(b,journal) {
                val l=b.data.copy(settings=b.data.settings.copy(currency=journal.currency))
                AnalyticsEngine(l,journal.endDay).stats(journal.day+1,journal.endDay)
            }
            CardBox {
                Head("Прогноз и результат")
                Gap(5)
                Hint("${journal.day.dateLabel()} — ${journal.endDay.dateLabel(true)}")
                Gap(9)
                Metric("Прогноз остатка",b.money(journal.projectedBalance,journal.currency))
                Metric("Остаток после симуляции",b.money(actual,journal.currency))
                Metric("Отклонение",b.money(actual?.minus(journal.projectedBalance),journal.currency),emphasis=true)
                Metric("Прогноз расходов",b.money(journal.predictedSpend,journal.currency))
                Metric("Расходы по истории",b.money(stats.spent,journal.currency))
                Metric("Доходы",b.money(stats.income,journal.currency))
                Link("Операции симуляции") { ui.history(Filter(start=journal.day+1,end=journal.endDay)) }
            }
        }
        MainButton("Отменить действие",Modifier.fillMaxWidth(),Icons.AutoMirrored.Outlined.Undo,secondary=true) { model.undo() }
    }
}
