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

data class Preset(val title: String,val name: String="",val category: String?=null,val kind: Kind=Kind.EXPENSE,
                  val amount: String="",val foreign: String?=null,val fee: String="",val accountId: String?=null,
                  val destinationId: String?=null,val rate: String="",val mcc: String="",val description: String="")
val isoCodes by lazy {
    (displayCurrencies+listOf("USD","GBP","RUB","CZK","CHF","UAH","TRY","CNY")+
        java.util.Currency.getAvailableCurrencies().filter { it.defaultFractionDigits>=0 }.map { it.currencyCode }.sorted()).distinct()
}

@Composable fun TxEditor(original: Transaction?=null,refund: Transaction?=null,preset: Preset?=null) {
    val b=book
    val l=b.data
    val model=vm
    val ui=nav
    val defaultAccount=l.account(original?.accountId ?: refund?.accountId ?: preset?.accountId.orEmpty()) ?: l.accounts.firstOrNull()
    if (defaultAccount==null) {
        Sheet("Добавьте счёт") { MainButton("Создать счёт",Modifier.fillMaxWidth()) { ui.go(Page.ACCOUNTS) } }
        return
    }
    val start=original ?: refund
    var accId by remember { mutableStateOf(defaultAccount.id) }
    val acc=l.account(accId) ?: return
    var bankId by remember { mutableStateOf(acc.bankId) }
    val code=acc.currency
    val now=LocalTime.now()
    var minute by remember { mutableIntStateOf(original?.minute ?: now.hour*60+now.minute) }
    var day by remember { mutableLongStateOf(original?.day ?: b.today) }
    var name by remember { mutableStateOf(start?.merchant ?: preset?.name.orEmpty()) }
    var kind by remember { mutableStateOf(when { refund!=null -> Kind.REFUND; else -> original?.kind ?: preset?.kind ?: Kind.EXPENSE }) }
    var rawCode by remember(accId) { mutableStateOf(start?.originalCurrency ?: preset?.foreign ?: code) }
    val transfer=kind==Kind.TRANSFER && original==null
    val other=l.accounts.filter { it.id!=acc.id }
    var toId by remember(accId) { mutableStateOf(preset?.destinationId ?: other.firstOrNull()?.id) }
    val to=other.firstOrNull { it.id==toId }
    val origCode=if (transfer) code else rawCode
    val fx=origCode!=code
    var originalText by remember { mutableStateOf(start?.let { t ->
        (t.originalAmount ?: t.amount)?.let { abs(it).decimal(if(t.originalAmount!=null) t.originalCurrency else t.currency) }
    } ?: preset?.amount.orEmpty()) }
    var chargedText by remember(accId) { mutableStateOf(original?.takeIf { !it.approximate }?.amount?.let { abs(it).decimal(code) }.orEmpty()) }
    var creditedText by remember(toId) { mutableStateOf("") }
    var rateText by remember(accId) { mutableStateOf(
        original?.takeIf { it.approximate && !it.useOriginalPrice() }?.rate ?: preset?.rate.orEmpty()) }
    var feeText by remember(original?.id) { mutableStateOf(original?.let { row ->
        l.transactions.singleOrNull { it.kind==Kind.FEE && it.relatedId==row.id }?.amount?.let { abs(it).decimal(code) }
    } ?: preset?.fee.orEmpty()) }
    var balanceText by remember(accId) { mutableStateOf(original?.balanceAfter?.decimal(code).orEmpty()) }
    var desc by remember { mutableStateOf(original?.description ?: preset?.description.orEmpty()) }
    var note by remember { mutableStateOf(original?.note.orEmpty()) }
    var mcc by remember { mutableStateOf(original?.mcc ?: preset?.mcc.orEmpty()) }
    var card by remember(accId) { mutableStateOf(start?.cardLast4 ?: l.cards.firstOrNull { it.accountId==accId }?.last4.orEmpty()) }
    var cat by remember { mutableStateOf(original?.categoryId ?: preset?.category) }
    var rule by remember { mutableStateOf(false) }
    var cadence by remember { mutableStateOf<Cadence?>(null) }
    var advanced by remember { mutableStateOf(original!=null || preset!=null) }
    val ctx=LocalContext.current
    val detector=remember(l.rules,l.merchants) { Categorizer(l) }
    val auto=remember(name,desc,mcc,kind) { detector.category(name,desc,mcc,kind) }
    val originalValue=minor(originalText,origCode)
    val charged=if(fx) minor(chargedText,code) else originalValue
    val credit=if(transfer && to!=null) minor(creditedText,to.currency) else null
    val bankRate=if(fx) parseDecimal(rateText) else null
    val estimate=if(fx && bankRate!=null && originalValue!=null)
        runCatching { originalValue.major(origCode).multiply(bankRate).minor(code) }.getOrNull()
        else b.analysis.rates.convert(originalValue,origCode,code,day)
    val calculated=charged ?: estimate
    val fee=minor(feeText,code)
    val after=minor(balanceText,code)
    val valid=originalValue!=null && originalValue>0L &&
        (feeText.isBlank() || fee!=null && fee>=0L) && (balanceText.isBlank() || after!=null) &&
        (!fx || (chargedText.isBlank() || charged!=null && charged>0) &&
            (rateText.isBlank() || bankRate!=null && bankRate.signum()>0 && estimate!=null)) &&
        (!transfer || to!=null && (credit!=null && credit>0 || creditedText.isBlank() &&
            b.analysis.rates.convert(charged,code,to.currency,day)!=null)) && (name.isNotBlank() || transfer)
    Sheet(when { original!=null -> "Редактирование"; refund!=null -> "Возврат"; else -> preset?.title ?: "Новая операция" },privateSheet=b.hidden) {
        val availableTypes=if(original==null) Kind.entries.filterNot { it==Kind.VOID } else Kind.entries
        Chips(availableTypes,kind,{ it.title }) { kind=it; cat=null; cadence=null }
        Gap(8)
        if (original==null) {
            val banks=l.banks.filter { bank -> l.accounts.any { it.bankId==bank.id } }
            Select("Банк",banks.map { it.id },bankId,{ l.bank(it)?.name.orEmpty() }) { bank ->
                bankId=bank; accId=l.accounts.first { it.bankId==bank }.id
            }
            Select("Счёт · валюта движения",l.accounts.filter { it.bankId==bankId }.map { it.id },accId,
                { id -> l.account(id)?.let { "${it.name} · ${it.currency}" }.orEmpty() }) { accId=it }
        } else Metric("Счёт",b.accountLabel(acc))
        val cards=l.cards.filter { it.accountId==accId }
        if(cards.isNotEmpty()) Select("Карта",listOf("")+cards.map { it.last4 },card,
            { if(it.isBlank()) "Без карты" else "•••• $it" }) { card=it }
        FieldBox(if(transfer) "Описание перевода" else "Продавец или название",name) { name=it }
        if(!transfer) Select("Валюта покупки",isoCodes,rawCode,{ it }) { rawCode=it;chargedText="";rateText="" }
        AmountBox("Сумма · $origCode",originalText) { originalText=it }
        if(transfer) {
            if(other.isEmpty()) NoticeBox("Нужен ещё один счёт","Создайте счёт назначения или наличный кошелёк") { ui.go(Page.ACCOUNTS) }
            else {
                Select("Куда",other.map { it.id },to?.id.orEmpty(),{ l.account(it)?.let(b::accountLabel) ?: "Укажите счёт" }) { toId=it }
                if(to!=null) {
                    AmountBox("Фактически зачислено · ${to.currency}",creditedText) { creditedText=it }
                    Hint("По курсу · ${b.money(b.analysis.rates.convert(charged,code,to.currency,day),to.currency)}")
                }
            }
        }
        if(fx) {
            AmountBox("Фактическая сумма по счёту · $code",chargedText) { chargedText=it }
            AmountBox("Курс банка за 1 $origCode в $code",rateText) { rateText=it }
            if(charged==null) Hint(if(calculated==null) "Нет курса. Сохраним только исходную сумму." else
                "${if(bankRate==null) "Оценка по курсу" else "По введённому курсу"} · ${b.money(calculated,code)}")
            else Hint("В итогах используется фактическая сумма по счёту.")
        }
        if (preset!=null && originalValue!=null && !b.hidden) {
            Gap(6)
            for (currency in displayCurrencies) {
                val useAccount=calculated!=null && (charged!=null || bankRate!=null)
                val from=if(useAccount) code else origCode
                val source=if(useAccount) calculated else originalValue
                val v=b.analysis.rates.convert(source,from,currency,day)
                val commission=if(kind==Kind.FEE) 0L else fee ?: 0L
                val extra=b.analysis.rates.convert(commission,code,currency,day)
                val total=if(v!=null && extra!=null) v+(if(kind==Kind.INCOME || kind==Kind.REFUND) -extra else extra) else null
                val info=b.conversionDetail(currency,source,from,day,currency)
                Metric(currency,b.money(total,currency),tint=c.mint,note=if(commission>0L) "Комиссия · ${b.money(extra,currency)}" else null,
                    detail=info.copy(formula=info.formula+" Отдельная комиссия увеличивает расход и уменьшает чистое поступление.",
                        lines=info.lines+listOf("Эквивалент" to b.money(v,currency),"Комиссия" to b.money(extra,currency))))
            }
        }
        if(kind!=Kind.TRANSFER) {
            Select("Категория",listOf(null)+l.categories.map { it.id },cat,
                { id -> if(id==null) "Авто · ${l.category(auto).name}" else l.category(id).name }) { cat=it }
            if (cat!=null && cat!=auto) Toggle("Создать правило",rule,"Для следующих похожих операций") { rule=it }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            DateButton("Дата",day,Modifier.weight(1f)) { day=it }
            Link(if(minute<0) "Указать время" else "Время · ${minute.timeLabel()}") {
                android.app.TimePickerDialog(ctx,{ _,h,m -> minute=h*60+m },max(0,minute)/60,max(0,minute)%60,true).show()
            }
        }
        if (day>b.today) Hint("Будущее движение появится в итогах с выбранной даты",color=c.amber)
        FieldBox("Заметка",note,multi=note.length>45,limit=500) { note=it }
        Link(if (advanced) "Свернуть подробности" else "Комиссия, MCC и другие поля") { advanced=!advanced }
        if(advanced) {
            FieldBox("Описание",desc,multi=desc.length>45,limit=400) { desc=it }
            FieldBox("MCC",mcc,keyboard=KeyboardType.Number,limit=4) { mcc=it.filter(Char::isDigit) }
            if (kind!=Kind.FEE) AmountBox("Отдельная комиссия · $code",feeText) { feeText=it }
            FieldBox("Остаток после операции · $code",balanceText,placeholder="Можно не указывать",limit=28) { balanceText=it }
            if(kind in setOf(Kind.EXPENSE,Kind.INCOME)) Select("Периодичность",listOf(null)+Cadence.entries,cadence,
                { it?.title ?: "Разовая операция" }) { cadence=it }
        }
        if(original!=null && b.analysis.splits.containsKey(original.id)) Hint("Смена суммы или категории сбросит разделение")
        Gap(16)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=valid) {
            val move=Movement(acc,day,minute,name.ifBlank { "Перевод между своими счетами" },originalValue!!,origCode,kind,
                if(kind==Kind.TRANSFER) "transfer" else cat,charged,bankRate,card,mcc,desc,note,
                if(kind==Kind.FEE) 0 else fee ?: 0L,after,if(transfer)to else null,credit,cadence,original,refund?.id,
                rule && cat!=null && cat!=auto,if(Edition.lab && preset!=null) Source.TEST else Source.MANUAL)
            model.edit(ui::close) { it.data.record(move) }
        }
    }
}

@Composable fun LinkEditor(id: String) {
    val b=book
    val ui=nav
    val model=vm
    val t=b.tx(id) ?: return
    val candidates=remember(id,b) {
        b.analysis.transactions.asSequence().filter {
            it.accountId!=t.accountId && it.id !in b.analysis.linked && it.kind !in listOf(Kind.FEE,Kind.REFUND,Kind.VOID) &&
                it.amount!=null && ((t.amount ?: 0L)>0)!=(it.amount!!>0L)
        }.sortedBy { abs(it.day-t.day) }.toList()
    }
    var search by remember { mutableStateOf("") }
    Sheet("Парная операция") {
        Hint("${t.merchant} · ${b.money(t.amount,t.currency)} · ${t.day.formatted()}")
        Gap(8)
        FieldBox("Поиск по названию",search) { search=it }
        if(candidates.isEmpty()) Hint("На другом счёте пока нет подходящих движений")
        candidates.filter { it.merchant.contains(search,true) }.take(100).forEach { pair ->
            TxRow(pair,showDay=true) {
                val desc="${b.money(t.amount,t.currency)} и ${b.money(pair.amount,pair.currency)} будут исключены из расходов и доходов."
                ui.show { Confirm("Связать операции?",desc,"Связать",false) {
                    model.edit { if((t.amount ?: 0)<0) it.data.link(id,pair.id) else it.data.link(pair.id,id) }
                } }
            }
        }
    }
}
@Composable fun Transfers() {
    val b=book
    val model=vm
    val ui=nav
    val candidates by produceState<List<TransferCandidate>?>(null,b) { value=withContext(Dispatchers.Default) { b.analysis.suggestions } }
    ScrollPage("Свои переводы",actions={ ActionIcon(Icons.Outlined.Add,"Перевод") {
        ui.show { TxEditor(preset=Preset("Перевод",kind=Kind.TRANSFER)) }
    } }) {
        Hint("Связанные движения исключены из доходов и расходов. Комиссии остаются отдельными расходами.")
        val list=candidates
        if(list==null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if(list.isNotEmpty()) {
            Head("Проверьте совпадения")
            for(pair in list.take(15)) CardBox {
                TxRow(pair.debit,true); TxRow(pair.credit,true)
                Hint("${pair.score}% · ${pair.reason}")
                Gap(12)
                MainButton("Связать",Modifier.fillMaxWidth()) {
                    model.edit { it.data.link(pair.debit.id,pair.credit.id) }
                }
            }
        }
        val links=b.data.transfers
        if(links.isNotEmpty()) {
            Head("Связанные переводы · ${links.size}")
            CardBox {
                for (pair in links.asReversed().take(30)) {
                    val debit=b.tx(pair.debitId) ?: continue
                    val credit=b.tx(pair.creditId) ?: continue
                    ItemRow("${b.data.account(debit.accountId)?.name} → ${b.data.account(credit.accountId)?.name}",
                        subtitle=debit.day.dateLabel()+" · "+if(pair.confirmed)"Подтверждён" else "Автоматически",
                        icon=Icons.Outlined.SwapHoriz,tint=c.blue,value=b.money(debit.amount,debit.currency)) { ui.show { TxInfo(debit.id) } }
                }
                Link("Все переводы") { ui.history(Filter(kind=Kind.TRANSFER)) }
            }
        } else if (list?.isEmpty()==true) Blank("Пар пока нет","Откройте операцию и выберите связь с переводом или добавьте обе стороны сразу.",
            Icons.Outlined.SwapHoriz,"К операциям") { ui.history(Filter()) }
    }
}
