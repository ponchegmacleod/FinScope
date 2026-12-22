package dev.finscope.core

import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import kotlin.math.abs

val knownBankApps = linkedMapOf("pl.pkobp.iko" to PKO, "com.mobicon.mbank2.belarusbank" to BB, "by.softclub.belarusbank" to BB)

@Serializable
data class Notice(
    val bankId: String, val key: String, val day: Long, val minute: Int, val merchant: String, val amount: Long,
    val currency: String, val kind: Kind, val card: String = "", val balance: Long? = null,
    val originalAmount: Long = amount, val originalCurrency: String = currency, val confidence: Int = 95
)
data class NoticeResult(val event: Notice? = null, val error: String? = null)
data class NoticeApply(val state: Ledger, val transaction: Transaction?, val message: String)
object BankNoticeParser {
    private val secret = Regex("""(?iu)(?:\botp\b|\bpin\b|\bcvv|3[ -]?d[ -]?secure|\bkod\b|(?<!\p{L})код[аоу]?(?!\p{L})|\bcode\b|парол|пароль|однораз|уваход|увайсці|падцвяр|авторизац|подтвер[жд]|підтверд|вход[а ]|войти|логин|login|logow|zatwierd|potwierd|autoryzac|hasło|haslo|блик|\bblik\b|verification|sign[ -]?in)""")
    private val card = Regex("""(?i)(?:[*•x]{1,14}|(?:карт[аыеу]|картачк[аі]|card|kart[ayą])\s*(?:\.*|№|nr)?)\s*(\d{4})(?!\d)""")
    private val date = Regex("""\b(?:\d{4}[-./]\d{1,2}[-./]\d{1,2}|\d{1,2}[./-]\d{1,2}[./-]\d{4})\b""")
    private val clock = Regex("""\b\d\d?:\d\d(?::\d\d)?\b""")
    private const val MONEY = """([+\-−]?(?:\d{1,3}(?:[ \u00a0]\d{3})+|\d{1,14})(?:[.,]\d{1,4})?)"""
    private const val CC = """([A-Z]{3}|ZŁ|ZL|€|₽|£|\$)"""
    private val money = Regex("""(?i)(?<![\d.,])$MONEY\s*$CC(?!\p{L})|(?<!\p{L})$CC\s*$MONEY(?![\d.,])""")
    private val remaining = Regex("""(?iu)(?:доступно|остаток|астатак|баланс|balance|saldo|available|środki|srodki|доступна сумма)[:\s]*""")
    private val booked = Regex("""(?iu)(?:списано|списание со счёта|obciążono|pobrano|charged|спісана)\s*:?""")
    private val title = Regex("""(?iu)(?:магазин|место|продавец|получатель|punkt|sklep|merchant|odbiorca|nadawca|miejsce|tytuł|назначение)[:= ]+([^\n,;|]{2,100})""")
    private val words = Regex("""(?iu)(?<!\p{L})(?:покупка|оплата|списание|платёж|платеж|поступление|зачисление|отмена|возврат|платежа|операции|карта|карты|картой|по|плацёж|аплата|przelew|przychodzący|wychodzący|płatność|płatności|kartą|karta|zakup|payment|purchase|card|refund|received|amount|сумма|валюта|kwota|операция|на сумму|списано|blokada|блокировка|заблокировано|pkо|pko|банк|в|от)(?!\p{L})""")
    private data class Found(val cents: Long,val code: String,val range: IntRange)
    private fun amounts(s: String) = money.findAll(s).mapNotNull { m ->
        val v = m.groupValues
        val code = currencyCode(v[2].ifBlank { v[3] }) ?: return@mapNotNull null
        val amount = minor(v[1].ifBlank { v[4] },code) ?: return@mapNotNull null
        Found(amount,code,m.range)
    }.toList()

    fun parse(bankId: String, text: String, received: LocalDateTime, eventKey: String,
              rules: List<NoticeRule> = emptyList()): NoticeResult {
        if (text.isBlank() || text.length > 4096) return NoticeResult(error="Нет доступного текста")
        if (secret.containsMatchIn(text)) return NoticeResult(error="Служебное сообщение пропущено")
        val cleanText = text.replace('\u00a0',' ')
        val rule = rules.lastOrNull { it.bankId == bankId && it.marker.isNotBlank() && cleanText.contains(it.marker,true) }
        if (rule?.ignore == true) return NoticeResult(error="Сообщение исключено правилом")
        val accountPart = remaining.split(cleanText,2)
        val body = accountPart.first()
        val numbers = amounts(body).toMutableList()
        if (numbers.isEmpty() && rule != null && isCurrency(rule.currency)) {
            val m = Regex("""(?<!\d)[+\-]?\d+[.,]\d{2}(?!\d)""").find(body)
            if (m != null) minor(m.value,rule.currency)?.let { numbers.add(Found(it,rule.currency,m.range)) }
        }
        val original = numbers.firstOrNull() ?: return NoticeResult(error="Не удалось распознать сумму и валюту")
        val main = numbers.lastOrNull()?.takeIf { numbers.size > 1 && booked.containsMatchIn(body) } ?: original
        if (numbers.size > 2 || numbers.size > 1 && !booked.containsMatchIn(body)) return NoticeResult(error="Несколько сумм без явного списания")
        if (main.cents == 0L) return NoticeResult(error="Нулевое движение")
        val normalized = normalize(body)
        val kind = when {
            isCancelled(body) || normalized.contains("anulow") -> Kind.VOID
            isRefund(body) -> Kind.REFUND
            rule != null -> if (rule.income) Kind.INCOME else Kind.EXPENSE
            isFee(normalized) -> Kind.FEE
            isCredit(normalized) || listOf("получено","начислено","зачислено","зарплата","przychodz","received","wplyw","uznano","папауненне").any { it in normalized } ||
                body.getOrNull(main.range.first) == '+' -> Kind.INCOME
            isDebit(normalized) || isBlocked(normalized) || main.cents < 0 ||
                listOf("списано","расход","аплата","pakupka","zakup","платеж","payment","перевод","wychodz","cash withdrawal","снятие","przelew","paid","обмен").any { it in normalized } -> Kind.EXPENSE
            else -> return NoticeResult(error="Неясно направление операции. Добавьте правило")
        }
        val sign = if (kind == Kind.INCOME || kind == Kind.REFUND) 1 else -1
        val last4 = card.find(body)?.groupValues?.get(1).orEmpty()
        val dateDay = date.find(body)?.value?.let(::parseDate) ?: received.toLocalDate().day()
        val minute = clock.find(body)?.value?.let(::parseTime)?.takeIf { it >= 0 } ?: (received.hour*60 + received.minute)
        val balance = accountPart.getOrNull(1)?.let { amounts(it).firstOrNull { a -> a.code == main.code }?.cents }
        val rawTitle = rule?.merchant?.takeIf(String::isNotBlank) ?: title.find(body)?.groupValues?.get(1)
            ?: body.replace(money," ").replace(words," ")
        val merchant = clean(rawTitle.replace(money," ").replace(card," ").replace(date," ").replace(clock," ")
            .replace(Regex("""(?:[•*]{2,}|[:;|,=])""")," ").trim(' ','.','-','/'),80)
        val name = merchant.ifBlank { when(kind) {
            Kind.INCOME -> "Поступление"; Kind.REFUND -> "Возврат"; Kind.VOID -> "Отмена"; else -> "Операция по карте"
        } }
        return NoticeResult(Notice(bankId,digest("$bankId|$eventKey|$dateDay|$minute|$name|${main.cents}|${main.code}|$kind|$last4"),
            dateDay,minute,name,sign*abs(main.cents),main.code,kind,last4,balance,sign*abs(original.cents),original.code,
            (if (merchant.isBlank()) 60 else 85) + if (last4.isEmpty()) 0 else 10))
    }
    fun apply(state: Ledger, event: Notice, accountId: String? = null): NoticeApply {
        val bankAccounts=state.accounts.filter { it.bankId == event.bankId }
        val cardAccounts=if (event.card.isBlank()) emptyList() else bankAccounts.filter { a ->
            state.cards.any { it.accountId == a.id && it.last4 == event.card }
        }
        val selected = when {
            accountId != null -> bankAccounts.find { it.id == accountId }
            cardAccounts.isNotEmpty() -> cardAccounts.singleOrNull()
            event.card.isNotBlank() && bankAccounts.any { a -> state.cards.any { it.accountId == a.id } } -> null
            else -> bankAccounts.filter { it.currency == event.currency }.singleOrNull() ?: bankAccounts.singleOrNull()
        } ?: return NoticeApply(state,null,"Уточните счёт или последние 4 цифры карты")
        val rates=Rates(state)
        val value = rates.convert(event.amount,event.currency,selected.currency,event.day)
        val estimated = event.currency != selected.currency
        val q = rates.rate(event.currency,selected.currency,event.day)
        val originalCode = if (estimated) event.currency else event.originalCurrency
        val originalAmount = if (estimated) event.amount else event.originalAmount
        val fx = if (estimated) q?.factor?.storedPrice() else if (originalCode != selected.currency)
            absoluteRate(originalAmount,originalCode,event.amount,selected.currency) else null
        val t = Transaction(accountId=selected.id,day=event.day,minute=event.minute,merchant=event.merchant,
            amount=value,currency=selected.currency,categoryId=Categorizer(state).category(event.merchant,kind=event.kind),
            kind=event.kind,source=Source.NOTICE,pending=true,originalAmount=originalAmount,originalCurrency=originalCode,
            rate=fx,rateSource=if (estimated) q?.source else if (fx != null) "Банк" else null,
            rateDay=if (fx != null) q?.day else null,approximate=estimated,cardLast4=event.card,noticeId=event.key,
            balanceAfter=event.balance.takeIf { !estimated },confidence=event.confidence)
        val (updated,info)=Reconciler.notice(state,t)
        return NoticeApply(updated,t,info)
    }
}
