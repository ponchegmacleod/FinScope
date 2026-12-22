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


val AccountType.title get()=when(this) {
    AccountType.CURRENT -> "Текущий счёт"
    AccountType.SAVING -> "Накопительный"
    AccountType.CASH -> "Наличные"
    AccountType.CREDIT -> "Кредитная карта"
}
private val accountColors=listOf(0L,0xFF65E6B4,0xFF8DAAFF,0xFFDF93FA,0xFFFFAD6B,0xFF81CFDF,0xFFFF8FAB,0xFFB7DF74)
@Composable fun AccountsPage() {
    val b=book
    val ui=nav
    val l=b.data
    ScrollPage("Банки и счета",actions={
        ActionIcon(Icons.Outlined.Add,"Новый счёт",color=c.mint,filled=true) { ui.show { AccountEditor() } }
    }) {
        if(l.accounts.isEmpty()) Blank("Первый счёт","Укажите валюту счёта. Если остаток до первой операции неизвестен, оставьте поле пустым.",
            Icons.Outlined.AccountBalanceWallet,"Добавить счёт") { ui.show { AccountEditor() } }
        for (balance in b.analysis.portfolio.accounts) {
            val a=balance.account
            val cards=l.cards.filter { it.accountId==a.id }
            val txs=b.analysis.byAccount[a.id].orEmpty()
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                AccountCard(balance,Modifier.fillMaxWidth()) { ui.show { AccountEditor(a) } }
                CardBox(pad=13) {
                    ItemRow(a.type.title,subtitle=if(a.included) "Входит в доступный бюджет" else "Исключён из доступного бюджета",
                        icon=Icons.Outlined.Edit,chevron=true) { ui.show { AccountEditor(a) } }
                    Hair()
                    val label=when {
                        balance.incomplete -> "Приблизительный остаток"
                        balance.stale -> "Уточните остаток"
                        else -> "Остаток на ${balance.updated?.formatted() ?: b.today.formatted()}"
                    }
                    ItemRow(label,subtitle="Сверить с фактическим",icon=Icons.Outlined.Balance,
                        tint=if(balance.incomplete || balance.stale)c.amber else c.green,chevron=true) { ui.show { BalanceEditor(balance) } }
                    if(a.type==AccountType.CREDIT) Metric("Лимит вне баланса",b.money(a.creditLimit,a.currency))
                    ItemRow("История",icon=Icons.AutoMirrored.Outlined.ReceiptLong,value="${txs.size}",chevron=true) { ui.history(Filter(accountId=a.id)) }
                    if(cards.isNotEmpty()) { Gap(5); Hair() }
                    cards.forEach { card ->
                        ItemRow(card.name.ifBlank { "Карта" },subtitle=if(b.hidden)"••••" else "•••• ${card.last4}",icon=Icons.Outlined.CreditCard,tint=c.blue,chevron=true) {
                            ui.show { CardEditor(a,card) }
                        }
                    }
                    if (a.type!=AccountType.CASH) Link("Привязать карту") { ui.show { CardEditor(a) } }
                }
            }
        }
        if(l.accounts.isNotEmpty()) MainButton("Добавить счёт",Modifier.fillMaxWidth(),Icons.Outlined.Add) { ui.show { AccountEditor() } }
        MainButton("Свои переводы",Modifier.fillMaxWidth(),Icons.Outlined.SwapHoriz,secondary=true) { ui.go(Page.TRANSFERS) }
        Section("Банки","Добавить") { ui.show { BankEditor() } }
        CardBox {
            l.banks.forEach { bank ->
                ItemRow(bank.name,subtitle="Счетов · ${l.accounts.count { it.bankId==bank.id }}",
                    icon=if(bank.id==CASH) Icons.Outlined.Payments else Icons.Outlined.AccountBalance,chevron=true) {
                    ui.show { BankEditor(bank) }
                }
            }
        }
    }
}

@Composable fun ColorChoice(values: List<Long>,value: Long,choose: (Long)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        values.forEach { id ->
            val color=if(id==0L)c.quiet else tone(id)
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { choose(id) }
                .then(if(id==value) Modifier.border(2.dp,c.ink,CircleShape) else Modifier).padding(5.dp)
                .background(color,CircleShape),contentAlignment=Alignment.Center) {
                if(id==value) GlyphIcon(Icons.Outlined.Check,"Выбрано",if(c.dark)Color.Black else Color.White,20)
                else if (id==0L) GlyphIcon(Icons.Outlined.AutoAwesome,"Автоматически",c.panel,18)
            }
        }
    }
}
@Composable fun AccountEditor(existing: Account?=null,bank: String?=null,suggested: String?=null,after: ((Account)->Unit)?=null) {
    val ui=nav
    val model=vm
    val b=book
    val l=b.data
    val banks=l.banks
    val hasEntries=existing!=null && (l.transactions.any { it.accountId==existing.id } || l.recurring.any { it.accountId==existing.id } ||
        l.balances.any { it.accountId==existing.id } || l.sessions.any { it.accountId==existing.id && !it.undone })
    var bankId by remember { mutableStateOf(existing?.bankId ?: bank?.takeIf { l.bank(it)!=null } ?: banks.firstOrNull()?.id.orEmpty()) }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var code by remember { mutableStateOf(existing?.currency ?: suggested ?: if(bankId==BB)"BYN" else "PLN") }
    var kind by remember { mutableStateOf(existing?.type ?: if(bankId==CASH)AccountType.CASH else AccountType.CURRENT) }
    var start by remember { mutableStateOf(existing?.takeIf { it.openingKnown }?.opening?.decimal(code).orEmpty()) }
    var limit by remember { mutableStateOf(existing?.creditLimit?.decimal(code).orEmpty()) }
    var included by remember { mutableStateOf(existing?.included ?: true) }
    var color by remember { mutableLongStateOf(existing?.color ?: 0L) }
    var card by remember { mutableStateOf("") }
    val startAmt=minor(start,code)
    val limitAmt=minor(limit,code)
    Sheet(if(existing==null)"Новый счёт" else "Настройка счёта",privateSheet=b.hidden) {
        if(hasEntries) Metric("Банк",l.bank(bankId)?.name.orEmpty()) else {
            Select("Банк",banks.map { it.id },bankId,{ l.bank(it)?.name ?: "Выберите банк" }) {
                bankId=it
                if(suggested==null) code=when(it) { BB -> "BYN"; PKO -> "PLN"; else -> code }
                kind=if(it==CASH) AccountType.CASH else AccountType.CURRENT
            }
            if(existing==null) Link("Добавить другой банк") { ui.show { BankEditor(returnToAccount=true) } }
        }
        FieldBox("Название счёта",name,placeholder="Например, зарплатный",limit=48) { name=it }
        Select("Тип",AccountType.entries,kind,{ it.title }) { kind=it }
        if(hasEntries) Metric("Валюта операций",code) else Select("Валюта счёта",isoCodes,code,{ it }) { code=it }
        FieldBox("Начальный остаток · $code",start,limit=28) { start=it }
        Hint("Сумма до первой операции в истории, без кредитного лимита. Для долга укажите минус. Если неизвестна, оставьте поле пустым.")
        if(kind==AccountType.CREDIT) AmountBox("Кредитный лимит · $code",limit) { limit=it }
        if(existing==null && kind!=AccountType.CASH) FieldBox("Последние 4 цифры карты",card,keyboard=KeyboardType.Number,limit=4) {
            card=it.filter { n -> n in '0'..'9' }
        }
        Toggle("Доступен для трат",included,"Остаток любого счёта виден в общем балансе. Здесь определяется участие в дневном бюджете.") { included=it }
        Gap(8); Hint("Цвет карточки"); Gap(9)
        ColorChoice(accountColors,color) { color=it }
        Gap(16)
        MainButton("Сохранить счёт",Modifier.fillMaxWidth(),enabled=bankId.isNotBlank() && (start.isBlank() || startAmt!=null) &&
            (kind!=AccountType.CREDIT || limit.isBlank() || limitAmt!=null && limitAmt>=0L) && (card.isEmpty() || card.length==4)) {
            val next=Account(existing?.id ?: uid(),bankId,clean(name,48).ifBlank { kind.title },code,startAmt ?: 0,kind,included,
                if(kind==AccountType.CREDIT) limitAmt ?: 0L else 0L,existing?.openedDay ?: b.today,color,startAmt!=null)
            model.edit({ ui.close(); after?.invoke(next) }) { state ->
                val data=state.data
                data.copy(accounts=data.accounts.put(next,Account::id),cards=if (card.isBlank()) data.cards else
                    data.cards+Card(accountId=next.id,last4=card))
            }
        }
        if(existing!=null && !hasEntries) Link("Удалить счёт",color=c.red) {
            ui.show { Confirm("Удалить счёт?","Его карты будут отвязаны.") {
                model.edit { it.data.copy(accounts=it.data.accounts.filterNot { a -> a.id==existing.id },
                    cards=it.data.cards.filterNot { card -> card.accountId==existing.id }) }
            } }
        }
        if (hasEntries) { Gap(9); Hint("Валюта и банк фиксируются после появления истории. Для другой валюты создайте отдельный счёт.") }
    }
}
@Composable fun CardEditor(account: Account,existing: Card?=null) {
    val ui=nav
    val model=vm
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var digits by remember { mutableStateOf(existing?.last4.orEmpty()) }
    Sheet("Карта · ${account.name}",privateSheet=true) {
        Hint("Используем только последние четыре цифры для сопоставления уведомлений со счётом.")
        FieldBox("Название карты",name,limit=40) { name=it }
        FieldBox("Последние 4 цифры",digits,keyboard=KeyboardType.Number,limit=4) { digits=it.filter { n -> n in '0'..'9' } }
        Gap(12)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=digits.length==4) {
            val card=Card(existing?.id ?: uid(),account.id,digits,clean(name))
            model.edit(ui::close) {
                ensure(it.data.cards.none { old -> old.id!=card.id && old.last4==digits && old.accountId==account.id },
                    "Такая карта уже есть на этом счёте")
                it.data.copy(cards=it.data.cards.put(card,Card::id))
            }
        }
        if(existing!=null) Link("Отвязать карту",color=c.red) {
            model.edit(ui::close) { it.data.copy(cards=it.data.cards.filterNot { item -> item.id==existing.id }) }
        }
    }
}
@Composable fun BankEditor(existing: Bank?=null,returnToAccount: Boolean=false) {
    val ui=nav
    val model=vm
    val l=book.data
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    Sheet("Банк") {
        FieldBox("Название банка",name,limit=64) { name=it }
        Gap(14)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=name.isNotBlank()) {
            val item=(existing ?: Bank(name="")).copy(name=clean(name))
            model.edit({ if(returnToAccount) ui.show { AccountEditor(bank=item.id) } else ui.close() }) {
                it.data.copy(banks=it.data.banks.put(item,Bank::id))
            }
        }
        if(existing!=null && existing.id !in listOf(BB,PKO,CASH) && l.accounts.none { it.bankId==existing.id })
            Link("Удалить банк",color=c.red) { model.edit(ui::close) { info -> info.data.copy(banks=info.data.banks.filterNot { it.id==existing.id }) } }
    }
}

@Composable private fun BalanceEditor(balance: AccountBalance) {
    val b=book
    val ui=nav
    val model=vm
    val a=balance.account
    var value by remember { mutableStateOf(balance.balance.decimal(a.currency)) }
    var day by remember { mutableLongStateOf(b.today) }
    val amt=minor(value,a.currency)
    val saved=b.data.balances.filter { it.accountId==a.id && it.sessionId==null && it.transactionId==null }.sortedByDescending { it.day }
    Sheet("Сверка остатка",privateSheet=b.hidden) {
        Hint(if(day==b.today) "Укажите остаток сейчас, включая уже учтённые уведомления. Новые движения изменят его автоматически."
            else "Остаток на конец выбранного дня. Более поздние движения будут прибавлены к этой сумме.")
        FieldBox("Собственные деньги · ${a.currency}",value) { value=it }
        DateButton("Дата сверки",day) { day=it }
        Gap(9)
        MainButton("Зафиксировать",Modifier.fillMaxWidth(),enabled=amt!=null && day<=b.today) {
            model.edit(ui::close) { info ->
                info.data.reconcileBalance(a.id,day,amt!!,info.today)
            }
        }
        if(saved.isNotEmpty()) { Gap(13); Head("Ручные сверки"); Hint("Нажмите на запись, чтобы удалить её.") }
        saved.take(12).forEach { s ->
            ItemRow(s.day.formatted(),icon=Icons.Outlined.EditCalendar,value=b.money(s.balance,a.currency)) {
                ui.show { Confirm("Удалить сверку?","Баланс снова будет рассчитываться по истории и другим сверкам.") {
                    model.edit { info -> info.data.copy(balances=info.data.balances.filterNot { it.id==s.id }) }
                } }
            }
        }
    }
}
