package dev.finscope.core

import java.text.Normalizer
import java.util.Locale

val defaultCategory = Category("other","Прочие расходы",0xFF8999B6,"dots")
fun standardCategories() = listOf(
    Category("food","Продукты",0xFF65E6B4,"basket"),
    Category("cafe","Кафе и рестораны",0xFFFFB476,"cafe"),
    Category("rent","Жильё и аренда",0xFF8DAAFF,"home"),
    Category("utilities","Коммунальные услуги",0xFF73D6EA,"bolt"),
    Category("fuel","Топливо",0xFFF9BD61,"fuel"),
    Category("car","Автомобиль",0xFF99ACF9,"car"),
    Category("transit","Общественный транспорт",0xFF88CEFA,"bus"),
    Category("taxi","Такси",0xFFFFD466,"taxi"),
    Category("clothes","Одежда",0xFFEF9AC4,"shirt"),
    Category("health","Здоровье",0xFFFF8787,"heart"),
    Category("pharmacy","Аптеки",0xFF47D4CF,"health"),
    Category("phone","Интернет и мобильная связь",0xFF70CAFF,"phone"),
    Category("subs","Подписки",0xFFBE96FF,"repeat"),
    Category("fun","Развлечения",0xFFFF8FAB,"movie"),
    Category("online","Покупки в интернете",0xFFA8A6FF,"bag"),
    Category("travel","Путешествия",0xFF75D8FB,"flight"),
    Category("insurance","Страховки",0xFF84C6E3,"shield"),
    Category("credit","Кредиты",0xFFF09187,"credit"),
    Category("tax","Налоги",0xFFABBDD7,"bank"),
    Category("fees","Банковские комиссии",0xFFFF8F77,"percent"),
    Category("family","Семья",0xFFEA99C7,"people"),
    Category("gift","Подарки",0xFFFBADDB,"gift"),
    Category("tobacco","Алкоголь и табак",0xFFAC91DA,"glass"),
    defaultCategory,
    Category("salary","Зарплата",0xFF55D8A7,"brief"),
    Category("income","Дополнительный доход",0xFF6CD29E,"income"),
    Category("refund","Возвраты",0xFF60CCBA,"back"),
    Category("transfer","Внутренние переводы",0xFF9AABCF,"swap")
)
fun standardMerchants(): List<Merchant> = mapOf(
    "food" to "Biedronka|Lidl|Żabka|Zabka|Auchan|Kaufland|Carrefour|Евроопт|Евроопт Маркет|Гиппо|Корона|Санта|Euroopt|Green Market|E-dostavka|Stokrotka",
    "fuel" to "Orlen|Shell|BP|Белоруснефть|Belorusneft|АЗС|АЗК|Lukoil",
    "online" to "Allegro|Wildberries|AliExpress|Amazon|Ozon",
    "pharmacy" to "Rossmann|Аптека|Apteka|Белфармация",
    "taxi" to "Uber|Bolt|Такси|Taxi|Yandex Go",
    "phone" to "А1|A1|МТС|MTS|Play Mobile|Orange Polska|Интернет|Internet|Белтелеком|Byfly|Связь",
    "subs" to "Spotify|Netflix|YouTube Premium|Apple Music|Google One|iCloud|Подписка|subskrypcja",
    "rent" to "Аренда|Арендная плата|Wynajem|Czynsz|Rent",
    "utilities" to "Коммунальные|ЖКХ|Электроэнергия|Energia|Энергосбыт|PGE|Газоснабжение|Водоканал",
    "credit" to "Кредит|Кредита|Kredyt|Kredytu|Рассрочка|Loan",
    "salary" to "Зарплата|Заработная плата|Заробак|Wynagrodzenie|Pensja|Salary|Payroll",
    "insurance" to "Страховка|Страхование|Ubezpieczenie|Страховые взносы|PZU",
    "fees" to "Комиссия|Комісія|Prowizja|Bank fee|Opłata bankowa",
    "family" to "Семья|Семейные расходы|Детский сад",
    "transit" to "Metro|Метро|ZTM|MPK|Белтранс|Минсктранс",
    "car" to "Шиномонтаж|Автосервис|Serwis auta|Ремонт автомобиля|Автомойка",
    "tax" to "Налог|Podatek|Налоги",
    "cafe" to "McDonalds|KFC|Starbucks|Кафе|Пиццерия|Costa Coffee|Cafe|Кофейня|Ресторан|Mak By"
).flatMap { (category, names) ->
    names.split('|').mapIndexed { i, name -> Merchant("$category-$i", name, category, name) }
}
private val marks = Regex("\\p{M}+")
private val spaces = Regex("[^\\p{L}\\p{N}]+")
private val suffix = Regex("""(?:\s+(?:(?:nr|no|sklep|store|shop|магазин|точка|filia)\s*)?\d{1,15})+$""")
private val boiler = Regex("""^(?:(?:оплата|покупка|платеж|платёж|списание|kart[aą]|platnosc|purchase|payment|card|pos|terminal|услуга|магазин|за|в)\s+)+""")
fun normalize(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT).replace('ł','l').replace('ё','е'),
    Normalizer.Form.NFD).replace(marks,"").replace(spaces," ").trim()
fun canonicalName(text: String) = normalize(text).replace(boiler,"").replace(suffix,"").trim()
fun mccCategory(mcc: String) = when (mcc.toIntOrNull()) {
    5411,5422,5441,5451,5462,5499 -> "food"
    5811,5812,5814 -> "cafe"
    5541,5542,5983 -> "fuel"
    5532,5533,5511,7538,7542,7523 -> "car"
    4111,4112,4131,4789 -> "transit"
    4121 -> "taxi"
    in 5611..5699 -> "clothes"
    in 8011..8099 -> "health"
    5912 -> "pharmacy"
    4812,4814,4816,4899 -> "phone"
    4900 -> "utilities"
    6513 -> "rent"
    6300 -> "insurance"
    9311 -> "tax"
    5921,5993 -> "tobacco"
    7011,4511,4722 -> "travel"
    7832,7991,7996,7999 -> "fun"
    else -> null
}
class Categorizer(state: Ledger) {
    private val custom = state.rules.asReversed().map { normalize(it.contains) to it }
    private val dictionary = state.merchants.map { normalize(it.pattern) to it.categoryId }
        .filter { it.first.isNotBlank() }.sortedByDescending { it.first.length }
    fun category(merchant: String, description: String = "", mcc: String = "", kind: Kind = Kind.EXPENSE): String {
        when (kind) {
            Kind.TRANSFER -> return "transfer"
            Kind.FEE -> return "fees"
            Kind.REFUND -> return "refund"
            else -> Unit
        }
        val text = " " + normalize("$merchant $description") + " "
        custom.firstOrNull { (marker, rule) ->
            (marker.isNotBlank() || rule.mcc.isNotBlank()) && marker in text && (rule.mcc.isBlank() || mcc == rule.mcc)
        }?.let { return it.second.categoryId }
        val match = dictionary.firstOrNull { " ${it.first} " in text }?.second
        return when {
            kind == Kind.INCOME -> if (match == "salary") "salary" else "income"
            match == "salary" -> "other"
            else -> mccCategory(mcc) ?: match ?: "other"
        }
    }
}
fun Ledger.recategorized(preserveManual: Boolean = true): Ledger {
    val c = Categorizer(this)
    return copy(transactions = transactions.map {
        if (it.manualCategory && preserveManual) it
        else it.copy(categoryId = c.category(it.merchant, it.description, it.mcc, it.kind))
    })
}
fun Ledger.categorize(ids: Set<String>, categoryId: String, remember: Boolean = false): Ledger {
    require(categories.any { it.id == categoryId })
    val target = transactions.firstOrNull { it.id in ids } ?: return this
    val marker = canonicalName(target.merchant)
    val nextRules = if (remember && marker.isNotBlank()) rules.filterNot { normalize(it.contains) == marker } +
        CategorizationRule(contains = marker, categoryId = categoryId) else rules
    return copy(transactions = transactions.map {
        if (it.id in ids) it.copy(categoryId = categoryId, manualCategory = true) else it
    }, rules = nextRules, splits = splits.filterNot { it.transactionId in ids })
}
