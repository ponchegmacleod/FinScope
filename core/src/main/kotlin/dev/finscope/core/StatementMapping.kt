package dev.finscope.core

import java.time.*
import java.time.format.*
import java.util.Locale
import kotlin.math.abs

enum class Field(val label: String, val aliases: String) {
    DATE("Дата", "дата операции|дата транзакции|дата платежа|дата и время операции|дата и время|дата аперацыі|дата аперацыi|дата|data operacji|data wykonania|data|date|transaction date|operation date|transactiondate|booking date|data księgowania|дата проводки|date time"),
    BOOKING("Дата проводки", "дата отражения|дата проводки|дата зачисления|дата обработки|booking|booking date|posting date|data waluty|data księgowania"),
    TIME("Время", "время|время операции|час|time|godzina|godzina operacji"),
    AMOUNT("Сумма по счёту", "сумма в валюте счета|фактическая сумма|списано со счета|сумма по счету|сумма|сума|amount|account amount|accountamount|transaction amount|kwota|kwota operacji|wartosc|сумма операции|сума аперацыі|amount charged|сумма операции в валюте счета"),
    CURRENCY("Валюта счёта", "валюта счета|валюта карт-счета|валюта|валюта рахунку|currency|accountcurrency|account currency|waluta|waluta rachunku|ccy|код валюты"),
    INCOME("Поступление", "приход|прыход|паступленне|поступление|поступления|зачислено|зачисление|приход по счету|кредит|deposits|credit|credit amount|income|uznania|uznanie|wpływy|wpływ|пополнение"),
    OUTCOME("Списание", "расход|выдатак|спісанне|дебет|расход по счету|списано|списание|списания|debit|debit amount|expense|withdrawals|obciążenie|obciążenia|wypłata|wydatki"),
    MERCHANT("Получатель", "продавец|магазин|контрагент|получатель|наименование|получатель платежа|мерчант|месца аперацыі|merchant|name|recipient|payee|nazwa|odbiorca|nadawca|kontrahent|nazwa odbiorcy|место совершения операции|торговая точка"),
    DESCRIPTION("Описание", "назначение платежа|назначение|описание|описание операции|содержание|апісанне|прызначэнне|description|narrative|title|details|opis transakcji|opis|tytuł|tytul operacji|szczegóły transakcji|примечание|детали операции"),
    TYPE("Тип операции", "тип|тип операции|вид операции|аперацыя|rodzaj operacji|typ transakcji|typ operacji|операция|type|direction|transaction type|debit credit"),
    ID("Код операции", "идентификатор операции|номер операции|номер документа|идентификатор|transaction id|transactionid|externalid|id|reference|ref|nr operacji|identyfikator|numer referencyjny|код операции|rrn"),
    ORIGINAL("Сумма покупки", "сумма покупки|сумма в валюте операции|original amount|originalamount|original|kwota oryginalna|kwota w walucie transakcji|валютная сумма|сумма в валюте транзакции"),
    ORIGINAL_CURRENCY("Валюта покупки", "валюта покупки|валюта операции|original currency|originalcurrency|waluta oryginalna|waluta transakcji|валюта транзакции|purchase currency"),
    RATE("Курс банка", "курс|курс конвертации|курс банка|exchange rate|rate|kurs|kurs wymiany"),
    BALANCE("Остаток", "остаток|остаток после операции|остаток на счете|баланс|астатак|saldo po transakcji|saldo po operacji|saldo|balance|balance after|balanceafter|running balance"),
    MCC("MCC", "mcc|mcc код|mcc code|код mcc|merchant category code"),
    CARD("Последние 4 цифры", "карта|номер карты|последние цифры карты|карточка|card|cardlast4|last4|nr karty|numer karty"),
    FEE("Отдельная комиссия", "комиссия|комиссия банка|камісія|prowizja|fee|commission"),
    STATUS("Статус", "статус|status|stan|состояние")
}
private val aliases = Field.entries.associateWith { f -> f.aliases.split('|').map(::normalize) }
fun mapColumns(headers: List<String>, overrides: Map<Field,List<String>> = emptyMap()): Map<Field,Int> {
    val h = headers.map { normalize(it).replace(Regex(""" (byn|pln|eur|usd|руб|рублеи)$"""),"") }
    val result = linkedMapOf<Field,Int>()
    for (f in Field.entries) {
        val variants = overrides[f].orEmpty().map(::normalize) + aliases.getValue(f)
        val index = variants.asSequence().map { h.indexOf(it) }.firstOrNull { it >= 0 && it !in result.values }
        if (index != null) result[f] = index
    }
    if (Field.ORIGINAL_CURRENCY in result && Field.ORIGINAL !in result && Field.AMOUNT !in result) {
        h.indexOf("сумма операции").takeIf { it >= 0 }?.let { result[Field.ORIGINAL] = it }
    }
    return result
}
fun FileTable.mapping(state: Ledger, bankId: String? = bank): Map<Field,Int> {
    state.templates.lastOrNull { it.header == signature }?.let {
        runCatching { return json.decodeFromString<Map<Field,Int>>(it.mapping) }
    }
    return parsers.find { it.bank == bankId }?.columns(header) ?: mapColumns(header)
}

private val isoDate = Regex("""^(\d{4})[-./](\d{1,2})[-./](\d{1,2})""")
private val localDate = Regex("""^(\d{1,2})[./-](\d{1,2})[./-](\d{4}|\d{2})(?![\p{L}\d_])""")
private val clockPattern = Regex("""(?:^|[\sT,])([01]?\d|2[0-3]):([0-5]\d)""")
fun parseDate(text: String): Long? = runCatching {
    val value = text.trim()
    val iso = isoDate.find(value)?.groupValues
    val local = localDate.find(value)?.groupValues
    val date = when {
        iso != null -> LocalDate.of(iso[1].toInt(), iso[2].toInt(), iso[3].toInt())
        local != null -> LocalDate.of(local[3].toInt().let { if (it < 100) 2000+it else it },local[2].toInt(),local[1].toInt())
        value.length == 8 && value.all(Char::isDigit) -> LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE)
        value.length in 5..17 && value.substringBefore('.').toIntOrNull() in 20000..90000 ->
            LocalDate.of(1899,12,30).plusDays(value.substringBefore('.').toLong())
        else -> null
    }
    date?.takeIf { it.year in 1900..2200 }?.day()
}.getOrNull()
fun parseTime(text: String): Int {
    val clock = clockPattern.find(text.trim())?.groupValues
    if (clock != null) return clock[1].toInt()*60 + clock[2].toInt()
    val serial = text.toBigDecimalOrNull()
    if (serial != null && '.' in text) return serial.remainder(java.math.BigDecimal.ONE).multiply(1440.toBigDecimal()).toInt().coerceIn(0,1439)
    return -1
}
private val pan = Regex("""(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)""")
private val iban = Regex("""(?i)\b(?:PL|BY)(?:[ -]?[A-Z0-9]){24,28}\b""")
private val domesticAccount = Regex("""(?<!\d)(?:\d[ -]?){19,33}\d(?!\d)""")
fun clean(text: String, limit: Int = 400) = text.replace(iban,"••••").replace(domesticAccount,"••••").replace(pan) {
    "•••• " + it.value.filter(Char::isDigit).takeLast(4)
}.replace(Regex("\\s+")," ").trim().take(limit)
fun currencyCode(raw: String): String? {
    val v = raw.trim().uppercase(Locale.ROOT)
    return when(v) {
        "€","978" -> "EUR"
        "ЗЛ","ZŁ","ZL","985" -> "PLN"
        "933","БЕЛ. РУБ.","БЕЛ.РУБ." -> "BYN"
        "840","$" -> "USD"
        "₽","643" -> "RUB"
        "£","826" -> "GBP"
        else -> v.takeIf(::isCurrency)
    }
}
private val foreignInText = Regex("""(?<![\p{L}\d_])([A-Z]{3})(?![\p{L}\d_])""")
private val refundTokens = Regex("""(?<![\p{L}\d_])(возврат[\p{L}\d_]*|вяртанне|zwrot[\p{L}\d_]*|refund[\p{L}\d_]*|cashback)(?![\p{L}\d_])""")
private val cancelTokens = Regex("""(?<![\p{L}\d_])(отмена|отменено|аннулирован[\p{L}\d_]*|скасавана|reversal|void|cancelled|сторно|anulowanie|anulowana)(?![\p{L}\d_])""")
private val blockedTokens = Regex("""(?<![\p{L}\d_])(блокировка|заблокировано|ожидает|blokada|pending|hold|authorization|blocked)(?![\p{L}\d_])""")
private val feeTokens = Regex("""(?<![\p{L}\d_])(комиссия|камісія|плата за перевод|плата за обслуживание|prowizja|commission|fee)(?![\p{L}\d_])""")
private val creditTokens = Regex("""(?<![\p{L}\d_])(поступление|зачисление|приход|даход|залічэнне|пополнение|wynagrodzenie|uznanie|credit|income|crdt|wpłata|wplata|salary)(?![\p{L}\d_])""")
private val debitTokens = Regex("""(?<![\p{L}\d_])(расход|выдатак|списание|спісанне|покупка|оплата|debit|expense|purchase|dbit|obciazenie|wypłata|platnosc|płatność)(?![\p{L}\d_])""")
fun isRefund(s: String) = refundTokens.containsMatchIn(s.lowercase())
fun isCancelled(s: String) = cancelTokens.containsMatchIn(s.lowercase())
fun isBlocked(s: String) = blockedTokens.containsMatchIn(s.lowercase())
fun isFee(s: String) = feeTokens.containsMatchIn(s.lowercase())
fun isCredit(s: String) = creditTokens.containsMatchIn(s.lowercase())
fun isDebit(s: String) = debitTokens.containsMatchIn(s.lowercase())
data class ParsedFile(
    val table: FileTable, val transactions: List<Transaction>, val problems: List<String>, val skipped: Int,
    val opening: Long? = null, val closing: Long? = null, val mapping: Map<Field,Int> = emptyMap()
)
class StatementImporter(private val state: Ledger) {
    private val categories = Categorizer(state)
    private val rates = Rates(state)
    fun parse(table: FileTable, account: Account, mapping: Map<Field,Int> = table.mapping(state,account.bankId)): ParsedFile {
        val problems = table.issues.toMutableList()
        if (table.accountCode != null && account.currency != table.accountCode)
            return ParsedFile(table,emptyList(),problems+"Валюта выписки ${table.accountCode}. Выберите счёт в этой валюте",table.rows.size,mapping=mapping)
        val txs = ArrayList<Transaction>(table.rows.size)
        var skipped = 0
        if (Field.DATE !in mapping || listOf(Field.AMOUNT, Field.INCOME, Field.OUTCOME, Field.ORIGINAL).none { it in mapping })
            return ParsedFile(table,emptyList(),problems+"Укажите столбец даты и хотя бы один столбец суммы",table.rows.size,mapping=mapping)
        for ((num,row) in table.rows.withIndex()) {
            fun col(f: Field): String = row.getOrNull(mapping[f] ?: -1).orEmpty().trim()
            fun issue(s: String) { if (problems.size < 100) problems += "Строка ${table.startLine + num} · $s" }
            try {
                val day = parseDate(col(Field.DATE)) ?: error("Неверная дата")
                val minute = parseTime(col(Field.TIME).ifBlank { col(Field.DATE) })
                val type = col(Field.TYPE)
                val status = col(Field.STATUS)
                val desc = clean(col(Field.DESCRIPTION))
                val label = clean(col(Field.MERCHANT).ifBlank { desc.ifBlank { type.ifBlank { "Операция" } } },120)
                val explicit = col(Field.CURRENCY)
                val amountStr = col(Field.AMOUNT)
                val cc = if (explicit.isNotEmpty()) currencyCode(explicit) ?: error("Неизвестная валюта") else
                    foreignInText.find(amountStr)?.value?.let(::currencyCode) ?: account.currency
                val oc = col(Field.ORIGINAL_CURRENCY).ifBlank { cc }.let { currencyCode(it) ?: error("Неизвестная валюта покупки") }
                val listedCurrency = if (cc != account.currency && Field.ORIGINAL !in mapping) cc else oc
                fun parse(field: Field, code: String): Long? {
                    val raw = col(field)
                    if (raw in listOf("", "-", "—")) return null
                    return minor(raw.replace(code,"",ignoreCase=true),code) ?: error("Ошибка в поле «${field.label}»")
                }
                val plus = parse(Field.INCOME,cc)?.let(::abs) ?: 0L
                val minus = parse(Field.OUTCOME,cc)?.let(::abs) ?: 0L
                require(plus == 0L || minus == 0L) { "Два движения в одной строке" }
                val orig = parse(Field.ORIGINAL,oc)
                val raw = when {
                    plus > 0L -> plus
                    minus > 0L -> -minus
                    else -> parse(Field.AMOUNT,cc)
                }
                require(raw != null || orig != null) { "Сумма отсутствует" }
                val markers = "$type $status $desc $label"
                val sign = when {
                    minus != 0L -> -1
                    plus != 0L -> 1
                    isRefund(markers) || isCredit(normalize(type)) -> 1
                    isDebit(normalize(type)) || isFee(type) -> -1
                    else -> if ((raw ?: orig!!) < 0L) -1 else 1
                }
                val original = when {
                    orig != null -> abs(orig) * sign
                    cc != account.currency || listedCurrency == account.currency -> raw?.let { abs(it) * sign }
                    else -> null
                }
                val confirmed = if (cc == account.currency) raw?.let { abs(it) * sign } else null
                if (cc != account.currency && orig != null && cc != oc) error("Валюта списания отличается от счёта")
                val supplied = parseDecimal(col(Field.RATE))?.takeIf { it.signum() > 0 }
                val quote = rates.rate(listedCurrency,account.currency,day)
                val approximate = confirmed == null && listedCurrency != account.currency
                val actual = confirmed ?: original?.let {
                    if (supplied != null && approximate) it.major(listedCurrency).multiply(supplied).minor(account.currency)
                    else rates.convert(it,listedCurrency,account.currency,day)
                }
                if (actual == null) issue("Нет курса. Сохранена исходная сумма")
                val kind = when {
                    isCancelled("$type $status") -> Kind.VOID
                    isRefund(markers) && sign == 1 -> Kind.REFUND
                    isFee("$type $label") && sign == -1 -> Kind.FEE
                    sign < 0 -> Kind.EXPENSE
                    else -> Kind.INCOME
                }
                val mcc = col(Field.MCC).filter(Char::isDigit).take(4)
                val card = col(Field.CARD).filter(Char::isDigit).takeLast(4)
                val ref = col(Field.ID).takeIf { it.isNotBlank() && it !in setOf("-","0","NOTPROVIDED") }?.let { digest(it) }
                val rate = if (original != null && confirmed != null && listedCurrency != account.currency)
                    absoluteRate(original,listedCurrency,confirmed,account.currency)
                    else supplied?.storedPrice() ?: quote?.factor?.storedPrice().takeIf { approximate }
                val fee = parse(Field.FEE,account.currency)?.let(::abs) ?: 0L
                val tx = Transaction(accountId=account.id,day=day,minute=minute,merchant=label,amount=actual,
                    currency=account.currency,categoryId=categories.category(label,desc,mcc,kind),kind=kind,
                    originalAmount=original,originalCurrency=listedCurrency,source=Source.STATEMENT,
                    approximate=approximate,description=desc,mcc=mcc,cardLast4=card,externalId=ref,
                    pending=isBlocked("$type $status"),bookingDay=parseDate(col(Field.BOOKING)),
                    balanceAfter=parse(Field.BALANCE,account.currency),rate=rate,
                    rateDay=if (rate == null) null else if (approximate && supplied == null) quote?.day else day,
                    rateSource=if (rate == null) null else if (approximate && supplied == null) quote?.source else "Банк")
                txs += tx
                if (fee != 0L && kind != Kind.FEE && kind != Kind.VOID)
                    txs += Transaction(accountId=account.id, day=day, minute=minute, merchant="Комиссия · $label",
                        amount=-fee,currency=account.currency, categoryId="fees",kind=Kind.FEE,source=Source.STATEMENT,
                        externalId=ref?.let { "$it:fee" }, relatedId=tx.id)
            } catch (e: Exception) {
                skipped++
                issue(if (e is IllegalStateException || e is IllegalArgumentException) e.message.orEmpty().take(100) else "Недопустимое значение")
            }
        }
        val opening = table.opening?.let { minor(it,account.currency) }
        val closing = table.closing?.let { minor(it,account.currency) }
        if (opening != null && closing != null && opening + txs.filter { it.kind != Kind.VOID }.sumOf { it.amount ?: 0 } != closing)
            problems += "Остатки не сходятся с оборотом. Проверьте комиссии и пропущенные строки"
        if (table.expectedIncome != null && txs.sumOf { (it.amount ?: 0L).coerceAtLeast(0L) } != table.expectedIncome)
            problems += "Сумма зачислений расходится с итогом выписки"
        if (table.expectedExpense != null && txs.sumOf { -(it.amount ?: 0L).coerceAtMost(0L) } != table.expectedExpense)
            problems += "Сумма списаний расходится с итогом выписки"
        return ParsedFile(table,txs,problems,skipped,opening,closing,mapping)
    }
}
