package dev.finscope.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private val precisions = ConcurrentHashMap<String, Int>()
private val formats = ThreadLocal.withInitial { mutableMapOf<Int, DecimalFormat>() }
private val mc = MathContext.DECIMAL128
private val rounding = RoundingMode.HALF_UP
private val alphaCode = Regex("[A-Z]{3}")
private val currencyMarks = Regex("""(?iu)(BYN|PLN|EUR|USD|GBP|RUB|CZK|CHF|UAH|TRY|CNY|ZŁ|РУБ\.?|[€$£₽])""")
private val separators = Regex("[\\s\\p{Z}'_]")
private val numericOnly = Regex("[0-9.,]+")
fun BigDecimal.storedPrice(): String? {
    if(signum()<=0 || precision()-scale()>15) return null
    val scaled=if(scale()>32) setScale(32,rounding) else this
    return scaled.takeIf { it.signum()>0 }?.stripTrailingZeros()?.toPlainString()
}
fun isCurrency(code: String): Boolean = code.matches(alphaCode) &&
    runCatching { Currency.getInstance(code).defaultFractionDigits >= 0 }.getOrDefault(false)
fun digits(code: String): Int = precisions.getOrPut(code) {
    Currency.getInstance(code).defaultFractionDigits.coerceAtLeast(0)
}
fun Long.major(code: String): BigDecimal = BigDecimal.valueOf(this, digits(code))
fun BigDecimal.minor(code: String): Long = movePointRight(digits(code)).setScale(0, rounding).longValueExact()
fun Long.scaleBy(factor: BigDecimal): Long = toBigDecimal().multiply(factor).setScale(0, rounding).longValueExact()
fun Long.portion(n: Long, d: Long): Long = toBigDecimal().multiply(n.toBigDecimal()).divide(d.toBigDecimal(), 0, rounding).longValueExact()
fun Long.decimal(code: String = "PLN"): String = major(code).toPlainString().replace('.', ',')
fun Long.money(code: String = "PLN", compact: Boolean = false, symbol: Boolean = true): String {
    val precision = if (compact && this % BigDecimal.TEN.pow(digits(code)).longValueExact() == 0L) 0 else digits(code)
    val f = formats.get()!!.getOrPut(precision) {
        DecimalFormat("#,##0" + if (precision == 0) "" else "." + "0".repeat(precision),
            DecimalFormatSymbols(Locale.ROOT).apply { groupingSeparator = '\u00a0'; decimalSeparator = ','; minusSign = '−' })
    }
    return f.format(major(code)) + if (symbol) " $code" else ""
}
fun amountText(value: Long?, currency: String, hidden: Boolean = false, compact: Boolean = true) =
    if (hidden) "•••• $currency" else value?.money(currency, compact) ?: "Нет курса"
fun parseDecimal(raw: String): BigDecimal? {
    val s = raw.trim().replace('−','-').replace('–','-').replace('’','\'')
        .replace(currencyMarks, "")
        .replace(separators, "")
    if (s.length !in 1..36) return null
    val negative = s.startsWith("-") || s.endsWith("-") || s.startsWith('(') && s.endsWith(')')
    val v = s.trim('(',')','+','-')
    if (!v.matches(numericOnly)) return null
    val sep = maxOf(v.lastIndexOf('.'),v.lastIndexOf(','))
    val grouped = sep > 0 && v.count { it == v[sep] } > 1 && v.split(v[sep]).drop(1).all { it.length == 3 }
    val fixed = if (sep < 0 || grouped) v.filter(Char::isDigit) else {
        val head = v.substring(0, sep)
        if (head.contains('.') || head.contains(',')) {
            val groups = head.split('.', ',')
            if (groups.first().isEmpty() || groups.drop(1).any { it.length != 3 }) return null
        }
        head.filter(Char::isDigit) + "." + v.substring(sep + 1)
    }
    return fixed.toBigDecimalOrNull()?.let { if (negative) it.negate() else it }
}
fun minor(text: String, code: String): Long? = runCatching { parseDecimal(text)?.minor(code) }
    .getOrNull()?.takeIf { it in -90_000_000_000_000L..90_000_000_000_000L }
fun absoluteRate(original: Long, source: String, charged: Long, target: String): String? =
    if (original == 0L || charged == 0L) null else charged.major(target).abs()
        .divide(original.major(source).abs(), 16, rounding).storedPrice()

data class Quote(val factor: BigDecimal, val day: Long, val source: String, val path: String)
data class FxKey(val from: String, val to: String, val day: Long)
private data class Spot(val factor: BigDecimal, val source: String, val priority: Int)
fun Transaction.useOriginalPrice(): Boolean = (amount==null || approximate && rateSource!="Вручную" && rateSource!="Банк") &&
    originalAmount!=null

class Rates(private val settings: UserSettings, rows: List<ExchangeRate>) {
    constructor(state: Ledger): this(state.settings, state.rates)
    private val byPair = hashMapOf<Pair<String, String>, TreeMap<Long, Spot>>()
    private val cached = mutableMapOf<FxKey, Quote?>()
    private val bridges = (listOf("PLN", "BYN", "EUR", "USD") + rows.flatMap { listOf(it.base, it.quote) }).distinct()
    init {
        if (!settings.missingRates) for (r in rows) {
            val value = r.value.toBigDecimalOrNull() ?: continue
            if (r.nominal <= 0 || value.signum() <= 0 || r.base == r.quote) continue
            val price = value.divide(r.nominal.toBigDecimal(), mc)
            val priority = when (r.source) {
                "LAB" -> 6; "Вручную" -> 5; "НБРБ" -> 4; "NBP" -> 3; "ЕЦБ" -> 2; else -> 1
            }
            fun add(from: String, to: String, px: BigDecimal) {
                val map = byPair.getOrPut(from to to) { TreeMap() }
                if ((map[r.day]?.priority ?: -1) <= priority) map[r.day] = Spot(px, r.source, priority)
            }
            add(r.base, r.quote, price)
            add(r.quote, r.base, BigDecimal.ONE.divide(price, mc))
        }
    }
    private fun find(from: String, to: String, day: Long): Quote? {
        val cut = settings.frozenDay?.let { minOf(it, day) } ?: day
        fun direct(a: String, b: String) = byPair[a to b]?.floorEntry(cut)
        val d = direct(from, to)
        var best = d?.let { Quote(it.value.factor, it.key, it.value.source, "$from → $to") }
        if (d != null && (d.key == cut || d.value.priority >= 5)) return best
        for (mid in bridges) {
            if (mid == from || mid == to) continue
            val a = direct(from, mid) ?: continue
            val b = direct(mid, to) ?: continue
            val asOf = minOf(a.key, b.key)
            if (best == null || asOf > best.day) {
                best = Quote(a.value.factor.multiply(b.value.factor, mc), asOf,
                    listOf(a.value.source, b.value.source).distinct().joinToString(" + "), "$from → $mid → $to")
            }
        }
        return best
    }
    @Synchronized fun rate(from: String, to: String, day: Long): Quote? {
        if (from == to) return Quote(BigDecimal.ONE, day, "Валюта счёта", from)
        val key = FxKey(from, to, day)
        if (!cached.containsKey(key)) cached[key] = find(from, to, day)
        return cached[key]
    }
    fun convert(amount: Long?, from: String, to: String, day: Long): Long? {
        if (amount == null || from == to || amount == 0L) return amount
        val fx = rate(from, to, day) ?: return null
        return runCatching { amount.major(from).multiply(fx.factor, mc).minor(to) }.getOrNull()
    }
    fun movement(tx: Transaction): Long? = if (tx.kind == Kind.VOID) 0L else
        if (tx.useOriginalPrice())
            convert(tx.originalAmount,tx.originalCurrency,tx.currency,tx.day)
        else tx.amount ?: convert(tx.originalAmount,tx.originalCurrency,tx.currency,tx.day)
    fun value(tx: Transaction, code: String): Long? {
        if (tx.kind == Kind.VOID) return 0
        if (tx.useOriginalPrice())
            return convert(tx.originalAmount, tx.originalCurrency, code, tx.day)
        return convert(movement(tx), tx.currency, code, tx.day)
    }
}
